package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.config.chat.*;
import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionInbox;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import reactor.core.publisher.Flux;

/** C1实例真正关闭后从文件Inbox/SessionLog恢复；重启模型不保存阶段状态。 */
class OpenUiCatalogRecoveryTest {
    @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.NEVER) Path workspace;
    static class ResumeModel extends OpenUiCatalogTest.Script {
        final boolean before;
        ResumeModel(boolean before) { this.before = before; }
        @Override public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            String title = ChatTestDatabase.titleInput(messages, tools);
            if (title != null) return reply(TextBlock.builder().text(title).build());
            var results = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream()).toList();
            boolean loader = tools.stream().anyMatch(t -> OpenUiPolicy.TOOL_NAME.equals(t.getName()));
            String text = ReadModelStore.json(messages);
            seen.add(new OpenUiCatalogTest.Seen("resume", loader, (int) results.stream().filter(OpenUiCatalogTest.Script::full).count(), text));
            boolean choice = results.stream().anyMatch(r -> "before-choice".equals(r.getId()));
            boolean wrote = results.stream().anyMatch(r -> "business-call".equals(r.getId()));
            boolean loaded = results.stream().anyMatch(OpenUiCatalogTest.Script::full);
            boolean markdown = messages.stream().filter(m -> m.getRole() == MsgRole.SYSTEM).anyMatch(m -> m.getTextContent().contains("仅使用Markdown"));
            if (before && !choice) {
                var input = Map.<String, Object>of("question", "请选择受控方案", "options", List.of(Map.of("id", "a", "label", "方案A")));
                return reply(ToolUseBlock.builder().id("before-choice").name("request_user_choice").input(input).content(ReadModelStore.json(input)).build());
            }
            if (markdown || !loader && !loaded) return reply(TextBlock.builder().text("Markdown安全恢复，业务事实保持。").build());
            if (!loaded && loader) return reply(ToolUseBlock.builder().id("catalog-" + UUID.randomUUID()).name(OpenUiPolicy.TOOL_NAME).input(Map.of()).content("{}").build());
            if (!before && !wrote) return reply(ToolUseBlock.builder().id("business-call").name("controlled_write").input(Map.of("value", "fixture")).content("{\"value\":\"fixture\"}").build());
            return reply(TextBlock.builder().text("恢复完成。\n\n```openui-lang\nroot = TextContent(\"受控恢复完成\")\n```").build());
        }
    }
    static McpServer business(AtomicInteger calls) {
        return new McpServer() {
            public String id() { return "controlled"; }
            public List<McpToolDefinition> listTools() { return List.of(new McpToolDefinition("controlled_write", "隔离受控写入计数", Map.of("type", "object", "properties", Map.of("value", Map.of("type", "string"))), true)); }
            public McpCallResult callTool(String name, Map<String, Object> input, String user) { calls.incrementAndGet(); return McpCallResult.success(Map.of("status", "VERIFIED", "value", "fixture")); }
        };
    }
    static Map<String, Object> accepted(ChatSessions sessions, String thread) {
        var log = sessions.log(thread);
        for (var event : log.inbox().scan(0, log.inbox().head().seq())) if (event.type().equals("inbox/accepted")) {
            var command = event.payload(SessionInbox.Command.class);
            if (command.id().equals("first")) return command.messages().getFirst().getMetadata();
        }
        throw new AssertionError("缺少已持久化的原请求");
    }
    @BeforeAll static void resetReport() throws Exception { Files.deleteIfExists(Path.of("target/openui-c1-recovery.jsonl")); }
    @ParameterizedTest
    @CsvSource({"true,true", "false,true", "false,false", "true,false"})
    void acceptedNewFormatSurvivesClosedInstanceAndInlineRollback(boolean before, boolean generationAfter) throws Exception {
        var writes = new AtomicInteger(); var server = business(writes); Map<String, Object> pinned; String turn; long suspendedSeq;
        try (var db = new ChatTestDatabase()) {
            try (var sessions = db.sessionsWithDirectory(workspace, new ResumeModel(before), List.of(server), OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true))) {
                sessions.submit("recover", "first", "受控恢复", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.await(() -> sessions.pendingTask("recover") == null && !sessions.snapshot("recover").pending().isEmpty());
                pinned = Map.copyOf(accepted(sessions, "recover")); turn = sessions.task("recover", "first").turnId(); suspendedSeq = sessions.log("recover").head().seq();
                assertFalse(pinned.containsKey(OpenUiTurnMiddleware.PROMPT_KEY)); assertEquals(0, writes.get());
            }
            var restartedModel = new ResumeModel(before);
            try (var sessions = db.sessionsWithDirectory(workspace, restartedModel, List.of(server), OpenUiCatalogTest.policy(OpenUiGenerationMode.INLINE, generationAfter))) {
                assertEquals(turn, sessions.submit("recover", "first", "受控恢复", null, "unknown-retry-value", "unknown").turnId());
                assertEquals(pinned, accepted(sessions, "recover"));
                String command = before ? sessions.choose("recover", "before-choice", "a").commandId()
                        : sessions.answer("recover", "business-call", "approve", "").commandId();
                OpenUiCatalogTest.settled(sessions, "recover", command);
                assertEquals(before ? 0 : 1, writes.get());
                assertTrue(restartedModel.seen.stream().allMatch(s -> s.fullResults() <= 1));
                assertEquals(generationAfter, restartedModel.seen.getLast().text().contains("Component Signatures"));
                var facts = OpenUiCatalogTest.facts(sessions, "recover");
                long full = facts.stream().filter(e -> e.type().equals("action/end") && e.payloadJson().contains("Component Signatures")).count();
                assertEquals(before && !generationAfter ? 0 : 1, full);
                var policy = (Map<?, ?>) pinned.get(OpenUiPolicy.POLICY_KEY);
                var evidence = new LinkedHashMap<String, Object>();
                evidence.putAll(Map.of("beforeCatalog", before, "generationAfter", generationAfter, "acceptedMode", policy.get("mode"), "restartMode", "inline",
                        "catalogRevision", policy.get("catalogRevision"), "catalogSha256", policy.get("catalogSha256"), "turnId", turn,
                        "fullCatalogExecutions", full, "businessExecutions", writes.get(), "instances", 2));
                evidence.put("requestId", "first"); evidence.put("workspace", workspace.toString());
                evidence.put("suspendedSeq", suspendedSeq); evidence.put("restoredSeq", sessions.log("recover").head().seq());
                Files.writeString(Path.of("target/openui-c1-recovery.jsonl"), ReadModelStore.json(evidence) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                assertTrue(facts.stream().noneMatch(e -> e.type().equals("interaction/requested") && e.payloadJson().contains(OpenUiPolicy.TOOL_NAME)));
            }
        }
    }
    @Test void nativeConversationCompactorPreservesBoundedCatalogRecovery() throws Exception {
        var summaries = new AtomicInteger();
        Model summaryModel = new Model() {
            public String getModelName() { return "controlled-native-summary"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                summaries.incrementAndGet();
                return OpenUiCatalogTest.Script.reply(TextBlock.builder().text("历史普通问答已完成。继续当前用户意图，界面目录由平台提供，业务状态不变。").build());
            }
        };
        var config = io.agentscope.harness.agent.memory.compaction.CompactionConfig.builder().triggerMessages(3).triggerTokens(3000)
                .keepMessages(2).keepTokens(500).keepTokensMin(100).keepTokensMax(500).reserved(0).flushBeforeCompact(false).model(summaryModel).build();
        try (var manager = new io.agentscope.harness.agent.workspace.WorkspaceManager(workspace); var db = new ChatTestDatabase()) {
            var nativeCompaction = new io.agentscope.harness.agent.middleware.CompactionMiddleware(manager, summaryModel, config);
            var model = new OpenUiCatalogTest.Script();
            try (var sessions = db.sessionsWithDirectory(workspace, model, List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true), List.of(nativeCompaction))) {
                sessions.submit("compaction", "ordinary", "普通历史问答".repeat(50), null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.settled(sessions, "compaction", "ordinary");
                sessions.submit("compaction", "ui", "按需界面", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.settled(sessions, "compaction", "ui");
                assertTrue(summaries.get() > 0); assertTrue(model.seen.stream().allMatch(o -> o.fullResults() <= 1));
                // 真实框架仍把摘要写入上下文，任何对外展示都只能看到两次主动提交。
                var facts = OpenUiCatalogTest.facts(sessions, "compaction");
                assertTrue(facts.stream().anyMatch(e -> "message/user".equals(e.type())
                        && e.payloadJson().contains("__compaction_summary__")));
                var expected = List.of("普通历史问答".repeat(50), "按需界面");
                sessions.projection().sync("compaction");
                var page = sessions.projection().store().page("compaction", 50, null);
                assertAll(
                        () -> assertEquals(expected, page.items().stream().filter(i -> "user".equals(i.item().get("role")))
                                .map(i -> i.item().get("text")).toList()),
                        () -> assertEquals(expected, sessions.snapshot("compaction").messages().stream()
                                .filter(m -> m.getRole() == MsgRole.USER).map(Msg::getTextContent).toList()),
                        () -> assertEquals(expected, sessions.display("compaction").messages().stream()
                                .filter(m -> m.role().equals("user")).map(ThreadCatalog.DisplayMessage::text).toList()),
                        () -> assertEquals(expected, sessions.shareSnapshot("compaction").messages().stream()
                                .filter(m -> m.role().equals("user")).map(ChatSessions.SharedMessage::text).toList()));
                long loads = OpenUiCatalogTest.facts(sessions, "compaction").stream().filter(e -> e.type().equals("action/end") && e.payloadJson().contains("Component Signatures")).count();
                assertTrue(loads >= 1 && loads <= 2);
                Files.writeString(Path.of("target/openui-c1-recovery.jsonl"), ReadModelStore.json(Map.of("nativeCompaction", true,
                        "summaryCalls", summaries.get(), "fullCatalogExecutions", loads, "workspace", workspace.toString())) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        }
    }
    @Test void nativeEvictionAllowsOneReloadThenStopsWithoutFilesystemTool() throws Exception {
        var config = io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig.builder()
                .maxResultChars(2000).previewChars(100).evictionPath(".native-openui-eviction").excludedToolNames(Set.of()).build();
        var nativeEviction = new io.agentscope.harness.agent.middleware.ToolResultEvictionMiddleware(
                new io.agentscope.harness.agent.filesystem.local.LocalFilesystem(workspace), config);
        var model = new OpenUiCatalogTest.Script();
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model, List.of(),
                OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true), List.of(nativeEviction))) {
            sessions.submit("eviction", "first", "按需界面", null, OpenUiTurnMiddleware.VERSION, "web-pc");
            OpenUiCatalogTest.settled(sessions, "eviction", "first");
            long loads = OpenUiCatalogTest.facts(sessions, "eviction").stream().filter(e -> e.type().equals("action/end") && e.payloadJson().contains("Component Signatures")).count();
            assertEquals(2, loads); assertFalse(model.seen.getLast().loaderVisible()); assertEquals(0, model.seen.getLast().fullResults());
            assertTrue(ReadModelStore.json(sessions.snapshot("eviction")).contains("Markdown降级"));
            assertTrue(Files.exists(workspace.resolve(".native-openui-eviction")));
            Files.writeString(Path.of("target/openui-c1-recovery.jsonl"), ReadModelStore.json(Map.of("nativeEviction", true,
                    "maxResultChars", 2000, "previewChars", 100, "fullCatalogExecutions", loads, "fallback", "markdown")) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }
    @Test void historicalR1ActuallyResumesWithCurrentManifestAfterInstanceClose() throws Exception {
        Path manifest = Path.of(OpenUiPolicy.class.getResource("/openui/catalog-manifest.json").toURI()).toAbsolutePath().normalize();
        assertTrue(manifest.startsWith(Path.of("target/classes").toAbsolutePath().normalize()));
        String saved = Files.readString(manifest); var value = ReadModelStore.decode(saved, Map.class);
        var old = ((List<?>) value.get("catalogs")).stream().map(v -> (Map<?, ?>) v).filter(v -> "r1".equals(v.get("catalogRevision"))).findFirst().orElseThrow();
        var historical = new LinkedHashMap<String, Object>(); value.forEach((k, v) -> historical.put(String.valueOf(k), v)); historical.put("catalogs", List.of(old));
        try (var db = new ChatTestDatabase()) {
            Map<String, Object> pinned;
            try {
                Files.writeString(manifest, ReadModelStore.json(historical));
                try (var sessions = db.sessionsWithDirectory(workspace, new ResumeModel(true), List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true))) {
                    sessions.submit("old-r1", "first", "旧目录挂起", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                    OpenUiCatalogTest.await(() -> !sessions.snapshot("old-r1").pending().isEmpty()); pinned = Map.copyOf(accepted(sessions, "old-r1"));
                    assertEquals("r1", ((Map<?, ?>) pinned.get(OpenUiPolicy.POLICY_KEY)).get("catalogRevision"));
                }
            } finally { Files.writeString(manifest, saved); }
            try (var sessions = db.sessionsWithDirectory(workspace, new ResumeModel(true), List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.INLINE, true))) {
                var receipt = sessions.choose("old-r1", "before-choice", "a"); OpenUiCatalogTest.settled(sessions, "old-r1", receipt.commandId());
                assertEquals(pinned, accepted(sessions, "old-r1"));
                assertTrue(OpenUiCatalogTest.facts(sessions, "old-r1").stream().anyMatch(e -> e.type().equals("action/end") && e.payloadJson().contains("Component Signatures")));
                Files.writeString(Path.of("target/openui-c1-recovery.jsonl"), ReadModelStore.json(Map.of("catalogRevision", "r1", "historicalRestart", true,
                        "workspace", workspace.toString(), "instances", 2, "currentRevision", OpenUiPolicy.catalogManifest().get("catalogRevision"))) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        }
    }
        @Test void compatibleNewRevisionDoesNotReplaceAnAcceptedRevision() throws Exception {
        try (var db = new ChatTestDatabase()) {
            Map<String, Object> original;
            try (var sessions = db.sessionsWithDirectory(workspace, new ResumeModel(true), List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true))) {
                sessions.submit("revision", "first", "目录前挂起", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.await(() -> !sessions.snapshot("revision").pending().isEmpty()); original = Map.copyOf(accepted(sessions, "revision"));
            }
            Path manifest = Path.of(OpenUiPolicy.class.getResource("/openui/catalog-manifest.json").toURI()).toAbsolutePath().normalize();
            assertTrue(manifest.startsWith(Path.of("target/classes").toAbsolutePath().normalize()));
            String saved = Files.readString(manifest); var value = ReadModelStore.decode(saved, Map.class);
            var old = (Map<?, ?>) ((List<?>) value.get("catalogs")).getFirst();
            Path r2 = manifest.getParent().resolve("catalogs/chat-ui-v1/r999.txt"); assertFalse(Files.exists(r2));
            String body = OpenUiPolicy.catalog((String) old.get("catalogRevision"), (String) old.get("sha256")) + "\n兼容修订测试：仅更新说明，组件语义不变。\n";
            var next = new LinkedHashMap<String, Object>(); old.forEach((k, v) -> next.put(String.valueOf(k), v));
            next.put("catalogRevision", "r999"); next.put("sha256", OpenUiPolicy.sha256(body)); next.put("resource", "/openui/catalogs/chat-ui-v1/r999.txt");
            var revised = new LinkedHashMap<String, Object>(); value.forEach((k, v) -> revised.put(String.valueOf(k), v)); revised.put("catalogs", List.of(next, old));
            try {
                Files.writeString(r2, body); Files.writeString(manifest, ReadModelStore.json(revised));
                var policy = OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true);
                assertEquals("r999", ((Map<?, ?>) policy.metadata("1", OpenUiTurnMiddleware.VERSION, "web-pc").get(OpenUiPolicy.POLICY_KEY)).get("catalogRevision"));
                try (var sessions = db.sessionsWithDirectory(workspace, new ResumeModel(true), List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.INLINE, true))) {
                    var receipt = sessions.choose("revision", "before-choice", "a"); OpenUiCatalogTest.settled(sessions, "revision", receipt.commandId());
                    assertEquals(original, accepted(sessions, "revision"));
                    assertTrue(OpenUiCatalogTest.facts(sessions, "revision").stream().anyMatch(e -> e.type().equals("action/end") && e.payloadJson().contains("Component Signatures")));
                }
            } finally { Files.writeString(manifest, saved); Files.deleteIfExists(r2); }
        }
    }
        @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"missing", "corrupt"})
    void unavailablePinnedAssetAfterRestartFallsBackWithoutDeletingLogs(String failure) throws Exception {
        try (var db = new ChatTestDatabase()) {
            try (var sessions = db.sessionsWithDirectory(workspace, new ResumeModel(true), List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true))) {
                sessions.submit("missing", "first", "目录前挂起", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.await(() -> !sessions.snapshot("missing").pending().isEmpty());
            }
            Path asset = Path.of(OpenUiPolicy.class.getResource(String.valueOf(OpenUiPolicy.catalogManifest().get("resource"))).toURI()).toAbsolutePath().normalize();
            assertTrue(asset.startsWith(Path.of("target/classes").toAbsolutePath().normalize()));
            Path parked = asset.resolveSibling(asset.getFileName() + ".missing-isolated-test");
            Files.move(asset, parked);
            if (failure.equals("corrupt")) Files.writeString(asset, "HASH_MISMATCH_SYNTHETIC");
            try {
                var model = new ResumeModel(true);
                try (var sessions = db.sessionsWithDirectory(workspace, model, List.of(), OpenUiCatalogTest.policy(OpenUiGenerationMode.INLINE, true))) {
                    var receipt = sessions.choose("missing", "before-choice", "a"); OpenUiCatalogTest.settled(sessions, "missing", receipt.commandId());
                    assertTrue(model.seen.stream().noneMatch(OpenUiCatalogTest.Seen::loaderVisible));
                    assertTrue(ReadModelStore.json(sessions.snapshot("missing")).contains("Markdown安全恢复"));
                    assertTrue(sessions.log("missing").head().seq() > 0);
                }
            } finally { Files.move(parked, asset, StandardCopyOption.REPLACE_EXISTING); }
        }
    }
}
