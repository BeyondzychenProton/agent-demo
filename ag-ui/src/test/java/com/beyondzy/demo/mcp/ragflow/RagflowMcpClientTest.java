package com.beyondzy.demo.mcp.ragflow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.config.chat.RagflowConfiguration;
import com.beyondzy.demo.config.chat.RagflowProperties;
import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.enums.mcp.McpApprovalPolicy;
import com.beyondzy.demo.enums.mcp.McpCallCode;
import com.beyondzy.demo.exception.mcp.McpCallException;
import com.beyondzy.demo.mcp.McpServer;
import com.beyondzy.demo.service.mcp.*;
import com.beyondzy.demo.service.permission.PermissionToolAccessService;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import reactor.core.publisher.Flux;

class RagflowMcpClientTest {
    private static final String TOOL = "ragflow_retrieval";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final List<String> methods = new CopyOnWriteArrayList<>();
    private final AtomicReference<JsonNode> sent = new AtomicReference<>();
    private HttpServer server;
    private URI endpoint;
    private volatile boolean explicit;
    private volatile int callStatus = 200;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::respond);
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
    }

    @AfterEach void stop() { server.stop(0); }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            JsonNode request = JSON.readTree(exchange.getRequestBody());
            String method = request.path("method").asText();
            methods.add(method);
            var headers = exchange.getRequestHeaders();
            if (!"Bearer fixture-key".equals(headers.getFirst("Authorization"))
                    || (!"initialize".equals(method) && !"fixture".equals(headers.getFirst("Mcp-Session-Id")))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            if ("notifications/initialized".equals(method)) {
                exchange.sendResponseHeaders(request.has("id") ? 400 : 202, -1);
                return;
            }
            var rpc = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", request.get("id").asInt());
            var result = rpc.putObject("result");
            switch (method) {
                case "initialize" -> {
                    exchange.getResponseHeaders().set("Mcp-Session-Id", "fixture");
                    result.put("protocolVersion", "2025-03-26").putObject("capabilities");
                }
                case "tools/list" -> {
                    var tools = result.putArray("tools");
                    tools.addObject().put("name", "ragflow_list_datasets");
                    var props = tools.addObject().put("name", TOOL).put("description", "private catalog")
                            .putObject("inputSchema").putObject("properties");
                    props.putObject("question").put("type", "string");
                    if (explicit) props.putObject("search_all").put("type", "boolean");
                }
                case "tools/call" -> {
                    sent.set(request.get("params"));
                    result.putArray("content").addObject().put("type", "text").put("text", """
                            {"chunks":[{"content":"样例编号 R-729","document_name":"手册","metadata":"private"}]}
                            """);
                }
                default -> throw new IOException("unexpected MCP request");
            }
            boolean sse = "tools/call".equals(method);
            String payload = sse ? "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"progress\"}\n\n"
                    + "data: " + rpc + "\n\n" : rpc.toString();
            exchange.getResponseHeaders().set("Content-Type", sse ? "text/event-stream" : "application/json");
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(sse ? callStatus : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private RagflowProperties config() {
        return new RagflowProperties(endpoint, "fixture-key", Duration.ofSeconds(10), 3, 0.4, "  ");
    }

    @Test void discoversOnlyRetrievalAndBuildsGlobalArgumentsAfterHandshake() throws Exception {
        var client = new RagflowMcpClient(config(), (provider, tool, user) -> {
            assertEquals("ragflow", provider);
            assertEquals(TOOL, tool);
            assertEquals("7", user);
            assertEquals("notifications/initialized", methods.getLast());
        });
        var tools = client.listTools();
        assertEquals(1, tools.size());
        var tool = tools.getFirst();
        assertFalse(tool.write());
        assertEquals(TOOL, tool.name());
        assertFalse(tool.description().contains("private"));
        assertEquals(List.of("question"), tool.inputSchema().get("required"));
        assertFalse(tool.inputSchema().toString().contains("dataset"));
        assertFalse(client.callTool(TOOL, Map.of("question", " "), "7").success());
        assertFalse(client.callTool(TOOL, Map.of("question", "查", "dataset_ids", List.of("x")), "7").success());
        assertFalse(client.callTool(TOOL, Map.of("question", "查", "rerank_id", "override"), "7").success());
        assertFalse(client.callTool("ragflow_list_chats", Map.of("question", "查"), "7").success());
        assertEquals(3, methods.size());
        var result = client.callTool(TOOL, Map.of("question", " 查样例 "), "7");
        assertTrue(result.success(), result::message);
        assertEquals(JSON.readTree("""
                {"name":"ragflow_retrieval","arguments":{"question":"查样例","page_size":3,"similarity_threshold":0.4}}
                """), sent.get());
        assertEquals("HIT", ((RagflowRetrievalResult) result.body()).status());
        assertFalse(JSON.writeValueAsString(result).contains("private"));
    }

    @Test void guardStopsBeforeSendingQuestionAndHttpFailureDoesNotEchoBody() {
        var denied = new RagflowMcpClient(config(), (p, t, u) -> {
            throw new McpCallException(McpCallCode.MCP_TOOL_DISABLED, "已停用");
        });
        assertEquals("MCP_TOOL_DISABLED", denied.callTool(TOOL, Map.of("question", "查"), "7").code());
        assertEquals(List.of("initialize", "notifications/initialized"), methods);
        callStatus = 401;
        var result = new RagflowMcpClient(config(), (p, t, u) -> {})
                .callTool(TOOL, Map.of("question", "查"), "7");
        assertEquals("UNAUTHENTICATED", result.code());
        assertNull(result.body());
        assertFalse(result.message().contains("private"));
        assertEquals(1, methods.stream().filter("tools/call"::equals).count());
    }

    @Test void disabledByDefault() {
        try (var context = new AnnotationConfigApplicationContext(RagflowConfiguration.class)) {
            assertTrue(context.getBeansOfType(McpServer.class).isEmpty());
        }
    }

    @Test void chatReceivesEvidenceThroughConfiguredManagedTool(@TempDir Path workspace) throws Exception {
        explicit = true;
        var registry = new McpRegistry();
        var management = mock(McpManagementService.class);
        when(management.startup(any())).thenAnswer(i -> i.getArgument(0, McpServer.class).listTools());
        when(management.approvalDisplay("ragflow", TOOL)).thenReturn(ApprovalPresentation.Settings.defaults());
        var guard = mock(McpInvocationGuard.class);
        var policy = mock(McpApprovalPolicyService.class);
        when(policy.resolve("ragflow", TOOL)).thenReturn(McpApprovalPolicy.AUTO);
        var permissions = mock(PermissionToolAccessService.class);
        when(permissions.allowed(eq("ragflow"), eq(TOOL), anyString())).thenReturn(true);
        try (var context = new AnnotationConfigApplicationContext(); var db = new ChatTestDatabase()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "ragflow.enabled", "true", "ragflow.endpoint", endpoint.toString(), "ragflow.api-key", "fixture-key",
                    "ragflow.rerank-id", " ranker@instance@provider ")));
            context.registerBean(McpRegistry.class, () -> registry);
            context.registerBean(McpInvocationGuard.class, () -> guard);
            context.registerBean(McpManagementService.class, () -> management);
            context.registerBean(McpApprovalPolicyService.class, () -> policy);
            context.registerBean(PermissionToolAccessService.class, () -> permissions);
            context.register(RagflowConfiguration.class);
            context.refresh();
            var service = context.getBean(McpServer.class);
            assertInstanceOf(ManagedMcpServer.class, service);
            var evidence = new AtomicReference<String>();
            try (var sessions = db.sessionsWithDirectory(workspace, model(evidence), List.of(service))) {
                assertNotNull(registry.loaded("ragflow", TOOL));
                sessions.submit("test", "query", "请查知识库中的样例编号");
                long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
                while (System.nanoTime() < end && (evidence.get() == null || sessions.pendingTask("test") != null
                        || sessions.snapshot("test").activeRun() != null)) Thread.sleep(40);
                assertNotNull(evidence.get());
                assertTrue(evidence.get().contains("R-729"), evidence::get);
                assertTrue(evidence.get().contains("手册"));
                assertFalse(evidence.get().contains("private"));
                assertTrue(sent.get().path("arguments").path("search_all").asBoolean());
                assertEquals("ranker@instance@provider", sent.get().path("arguments").path("rerank_id").asText());
                assertEquals(5, sent.get().path("arguments").path("page_size").asInt());
                verify(guard).check(eq("ragflow"), eq(TOOL), anyString());
                assertTrue(sessions.view("test").view().toString().contains("查到编号 R-729"));
            }
        }
    }

    private Model model(AtomicReference<String> evidence) {
        return new Model() {
            public String getModelName() { return "ragflow-test"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                var result = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                        .filter(r -> "retrieve-1".equals(r.getId())).findFirst();
                ContentBlock block;
                if (result.isPresent()) {
                    String text = ((TextBlock) result.get().getOutput().getFirst()).getText();
                    evidence.set(text);
                    block = TextBlock.builder().text(text.contains("R-729") ? "查到编号 R-729" : "未查到").build();
                } else {
                    block = ToolUseBlock.builder().id("retrieve-1").name(TOOL)
                            .input(Map.of("question", "样例编号")).content("{\"question\":\"样例编号\"}").build();
                }
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
                        .finishReason(result.isPresent() ? "stop" : "tool_calls").build());
            }
        };
    }
}
