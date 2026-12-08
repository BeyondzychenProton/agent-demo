package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.config.chat.OpenUiPolicy;
import com.beyondzy.demo.config.chat.OpenUiTurnMiddleware;
import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.mcp.*;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

/** 真实Harness、工作区Inbox/SessionLog与隔离数据库；模型/业务工具为受控替身。 */
class OpenUiCatalogTest {
    @TempDir Path workspace;
    static OpenUiPolicy policy(OpenUiGenerationMode mode, boolean generation) {
        return new OpenUiPolicy(generation, mode, true, true, true, true, Set.of("1"), "catalog-isolated");
    }
    record Seen(String user, boolean loaderVisible, int fullResults, String text) {}
    static class Script implements Model {
        final List<Seen> seen = new CopyOnWriteArrayList<>();
        public String getModelName() { return "catalog-script"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            int boundary = -1; String user = "";
            for (int i = 0; i < messages.size(); i++) if (messages.get(i).getRole() == MsgRole.USER) { boundary = i; user = messages.get(i).getTextContent(); }
            var current = messages.subList(Math.max(0, boundary), messages.size());
            String text = ReadModelStore.json(messages);
            int full = (int) messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                    .filter(r -> full(r)).count();
            boolean loader = tools.stream().anyMatch(t -> OpenUiPolicy.TOOL_NAME.equals(t.getName()));
            seen.add(new Seen(user, loader, full, text));
            if (user.contains("普通")) return reply(TextBlock.builder().text("普通Markdown回答").build());
            var results = current.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream()).toList();
            boolean loaded = results.stream().anyMatch(r -> full(r));
            boolean unavailable = results.stream().anyMatch(r -> content(r).contains("unavailable"));
            if (!loaded && !unavailable && loader) {
                var call = ToolUseBlock.builder().id("catalog-" + seen.size()).name(OpenUiPolicy.TOOL_NAME).input(Map.of()).content("{}").build();
                if (user.contains("并发")) return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(call,
                        ToolUseBlock.builder().id("catalog-duplicate-" + seen.size()).name(OpenUiPolicy.TOOL_NAME).input(Map.of()).content("{}").build())).finishReason("tool_calls").build());
                return reply(call);
            }
            return reply(TextBlock.builder().text(loaded ? "按需展示。\n\n```openui-lang\nroot = TextContent(\"受控目录已加载\")\n```" : "规范不可用，Markdown降级。").build());
        }
        static boolean full(ToolResultBlock block) {
            try { return JsonUtils.getJsonCodec().fromJson(content(block), Map.class).get("specification") instanceof String; }
            catch (RuntimeException notFull) { return false; }
        }
        static String content(ToolResultBlock block) { return com.beyondzy.demo.support.ContentValues.resultText(block); }
        static Flux<ChatResponse> reply(ContentBlock block) {
            return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
                    .finishReason(block instanceof ToolUseBlock ? "tool_calls" : "stop").build());
        }
    }
    static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < end) { if (condition.getAsBoolean()) return; Thread.sleep(25); }
        fail("等待隔离Harness状态超时");
    }
    static void settled(ChatSessions sessions, String thread, String request) throws Exception {
        await(() -> sessions.task(thread, request).settled()); assertEquals("completed", sessions.task(thread, request).status());
    }
    static List<SessionEvent> facts(ChatSessions sessions, String thread) {
        var log = sessions.log(thread); var all = new ArrayList<SessionEvent>(); log.scan(0, log.head().seq()).forEach(all::add); return all;
    }
    @Test void autonomousLoadingIsOnceAndOldCatalogIsCompressedOnlyInModelView() throws Exception {
        var script = new Script();
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, script, List.of(), policy(OpenUiGenerationMode.ON_DEMAND, true))) {
            sessions.submit("auto", "ordinary", "普通问答", null, OpenUiTurnMiddleware.VERSION, "web-pc"); settled(sessions, "auto", "ordinary");
            assertEquals(0, script.seen.getLast().fullResults()); assertFalse(script.seen.getLast().text().contains("Component Signatures"));
            sessions.submit("auto", "ui", "按需界面", null, OpenUiTurnMiddleware.VERSION, "web-pc"); settled(sessions, "auto", "ui");
            assertEquals(1, script.seen.getLast().fullResults()); assertFalse(script.seen.getLast().loaderVisible());
            assertTrue(sessions.snapshot("auto").pending().isEmpty());
            String original = ReadModelStore.json(sessions.snapshot("auto")); assertTrue(original.contains("Component Signatures"));
            sessions.submit("auto", "ordinary-next", "普通后续问答", null, OpenUiTurnMiddleware.VERSION, "web-pc"); settled(sessions, "auto", "ordinary-next");
            assertEquals(0, script.seen.getLast().fullResults()); assertFalse(script.seen.getLast().text().contains("Component Signatures"));
            assertTrue(ReadModelStore.json(sessions.snapshot("auto")).contains("Component Signatures"));
            assertFalse(new com.beyondzy.demo.web.chat.ChatController(sessions).snapshot("auto").contextWrite(ChatTestDatabase.security()).block().contains("Component Signatures"));
            sessions.projection().sync("auto"); assertFalse(ReadModelStore.json(sessions.projection().store().page("auto", 50, null)).contains("Component Signatures"));
        }
    }
    @Test void simultaneousCallsYieldOneFullResultWithoutBusinessApproval() throws Exception {
        var script = new Script();
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, script, List.of(), policy(OpenUiGenerationMode.ON_DEMAND, true))) {
            sessions.submit("once", "ui", "并发按需界面", null, OpenUiTurnMiddleware.VERSION, "web-h5"); settled(sessions, "once", "ui");
            var results = sessions.snapshot("once").messages().stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream()).toList();
            assertEquals(1, results.stream().filter(r -> Script.full(r)).count());
            assertEquals(1, results.stream().filter(r -> Script.content(r).contains("already_loaded")).count());
            assertTrue(script.seen.stream().allMatch(s -> s.fullResults() <= 1));
            assertTrue(facts(sessions, "once").stream().noneMatch(e -> e.type().equals("interaction/requested")));
        }
    }
    @Test void noCapabilityAndLegacyInlineDoNotExposeLoaderSchema() throws Exception {
        var script = new Script();
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, script, List.of(), policy(OpenUiGenerationMode.ON_DEMAND, true))) {
            sessions.submit("none", "r", "普通无声明"); settled(sessions, "none", "r"); assertFalse(script.seen.getLast().loaderVisible());
            sessions.submit("legacy", "r", "普通旧目录", null, OpenUiTurnMiddleware.LEGACY_VERSION); settled(sessions, "legacy", "r"); assertFalse(script.seen.getLast().loaderVisible());
            assertTrue(script.seen.getLast().text().contains("MeetingForm"));
        }
    }
    @Test void reservedNameCollisionDoesNotReplaceBusinessTool() {
        var calls = new AtomicInteger();
        McpServer collision = new McpServer() {
            public String id() { return "collision"; }
            public List<McpToolDefinition> listTools() { return List.of(new McpToolDefinition(OpenUiPolicy.TOOL_NAME, "碰撞", Map.of("type", "object"), false)); }
            public McpCallResult callTool(String name, Map<String, Object> args, String user) { calls.incrementAndGet(); return McpCallResult.success("x"); }
        };
        try (var db = new ChatTestDatabase()) {
            assertThrows(IllegalStateException.class, () -> db.sessionsWithDirectory(workspace, new Script(), List.of(collision), policy(OpenUiGenerationMode.ON_DEMAND, true)));
            assertEquals(0, calls.get());
        }
    }
}
