package com.beyondzy.demo.mcp.ragflow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.config.chat.RagflowConfiguration;
import com.beyondzy.demo.config.skill.SkillTurn;
import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.service.knowledge.KnowledgeAccessService;
import com.beyondzy.demo.service.knowledge.KnowledgeAccessService.Target;
import com.beyondzy.demo.session.ChatSessions;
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
import java.util.Set;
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
    private volatile boolean required;
    private volatile boolean missing;
    private volatile String hit;
    private final Map<String, List<String>> scopes = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile Runnable returning = () -> {};
    private static final Target A = new Target(1, "source", "tenant", "A");
    private static final Target B = new Target(2, "source", "tenant", "B");
    private final KnowledgeAccessService access = mock(KnowledgeAccessService.class);
    private final SkillTurn.Call ordinary = new SkillTurn.Call("7", "ask", List.of(), false, () -> true);
    private volatile int callStatus = 200;

    @BeforeEach void start() throws IOException {
        when(access.accessible(anyLong())).thenReturn(List.of(A));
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
                    var schema = tools.addObject().put("name", TOOL).put("description", "private catalog")
                            .putObject("inputSchema");
                    if (required) schema.putArray("required").add("question").add("dataset_ids");
                    var props = schema.putObject("properties");
                    if (!missing) props.putObject("dataset_ids").put("type", "array");
                    props.putObject("question").put("type", "string");
                    if (explicit) props.putObject("search_all").put("type", "boolean");
                }
                case "tools/call" -> {
                    sent.set(request.get("params"));
                    var arguments = request.path("params").path("arguments");
                    var ids = new java.util.ArrayList<String>();
                    arguments.path("dataset_ids").forEach(id -> ids.add(id.asText()));
                    scopes.put(arguments.path("question").asText(), ids);
                    returning.run();
                    result.putArray("content").addObject().put("type", "text").put("text", """
                            {"chunks":[{"dataset_id":"%s","content":"样例编号 R-729","document_name":"手册","metadata":"private"}]}
                            """.formatted(hit == null ? ids.getFirst() : hit));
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

    @Test void discoversOnlyRetrievalAndBuildsScopedArgumentsAfterHandshake() throws Exception {
        var client = new RagflowMcpClient(config(), (provider, tool, user) -> {
            assertEquals("ragflow", provider);
            assertEquals(TOOL, tool);
            assertEquals("7", user);
            assertEquals(sent.get() == null ? "notifications/initialized" : "tools/call", methods.getLast());
        }, access);
        var tools = client.listTools();
        assertEquals(1, tools.size());
        var tool = tools.getFirst();
        assertFalse(tool.write());
        assertEquals(TOOL, tool.name());
        assertFalse(tool.description().contains("private"));
        assertTrue(tool.description().contains("普通聊天只传 question"));
        assertEquals(List.of("question"), tool.inputSchema().get("required"));
        assertFalse(tool.inputSchema().toString().contains("dataset"));
        assertEquals(java.util.Set.of("question", "skillId"),
                ((Map<?, ?>) tool.inputSchema().get("properties")).keySet());
        assertFalse(client.callTool(TOOL, Map.of("question", "查"), "7").success());
        assertFalse(client.callTool(TOOL, Map.of("question", " "), "7", ordinary).success());
        assertFalse(client.callTool(TOOL, Map.of("question", "查", "dataset_ids", List.of("x")), "7", ordinary).success());
        assertFalse(client.callTool(TOOL, Map.of("question", "查", "rerank_id", "override"), "7", ordinary).success());
        assertFalse(client.callTool("ragflow_list_chats", Map.of("question", "查"), "7").success());
        assertEquals(3, methods.size());
        var result = client.callTool(TOOL, Map.of("question", " 查样例 "), "7", ordinary);
        assertTrue(result.success(), result::message);
        assertEquals(JSON.readTree("""
                {"name":"ragflow_retrieval","arguments":{"question":"查样例","dataset_ids":["A"],"page_size":3,"similarity_threshold":0.4}}
                """), sent.get());
        assertEquals("HIT", ((RagflowRetrievalResult) result.body()).status());
        assertFalse(JSON.writeValueAsString(result).contains("private"));
    }

    @Test void requiresProvableScopeAndValidatesEveryReturnedIdentity() {
        required = true;
        var client = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        var args = Map.<String, Object>of("question", "查");
        client.listTools();
        assertTrue(client.callTool(TOOL, args, "7", ordinary).success());
        assertEquals("A", sent.get().path("arguments").path("dataset_ids").get(0).asText());
        missing = true;
        assertThrows(McpCallException.class, client::listTools);
        assertFalse(client.callTool(TOOL, args, "7", ordinary).success());
        assertEquals(1, methods.stream().filter("tools/call"::equals).count());
    }

    @Test void specialistScopeIsEnforcedBeforeAndAfterTheHttpCall() {
        var client = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        client.listTools();
        var enabled = new java.util.concurrent.atomic.AtomicBoolean(true);
        var grant = new com.beyondzy.demo.mcp.McpGrant("7","analysis","ragflow",TOOL,Set.of(2L),enabled::get);
        when(access.forAgent(7,"analysis",null,Set.of(2L))).thenReturn(List.of(B));
        hit = "B";
        var args = Map.<String,Object>of("question","岗位查询");
        assertTrue(client.callScoped(TOOL,args,"7",ordinary,grant).success());
        assertEquals("B", sent.get().path("arguments").path("dataset_ids").get(0).asText());
        returning = () -> enabled.set(false);
        var revoked = client.callScoped(TOOL,args,"7",ordinary,grant);
        assertFalse(revoked.success());
        assertNull(revoked.body());
        assertFalse(client.callScoped(TOOL,args,"7",ordinary,grant).success());
        assertEquals(2,methods.stream().filter("tools/call"::equals).count());
        verify(access, never()).accessible(anyLong());
    }

    @Test void rejectsChangesWhileUpstreamIsResponding() {
        var client = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        client.listTools();
        var args = Map.<String, Object>of("question", "查");
        var current = new AtomicReference<>(List.of(A));
        when(access.accessible(7)).thenAnswer(i -> current.get());
        for (List<Target> changed : List.of(List.<Target>of(), List.of(B), List.of(A, B),
                List.of(new Target(3, "source", "new-tenant", "A")))) {
            current.set(List.of(A));
            hit = changed.size() == 2 ? "B" : "A";
            returning = () -> current.set(changed);
            var denied = client.callTool(TOOL, args, "7", ordinary);
            assertFalse(denied.success());
            assertNull(denied.body());
            assertFalse(denied.message().contains("R-729"));
        }
        current.set(List.of());
        assertEquals("KNOWLEDGE_UNAVAILABLE", client.callTool(TOOL, args, "7", ordinary).code());
        assertEquals(4, methods.stream().filter("tools/call"::equals).count());
    }

    @Test void authorizationFailureBeforeOrAfterRetrievalNeverReleasesContent() {
        var client = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        client.listTools();
        var failure = new IllegalStateException("private directory error");
        // 第一次发送前失败。第二次发送前成功，但返回时已无法复核。
        when(access.accessible(7)).thenThrow(failure).thenReturn(List.of(A)).thenThrow(failure);
        for (int expectedCalls : List.of(0, 1)) {
            var result = client.callTool(TOOL, Map.of("question", "查询"), "7", ordinary);
            assertEquals("AUTHORIZATION_UNAVAILABLE", result.code());
            assertNull(result.body());
            assertFalse(result.message().contains("private"));
            assertFalse(result.message().contains("R-729"));
            assertEquals(expectedCalls, methods.stream().filter("tools/call"::equals).count());
        }
    }

    @Test void guardStopsBeforeSendingQuestionAndHttpFailureDoesNotEchoBody() {
        var denied = new RagflowMcpClient(config(), (p, t, u) -> {
            throw new McpCallException(McpCallCode.MCP_TOOL_DISABLED, "已停用");
        }, access);
        denied.listTools();
        methods.clear();
        assertEquals("MCP_TOOL_DISABLED", denied.callTool(TOOL, Map.of("question", "查"), "7", ordinary).code());
        assertEquals(List.of("initialize", "notifications/initialized"), methods);
        callStatus = 401;
        var client = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        client.listTools();
        var result = client.callTool(TOOL, Map.of("question", "查"), "7", ordinary);
        assertEquals("UNAUTHENTICATED", result.code());
        assertNull(result.body());
        assertFalse(result.message().contains("private"));
        assertEquals(1, methods.stream().filter("tools/call"::equals).count());
    }

    @Test void perCallScopeAndCorrectionsReachTheModel(@TempDir Path workspace) throws Exception {
        var repo = mock(VersionedSkillRepository.class);
        var quote = new io.agentscope.core.skill.AgentSkill("quote", "报价规则", "报价正文", Map.of(),
                com.beyondzy.demo.config.skill.SkillJdbc.SOURCE);
        var delivery = new io.agentscope.core.skill.AgentSkill("delivery", "交付规则", "交付正文", Map.of(),
                com.beyondzy.demo.config.skill.SkillJdbc.SOURCE);
        var snapshot = new VersionedSkillRepository.Snapshot(List.of(quote, delivery), Map.of("quote", 11L, "delivery", 22L));
        when(repo.capture(anyString(), anyString())).thenReturn(snapshot);
        when(repo.restore(anyString(), anyString(), anyString())).thenReturn(snapshot);
        when(repo.getSource()).thenReturn(quote.getSource());
        when(repo.getAllSkills(any(io.agentscope.core.agent.RuntimeContext.class))).thenCallRealMethod();
        when(access.availableSkills(eq(1L), anyCollection())).thenReturn(java.util.Set.of(11L, 22L));
        when(access.forSkill(1L, 11L)).thenReturn(List.of(A));
        when(access.forSkill(1L, 22L)).thenReturn(List.of(B));
        when(access.accessible(1L)).thenReturn(List.of(A, B));
        var service = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        var management = mock(McpManagementService.class);
        when(management.startup(service)).thenAnswer(i -> service.listTools());
        when(management.approvalDisplay("ragflow", TOOL)).thenReturn(ApprovalPresentation.Settings.defaults());
        var managed = new ManagedMcpServer(service, management, new McpRegistry(),
                (p, t, u) -> true, (p, t) -> McpApprovalPolicy.AUTO);
        var replies = new java.util.concurrent.ConcurrentHashMap<String, String>();
        var prompts = new CopyOnWriteArrayList<String>();
        Model model = new Model() {
            int step;
            public String getModelName() { return "skill-scope"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                for (var message : messages) {
                    if (message.getRole() == MsgRole.SYSTEM) prompts.add(message.getTextContent());
                    for (var result : message.getContentBlocks(ToolResultBlock.class))
                        replies.put(result.getId(), ((TextBlock) result.getOutput().getFirst()).getText());
                }
                var load = "load_skill_through_path";
                List<ContentBlock> blocks = switch (step++) {
                    case 0 -> List.of(call("q", load, Map.of("skillId", quote.getSkillId(), "path", "SKILL.md")),
                            call("d", load, Map.of("skillId", delivery.getSkillId(), "path", "SKILL.md")),
                            call("mixed", TOOL, Map.of("question", "查询")));
                    case 1 -> List.of(call("missing", TOOL, Map.of("question", "查询")));
                    case 2 -> List.of(call("wrong", TOOL, Map.of("question", "查询", "skillId", "unknown")));
                    case 3 -> List.of(call("limit", TOOL, Map.of("question", "查询")));
                    case 4 -> List.of(call("a", TOOL, Map.of("question", "报价", "skillId", quote.getSkillId())),
                            call("b", TOOL, Map.of("question", "交付", "skillId", delivery.getSkillId())));
                    case 5 -> List.of(call("a2", TOOL, Map.of("question", "再报价", "skillId", quote.getSkillId())));
                    case 7 -> List.of(call("explicit", TOOL, Map.of("question", "指定")));
                    case 9 -> List.of(call("ordinary", TOOL, Map.of("question", "普通")));
                    default -> List.of(TextBlock.builder().text("完成").build());
                };
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(blocks)
                        .finishReason(blocks.getFirst() instanceof ToolUseBlock ? "tool_calls" : "stop").build());
            }
        };
        try (var db = new ChatTestDatabase(); var sessions = new ChatSessions(workspace, model, null, "1",
                db.display, db.readModels, null, List.of(managed), repo)) {
            for (String request : List.of("multi", "selected", "normal")) {
                var selected = request.equals("selected") ? new com.beyondzy.demo.contract.SelectedChatSkill(
                        "quote", VersionedSkillRepository.fingerprint(quote)) : null;
                sessions.submit("scope", request, "请查询", selected);
                long limit = System.nanoTime() + Duration.ofSeconds(35).toNanos();
                while (!sessions.task("scope", request).settled() && System.nanoTime() < limit) Thread.sleep(30);
                assertEquals("completed", sessions.task("scope", request).status());
            }
        }
        assertTrue(replies.get("mixed").contains("SKILL_LOADING"));
        assertTrue(replies.get("missing").contains("SKILL_CONTEXT_REQUIRED"));
        assertTrue(replies.get("missing").contains("报价规则"));
        assertTrue(replies.get("missing").contains(quote.getSkillId()));
        assertTrue(replies.get("missing").contains(delivery.getSkillId()));
        assertTrue(replies.get("wrong").contains("SKILL_CONTEXT_INVALID"));
        assertTrue(replies.get("limit").contains("SKILL_RETRY_LIMIT"));
        assertTrue(prompts.stream().anyMatch(p -> p.contains("报价正文") && p.contains("skillId=\"" + quote.getSkillId() + "\"")));
        assertEquals(Map.of("报价", List.of("A"), "交付", List.of("B"), "再报价", List.of("A"),
                "指定", List.of("A"), "普通", List.of("A", "B")), scopes);
        assertEquals(5, methods.stream().filter("tools/call"::equals).count());
        for (var id : List.of("a", "b", "a2", "explicit", "ordinary"))
            assertTrue(replies.get(id).contains("R-729"), () -> replies.get(id));
    }

    private static ToolUseBlock call(String id, String name, Map<String, Object> args) {
        return ToolUseBlock.builder().id(id).name(name).input(args)
                .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(args)).build();
    }

    @Test void disabledByDefault() {
        try (var context = new AnnotationConfigApplicationContext(RagflowConfiguration.class)) {
            assertTrue(context.getBeansOfType(McpServer.class).isEmpty());
        }
    }

    @Test void revokedCandidateCannotBeSilentlyReassignedAndNoEvidenceCannotSelectByName() {
        var client = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        client.listTools();
        var a = new SkillTurn.Candidate(11, "quote_jdbc_agentscope_skills", "报价", true);
        var b = new SkillTurn.Candidate(22, "delivery_jdbc_agentscope_skills", "交付", false);
        var both = new SkillTurn.Call("7", "two", List.of(a, b), false, () -> true);
        var question = Map.<String, Object>of("question", "查询");
        when(access.availableSkills(7, List.of(11L))).thenReturn(java.util.Set.of(11L));
        var correction = client.callTool(TOOL, question, "7", both);
        assertEquals("SKILL_CONTEXT_REQUIRED", correction.code());
        assertEquals(Map.of("available_skills", List.of(Map.of("skillId", a.skillId(), "description", "报价"))),
                correction.body());
        assertEquals("FORBIDDEN", client.callTool(TOOL, Map.of("question", "查询", "skillId", b.skillId()),
                "7", both).code());
        for (String name : List.of("quote", a.skillId())) {
            var denied = client.callTool(TOOL, Map.of("question", "查询", "skillId", name), "7", ordinary);
            assertEquals("SKILL_CONTEXT_INVALID", denied.code());
            assertNull(denied.body());
        }
        assertFalse(client.callTool(TOOL, question, "8", both).success());
        assertFalse(methods.contains("tools/call"));
        when(access.forSkill(7, 11)).thenReturn(List.of(A));
        var one = new SkillTurn.Call("7", "one", List.of(a), false, () -> true);
        assertTrue(client.callTool(TOOL, question, "7", one).success());
        assertFalse(sent.get().path("arguments").has("skillId"));
        verify(access, times(2)).forSkill(7, 11);
        verify(access, never()).accessible(anyLong());
    }

    @Test void onlyExactLoadedSdkIdCanSelectPlatformSkill() {
        var candidate = new SkillTurn.Candidate(11, "quote_jdbc_agentscope_skills", "报价", true);
        var call = new SkillTurn.Call("7", "ask", List.of(candidate), false, () -> true);
        var client = new RagflowMcpClient(config(), (p, t, u) -> {}, access);
        client.listTools();
        when(access.availableSkills(7, List.of(11L))).thenReturn(java.util.Set.of(11L));
        for (String id : List.of("quote", "quote_other_source", "11")) {
            var rejected = client.callTool(TOOL, Map.of("question", "查", "skillId", id), "7", call);
            assertEquals("SKILL_CONTEXT_INVALID", rejected.code());
        }
        for (var args : List.of(Map.<String, Object>of("question", "查", "skill_name", "quote"),
                Map.<String, Object>of("question", "查", "skillId", 11),
                Map.<String, Object>of("question", "查", "skillId", " "))) {
            assertEquals("INVALID_ARGUMENT", client.callTool(TOOL, args, "7", call).code());
        }
        assertFalse(methods.contains("tools/call"));
        verify(access, never()).forSkill(anyLong(), anyLong());
        when(access.forSkill(7, 11)).thenReturn(List.of(B));
        assertTrue(client.callTool(TOOL, Map.of("question", "查", "skillId", candidate.skillId()), "7", call).success());
        assertEquals(List.of("B"), scopes.get("查"));
        assertFalse(sent.get().path("arguments").has("skillId"));
        verify(access, times(2)).forSkill(7, 11);
        verify(access, never()).accessible(anyLong());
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
            context.registerBean(KnowledgeAccessService.class, () -> access);
            context.register(RagflowConfiguration.class);
            context.refresh();
            var service = context.getBean(McpServer.class);
            assertInstanceOf(ManagedMcpServer.class, service);
            var evidence = new AtomicReference<String>();
            var repo = mock(VersionedSkillRepository.class);
            var empty = new VersionedSkillRepository.Snapshot(List.of(), Map.of());
            when(repo.capture(anyString(), anyString())).thenReturn(empty);
            when(repo.restore(anyString(), anyString(), anyString())).thenReturn(empty);
            when(repo.getSource()).thenReturn("fixture");
            try (var sessions = new ChatSessions(workspace, model(evidence), null, "1",
                    db.display, db.readModels, null, List.of(service), repo)) {
                assertNotNull(registry.loaded("ragflow", TOOL));
                sessions.submit("test", "query", "请查知识库中的样例编号");
                long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
                while (System.nanoTime() < end && (evidence.get() == null || sessions.pendingTask("test") != null
                        || sessions.snapshot("test").activeRun() != null)) Thread.sleep(40);
                assertNotNull(evidence.get());
                assertTrue(evidence.get().contains("R-729"), evidence::get);
                assertTrue(evidence.get().contains("手册"));
                assertFalse(evidence.get().contains("private"));
                assertFalse(sent.get().path("arguments").has("search_all"));
                assertEquals("A", sent.get().path("arguments").path("dataset_ids").get(0).asText());
                assertEquals("ranker@instance@provider", sent.get().path("arguments").path("rerank_id").asText());
                assertEquals(5, sent.get().path("arguments").path("page_size").asInt());
                verify(guard, atLeastOnce()).check(eq("ragflow"), eq(TOOL), anyString());
                assertTrue(sessions.view("test").view().toString().contains("查到编号 R-729"));

                // 另一会话只允许 A，MCP 却返回 B。核对下一次模型输入、持久化事件与展示均无泄露。
                evidence.set(null);
                hit = "B";
                sessions.submit("denied", "blocked", "请查知识库中的样例编号");
                long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
                while (!sessions.task("denied", "blocked").settled() && System.nanoTime() < deadline)
                    Thread.sleep(40);
                assertEquals("completed", sessions.task("denied", "blocked").status());
                assertNotNull(evidence.get());
                assertTrue(evidence.get().contains("KNOWLEDGE_SCOPE_INVALID"));
                assertFalse(evidence.get().contains("R-729"));
                var log = sessions.log("denied");
                for (var event : log.scan(0, log.head().seq())) assertFalse(event.payloadJson().contains("R-729"));
                assertFalse(sessions.view("denied").view().toString().contains("R-729"));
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
