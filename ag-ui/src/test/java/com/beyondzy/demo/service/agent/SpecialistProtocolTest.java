package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.domain.agent.Specialist;
import com.beyondzy.demo.enums.mcp.McpApprovalPolicy;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.mcp.mantianxing.MantianxingMcpClient;
import com.beyondzy.demo.service.mcp.*;
import com.beyondzy.demo.service.permission.PermissionToolAccessService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** 仅使用回环端口。实际流式模型客户端和 MCP 客户端，服务端响应均为固定样本。 */
class SpecialistProtocolTest {
    @TempDir Path root;
    final ObjectMapper json = new ObjectMapper();
    final List<JsonNode> calls = new CopyOnWriteArrayList<>();
    final List<JsonNode> prompts = new CopyOnWriteArrayList<>();
    final AtomicInteger initializations = new AtomicInteger();
    volatile boolean wrongRpc;
    volatile boolean lostReservation;
    volatile boolean parallelReservations;
    volatile boolean revoke;
    volatile boolean ask;
    volatile boolean incomplete;
    volatile boolean manual;
    volatile boolean changedRange;
    volatile boolean withMainAgent;
    List<McpToolDefinition> catalog = List.of();
    private final java.util.concurrent.atomic.AtomicBoolean delegated = new java.util.concurrent.atomic.AtomicBoolean();
    HttpServer server;
    SpecialistRuntimeTest fixture;

    volatile Runnable handshake = () -> {};

    String startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/mcp",this::mcp);
        server.createContext("/chat/completions",this::model);
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @BeforeEach void setup() throws Exception {
        String url = startServer();
        fixture = new SpecialistRuntimeTest();
        fixture.workspace = root;
        fixture.setup();
        var staff = new Specialist.Audience(Set.of(11L),Set.of(),Set.of());
        fixture.release("meeting",1,new Specialist("会议岗","安排会议","不发材料","给出状态","依照审批办理",true,staff,
                List.of(new Specialist.Tool("mantianxing","room.reserve",staff,true),
                        new Specialist.Tool("mantianxing","calendar.verify",staff,false)),Set.of()));
        when(fixture.chat.model()).thenReturn(OpenAIChatModel.builder().baseUrl(url).endpointPath("/chat/completions")
                .modelName("protocol-fixture").apiKey("local-test").stream(true).build());
        var client = new MantianxingMcpClient(url+"/mcp","test","fixture",Duration.ofSeconds(5),"discovery",
                id -> "11".equals(id) ? "employee" : null);
        var management = mock(McpManagementService.class);
        when(management.startup(client)).thenAnswer(c -> client.listTools());
        when(management.approvalDisplay(anyString(),anyString())).thenReturn(ApprovalPresentation.Settings.defaults());
        var managed = new ManagedMcpServer(client,management,mock(McpRegistry.class),mock(PermissionToolAccessService.class),
                (provider,name) -> ask && name.equals("calendar.verify") ? McpApprovalPolicy.ASK : McpApprovalPolicy.AUTO);
        var tools = McpToolMount.install(new Toolkit(), managed);
        when(fixture.chat.mountedTools()).thenReturn(tools);
    }

    @AfterEach void stop() { if (server!=null) server.stop(0); }

    private void write(HttpExchange exchange,String type,String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(200,bytes.length);
        try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
    }

    private void model(HttpExchange exchange) throws IOException {
        var prompt = json.readTree(exchange.getRequestBody());
        prompts.add(prompt);
        var offered = new HashSet<String>();
        prompt.path("tools").forEach(t -> offered.add(t.path("function").path("name").asText()));
        boolean delegate = withMainAgent && offered.contains("delegate_work") && delegated.compareAndSet(false,true);
        boolean first = withMainAgent ? !offered.contains("delegate_work") && offered.contains("room_reserve")
                : prompts.size()==1;
        String args = json.writeValueAsString(Map.of("requestId","stable","meetingTheme","联调",
                "attendeePhones",incomplete ? List.of() : List.of("00000000001","00000000002"),
                "startTime","2040-01-02 23:45:00","roomId",6,"durationMinutes",30));
        boolean check = manual && prompts.size()==2;
        if (check) args = json.writeValueAsString(Map.of("meetingId",44,
                "phones",List.of("00000000001",changedRange?"00000000003":"00000000002"),
                "startTime","2040-01-02 23:45:00","endTime","2040-01-03 00:15:00"));
        if (delegate) args = json.writeValueAsString(Map.of("agentId","meeting-pilot","title","会议联调","goal","预约会议",
                "operation",true,"constraints","只办理一次","materials",args,"delivery","核验后交回状态"));
        boolean toolCall = first || check || delegate;
        var actions = new ArrayList<Map<String,Object>>();
        if (toolCall) actions.add(Map.of("index",0,"type","function",
                "id",delegate?"delegate":check?"verify":"reserve","function",Map.of(
                        "name",delegate?"delegate_work":check?"calendar_verify":"room_reserve","arguments",args)));
        if (first && parallelReservations) actions.add(Map.of("index",1,"type","function","id","reserve-2",
                "function",Map.of("name","room_reserve","arguments",args)));
        var delta = toolCall ? Map.of("role","assistant","tool_calls",actions)
                : Map.of("role","assistant","content","仅报告办理记录");
        String chunk = json.writeValueAsString(Map.of("id","model-"+prompts.size(),"object","chat.completion.chunk",
                "model","protocol-fixture","created",1,"choices",List.of(Map.of("index",0,"delta",delta,
                        "finish_reason",toolCall?"tool_calls":"stop"))));
        String usage = json.writeValueAsString(Map.of("id","model-"+prompts.size(),"object","chat.completion.chunk",
                "model","protocol-fixture","created",1,"choices",List.of(),"usage",
                Map.of("prompt_tokens",first?100:160,"completion_tokens",first?20:10,"total_tokens",first?120:170)));
        write(exchange,"text/event-stream","data: "+chunk+"\n\ndata: "+usage+"\n\ndata: [DONE]\n\n");
    }

    private void mcp(HttpExchange exchange) throws IOException {
        var body = json.readTree(exchange.getRequestBody());
        int id = body.path("id").asInt();
        Object result;
        switch(body.path("method").asText()) {
            case "notifications/initialized" -> { exchange.sendResponseHeaders(202,-1); exchange.close(); return; }
            case "initialize" -> {
                handshake.run();
                if (initializations.incrementAndGet()==3 && revoke) ask=true;
                exchange.getResponseHeaders().set("Mcp-Session-Id","fixture");
                result=Map.of("protocolVersion","2025-03-26","capabilities",Map.of());
            }
            case "tools/list" -> result=Map.of("tools",catalog.isEmpty() ? List.of(
                    Map.of("name","room.reserve","inputSchema",Map.of("type","object","required",
                            List.of("roomId","attendeePhones","startTime","durationMinutes","meetingTheme","requestId"))),
                    Map.of("name","calendar.verify","inputSchema",Map.of("type","object",
                            "required",List.of("meetingId","phones","startTime","endTime"),"properties",
                            Map.of("meetingId",Map.of("type","integer"),
                                    "phones",Map.of("type","array","items",Map.of("type","string")),
                                    "startTime",Map.of("type","string"),"endTime",Map.of("type","string")))))
                    : catalog.stream().map(t -> Map.of("name",t.name(),"description",Objects.toString(t.description(),""),
                            "inputSchema",t.inputSchema(),"annotations",Map.of("readOnlyHint",!t.write()))).toList());
            case "tools/call" -> {
                if (!(withMainAgent?"pilot-202":"employee").equals(exchange.getRequestHeaders().getFirst("X-MCP-User-Phone"))) {
                    exchange.sendResponseHeaders(403,-1); exchange.close(); return;
                }
                var params=body.path("params");
                calls.add(params);
                boolean write = params.path("name").asText().equals("room.reserve");
                if ((!write && wrongRpc) || (write && lostReservation)) id+=100;
                result=Map.of("isError",false,"structuredContent",write
                        ? Map.of("status","CREATED","meetingId",44,"requestId","stable")
                        : Map.of("status","VERIFIED","meetingId",44,"verified",true));
            }
            default -> throw new IOException("unexpected method");
        }
        write(exchange,"application/json",json.writeValueAsString(Map.of("jsonrpc","2.0","id",id,"result",result)));
    }

    private WorkBoard.Entry execute() {
        try (var runtime=fixture.open()) {
            var coordinator = new WorkCoordinator(fixture.mapper,fixture.catalog,fixture.directory,()->runtime);
            var job = new Assignment("task","预订","root-turn","预约","仅一次","模拟","状态",true,null);
            var receipt=runtime.submit(fixture.meeting,"job",job.brief(),job);
            var first=runtime.await(fixture.meeting,receipt).block(Duration.ofSeconds(20));
            assertEquals("suspended",first.status(),first.error());
            assertTrue(calls.isEmpty());
            var pending=new SpecialistRuntime.Pending(receipt.workId(),first.turnId(),"reserve");
            var answer=runtime.answer(fixture.meeting,pending,"approve",null);
            var done=runtime.awaitAnswer(fixture.meeting,pending,answer).block(Duration.ofSeconds(20));
            if (manual) {
                assertEquals("suspended",done.status());
                assertEquals(1,calls.size());
                var verification=new SpecialistRuntime.Pending(receipt.workId(),first.turnId(),"verify");
                var todo=coordinator.view(11,"root").tasks().getFirst().entries().getFirst().todos().getFirst();
                var display=todo.presentation().fields().toString();
                assertFalse(display.contains("00000000001"),"核验审批不得显示完整号码");
                assertFalse(display.contains("displayValue=44,"),"核验审批不得显示内部编号");
                var accepted=runtime.answer(fixture.meeting,verification,"approve",null);
                done=runtime.awaitAnswer(fixture.meeting,verification,accepted).block(Duration.ofSeconds(20));
            }
            assertEquals("completed",done.status(),done.error());
            assertFalse(runtime.answer(fixture.meeting,pending,"approve",null).created());
            var entry=coordinator.view(11,"root").tasks().getFirst().entries().getFirst();
            coordinator.review(11,"root",null);
            assertEquals(manual?3:2,prompts.size());
            if (manual) {
                var available = prompts.get(1).path("tools");
                assertEquals(1,available.size());
                assertEquals("calendar_verify",available.get(0).path("function").path("name").asText());
                assertTrue(prompts.getLast().path("tools").isEmpty());
            }
            assertEquals("room.reserve",calls.getFirst().path("name").asText());
            return entry;
        }
    }

    @Test void scheduledReadUsesOriginalIdWithoutAnotherModelToolCall() {
        var entry=execute();
        assertFalse(prompts.getFirst().path("tools").toString().contains("load_skill_through_path"));
        assertEquals("VERIFIED",entry.receipt());
        assertEquals(2,entry.usage().modelCalls());
        assertEquals(2,entry.usage().reportedCalls());
        assertEquals(260L,entry.usage().inputTokens());
        assertEquals(30L,entry.usage().outputTokens());
        assertNotNull(entry.usage().activeMillis());
        assertEquals(2,calls.size());
        assertEquals("calendar.verify",calls.getLast().path("name").asText());
        assertEquals(json.valueToTree(Map.of("meetingId",44,"phones",List.of("00000000001","00000000002"),
                "startTime","2040-01-02 23:45:00","endTime","2040-01-03 00:15:00")),calls.getLast().path("arguments"));
        assertTrue(prompts.getLast().path("tools").isEmpty());
    }
    @Test void emptyParticipantsBlockApprovalBeforeBooking() {
        incomplete=true;
        try(var runtime=fixture.open()) {
            var coordinator=new WorkCoordinator(fixture.mapper,fixture.catalog,fixture.directory,()->runtime);
            var job=new Assignment("task","预订","root-turn","预约","仅一次","模拟","状态",true,null);
            var receipt=runtime.submit(fixture.meeting,"job",job.brief(),job);
            var first=runtime.await(fixture.meeting,receipt).block(Duration.ofSeconds(20));
            assertEquals("suspended",first.status());
            var pending=new SpecialistRuntime.Pending(receipt.workId(),first.turnId(),"reserve");
            var todo=coordinator.view(11,"root").tasks().getFirst().entries().getFirst().todos().getFirst();
            assertTrue(todo.presentation().approvalBlocked());
            assertTrue(todo.presentation().missingDetails().stream().anyMatch(s -> s.contains("参会人")));
            assertThrows(IllegalStateException.class,()->runtime.answer(fixture.meeting,pending,"approve",null));
            assertTrue(calls.isEmpty());
            runtime.cancel(fixture.meeting,pending);
            assertTrue(calls.isEmpty());
        }
    }
    @Test void adminApprovalRequiredAtHandshakePreventsRead() {
        revoke=true;
        assertEquals("verify",execute().status());
        assertEquals(3,initializations.get());
        assertEquals(1,calls.size());
    }
    @Test void unrelatedRpcResponseIsNotAReceipt() {
        wrongRpc=true;
        assertEquals("verify",execute().status());
        assertEquals(2,calls.size());
    }

    @Test void lostReservationReplyCannotInviteAnotherWrite() {
        lostReservation=true;
        assertEquals("verify",execute().status());
        assertEquals(1,calls.size());
        assertTrue(prompts.getLast().path("tools").isEmpty());
        assertTrue(prompts.getLast().path("messages").toString().contains("预约结果未知"));
    }

    @Test void twoReservationsInOneMessageCannotReachApproval() {
        parallelReservations=true;
        try (var runtime=fixture.open()) {
            var job = new Assignment("task","预订","root-turn","预约","仅一次","模拟","状态",true,null);
            var receipt=runtime.submit(fixture.meeting,"job",job.brief(),job);
            var result=runtime.await(fixture.meeting,receipt).block(Duration.ofSeconds(20));
            assertEquals("failed",result.status());
            assertTrue(runtime.interactions(fixture.meeting).isEmpty());
            assertTrue(calls.isEmpty());
        }
    }
    @Test void manualCheckRequiresIndependentApprovalAndOriginalRange() {
        manual=ask=true;
        assertEquals("VERIFIED",execute().receipt());
        assertEquals(2,calls.size());
    }
    @Test void manualCheckCannotChangeApprovedAttendee() {
        manual=ask=changedRange=true;
        assertEquals("verify",execute().status());
        assertEquals(1,calls.size());
    }
}
