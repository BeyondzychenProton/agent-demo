package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.config.chat.OpenUiTurnMiddleware;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

/** 用原生 Inbox 和隔离数据库验证能力不泄漏、幂等以及挂起后的目录恢复。 */
class OpenUiTurnTest {
    @Test void cardsRequireFrozenCatalog() {
        var policy=com.beyondzy.demo.support.ChatTestDatabase.openUiPolicy();
        assertNull(OpenUiTurnMiddleware.cardCatalog(java.util.Map.of("chat_ui_version","chat-ui-v1"),List.of(),policy));
        assertEquals("meeting-v1",OpenUiTurnMiddleware.cardCatalog(OpenUiTurnMiddleware.metadata("meeting-v1"),List.of(),policy));
    }
    @TempDir Path workspace;
    static class Script implements Model {
        final List<Boolean> uiSeen = new CopyOnWriteArrayList<>();
        public String getModelName() { return "openui-script"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            boolean ui = messages.stream().anyMatch(m -> m.getRole() == MsgRole.SYSTEM &&
                    (m.getTextContent().contains("支持 chat-ui-v1") || m.getTextContent().contains("MeetingForm(defaults")));
            uiSeen.add(ui);
            String user = messages.stream().filter(m -> m.getRole() == MsgRole.USER).reduce((a,b) -> b).map(Msg::getTextContent).orElse("");
            boolean answered = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream()).anyMatch(b -> "ui-choice".equals(b.getId()));
            if (user.contains("选择") && !answered) {
                Map<String, Object> args = Map.of("question", "请选择", "options", List.of(Map.of("id", "a", "label", "测试时段")));
                return Flux.just(ChatResponse.builder().id("choose").content(List.of(ToolUseBlock.builder().id("ui-choice")
                        .name("request_user_choice").input(args).content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(args)).build())).finishReason("tool_calls").build());
            }
            return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(TextBlock.builder().text(ui ? "UI开启" : "普通回答").build())).finishReason("stop").build());
        }
    }
    private static void settled(ChatSessions sessions, String thread, String request) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!sessions.task(thread, request).settled() && System.nanoTime() < end) Thread.sleep(25);
        assertEquals("completed", sessions.task(thread, request).status());
    }
    @Test void capabilityIsPinnedForRetryAndDoesNotLeakToNextTurn() throws Exception {
        var model = new Script();
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, model)) {
            sessions.submit("ui", "first", "会议条件", null, OpenUiTurnMiddleware.VERSION); settled(sessions, "ui", "first");
            var first = sessions.task("ui", "first");
            assertEquals(first.turnId(), sessions.submit("ui", "first", "会议条件", null, null).turnId());
            assertEquals(List.of(true), model.uiSeen);
            sessions.submit("ui", "second", "继续普通对话"); settled(sessions, "ui", "second");
            assertEquals(List.of(true, false), model.uiSeen);
            assertThrows(IllegalArgumentException.class, () -> sessions.submit("ui", "bad", "条件", null, "unknown"));
        }
    }
    @Test void sharedCatalogIsBusinessIndependentAndLegacyCatalogRemainsAvailable() {
        var shared = OpenUiTurnMiddleware.metadata(OpenUiTurnMiddleware.VERSION);
        var legacy = OpenUiTurnMiddleware.metadata(OpenUiTurnMiddleware.LEGACY_VERSION);
        String prompt = (String) shared.get(OpenUiTurnMiddleware.PROMPT_KEY);
        assertTrue(prompt.contains("ToolResult(")); assertTrue(prompt.contains("Form("));
        assertFalse(prompt.contains("MeetingForm")); assertFalse(prompt.contains("MeetingResult"));
        assertTrue(((String) legacy.get(OpenUiTurnMiddleware.PROMPT_KEY)).contains("MeetingForm"));
    }
    @Test void suspendedTurnRetainsUiCatalogAfterRestart() throws Exception {
        var model = new Script();
        try (var db = new ChatTestDatabase()) {
            try (var sessions = db.sessions(workspace, model)) {
                sessions.submit("resume", "first", "选择时段", null, OpenUiTurnMiddleware.VERSION);
                long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                while (sessions.snapshot("resume").pending().isEmpty() && System.nanoTime() < end) Thread.sleep(25);
                assertFalse(sessions.snapshot("resume").pending().isEmpty());
            }
            try (var sessions = db.sessions(workspace, model)) {
                var receipt = sessions.choose("resume", "ui-choice", "a"); settled(sessions, "resume", receipt.commandId());
                assertEquals(List.of(true, true), model.uiSeen);
                sessions.submit("resume", "new", "新普通请求"); settled(sessions, "resume", "new");
                assertEquals(false, model.uiSeen.getLast());
            }
        }
    }
}
