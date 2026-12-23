package com.beyondzy.demo.session;

import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.service.chat.impl.AnswerActionServiceImpl;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;
import static org.junit.jupiter.api.Assertions.*;

/** 真实日志、Inbox与隔离H2，验证新交互不篡改执行事实。 */
class ChatInteractionDesignTest {
    @TempDir Path workspace;
    static class Script implements Model {
        final AtomicInteger original = new AtomicInteger(), rewrites = new AtomicInteger();
        volatile boolean invalidRewrite;
        public String getModelName() { return "interaction-script"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            if (tools.isEmpty()) {
                rewrites.incrementAndGet();
                assertInstanceOf(ToolChoice.None.class, options.getToolChoice());
                return Flux.just(ChatResponse.builder().id("rewrite").content(invalidRewrite
                        ? List.of(ToolUseBlock.builder().id("forbidden").name("write_note").input(Map.of()).build())
                        : List.of(TextBlock.builder().text("A会议室，明天15点，结果待核验。").build())).finishReason("stop").build());
            }
            original.incrementAndGet();
            String user = messages.stream().filter(m -> m.getRole() == MsgRole.USER).reduce((a,b) -> b).map(Msg::getTextContent).orElse("");
            boolean answered = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                    .anyMatch(result -> "choice".equals(result.getId()));
            if (user.contains("选择") && !answered) {
                var choice = Map.<String, Object>of("question", "请选择会议室", "options", List.of(
                        Map.of("id", "a", "label", "A会议室"), Map.of("id", "b", "label", "B会议室"),
                        Map.of("id", "other", "label", "手动填写会议室")));
                return Flux.just(ChatResponse.builder().id("choose")
                        .content(List.of(ToolUseBlock.builder().id("choice").name("request_user_choice")
                                .input(choice).content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(choice)).build()))
                        .finishReason("tool_calls").build());
            }
            String text = user.contains("预订") ? "请补充会议时长" : "A会议室，明天15点，结果待核验。";
            return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString())
                    .content(List.of(TextBlock.builder().text(text).build())).finishReason("stop").build());
        }
    }
    private static void settled(ChatSessions sessions, String thread, String request) throws Exception {
        long end = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
        while (!sessions.task(thread, request).settled() && System.nanoTime() < end) Thread.sleep(25);
        assertEquals("completed", sessions.task(thread, request).status());
    }
    private static HitlService.Interaction waiting(ChatSessions sessions, String thread) throws Exception {
        long end = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < end) {
            var log = sessions.log(thread);
            var head = log.head();
            var facts = new ArrayList<io.agentscope.core.session.SessionEvent>(); log.scan(0, head.seq()).forEach(facts::add);
            var inputs = new ArrayList<io.agentscope.core.session.SessionEvent>(); log.inbox().scan(0, log.inbox().head().seq()).forEach(inputs::add);
            var view = HitlService.projectForDisplay(facts, inputs, head);
            var entry = view.values().stream().filter(i -> i.hitl().canRespond()).findFirst();
            if (entry.isPresent()) return entry.get();
            Thread.sleep(25);
        }
        throw new AssertionError("没有进入待选择状态");
    }

    @Test void clarificationUsesNextTurnInSameSession() throws Exception {
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, new Script())) {
            sessions.submit("clarify", "first", "预订会议"); settled(sessions, "clarify", "first");
            assertTrue(sessions.snapshot("clarify").pending().isEmpty());
            sessions.submit("clarify", "second", "一小时"); settled(sessions, "clarify", "second");
            assertEquals(2, sessions.snapshot("clarify").messages().stream().filter(m -> m.getRole() == MsgRole.USER).count());
            assertNotEquals(sessions.task("clarify", "first").turnId(), sessions.task("clarify", "second").turnId());
        }
    }

    @Test void businessChoiceSurvivesRestartAndRejectsInventedOrConflictingSelection() throws Exception {
        try (var db = new ChatTestDatabase()) {
            String turn;
            try (var sessions = db.sessions(workspace, new Script())) {
                sessions.submit("choose", "choose-request", "选择会议室");
                turn = waiting(sessions, "choose").turnId();
                sessions.projection().sync("choose");
            }
            // 模拟升级前已经挂起的选择，原会话没有新事件也应恢复自填标记。
            db.jdbc.update("UPDATE rm_head SET checkpoint = REPLACE(checkpoint, ?, ?)",
                    "\"format\":" + com.beyondzy.demo.readmodel.ChatItems.CHECKPOINT_FORMAT, "\"format\":8");
            db.jdbc.update("UPDATE rm_item SET payload = REPLACE(payload, 'requiresInput', 'legacyFlag')");
            try (var sessions = db.sessions(workspace, new Script())) {
                var pending = waiting(sessions, "choose");
                assertEquals(turn, pending.turnId());
                sessions.projection().sync("choose");
                var card = sessions.projection().store().pending("choose").getFirst();
                assertTrue(com.beyondzy.demo.readmodel.ReadModelStore.json(card.item()).contains("\"requiresInput\":true"));
                assertThrows(IllegalArgumentException.class, () -> sessions.choose("choose", "choice", "invented"));
                assertThrows(IllegalArgumentException.class, () -> sessions.answer("choose", "choice", "approve", ""));
                var receipt = sessions.choose("choose", "choice", "a");
                assertEquals(receipt.commandId(), sessions.choose("choose", "choice", "a").commandId());
                assertThrows(IllegalStateException.class, () -> sessions.choose("choose", "choice", "b"));
                settled(sessions, "choose", receipt.commandId());
                assertTrue(sessions.snapshot("choose").pending().isEmpty());
                assertEquals(receipt.commandId(), sessions.choose("choose", "choice", "a").commandId());
            }
        }
    }

    @Test void otherChoiceRestoresTextAndOnlyAcceptsIdenticalRetries() throws Exception {
        try (var db = new ChatTestDatabase()) {
            String command;
            try (var sessions = db.sessions(workspace, new Script())) {
                sessions.submit("custom", "ask", "选择会议室");
                waiting(sessions, "custom");
                for (String invalid : List.of(" ", "字".repeat(1001))) {
                    assertThrows(IllegalArgumentException.class, () -> sessions.choose("custom", "choice", "other", invalid));
                }
                for (String preset : List.of("a", "__decline")) {
                    assertThrows(IllegalArgumentException.class, () -> sessions.choose("custom", "choice", preset, "附加文本"));
                }
                command = sessions.choose("custom", "choice", "other", " 三楼小会议室 ").commandId();
                settled(sessions, "custom", command);
                var answer = sessions.snapshot("custom").messages().stream()
                        .flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                        .filter(block -> "choice".equals(block.getId())).flatMap(block -> block.getOutput().stream())
                        .filter(TextBlock.class::isInstance).map(TextBlock.class::cast).findFirst().orElseThrow();
                assertEquals(Map.of("optionId", "other", "label", "手动填写会议室", "otherText", "三楼小会议室", "declined", false),
                        io.agentscope.core.util.JsonUtils.getJsonCodec().fromJson(answer.getText(), Map.class));
            }
            try (var sessions = db.sessions(workspace, new Script())) {
                assertEquals(command, sessions.choose("custom", "choice", "other", "三楼小会议室").commandId());
                assertThrows(IllegalStateException.class, () -> sessions.choose("custom", "choice", "other", "四楼会议室"));
            }
        }
    }

    @Test void cancelledChoiceDoesNotResumeOrAcceptALaterSelection() throws Exception {
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, new Script())) {
            sessions.submit("cancel-choice", "request", "选择会议室");
            var pending = waiting(sessions, "cancel-choice");
            assertEquals("cancelled", sessions.cancelPending("cancel-choice", pending.turnId()).get("status"));
            assertThrows(IllegalStateException.class, () -> sessions.choose("cancel-choice", "choice", "a"));
        }
    }

    @Test void rewritingAndFeedbackPersistWithoutChangingExecutionOrCallingTools() throws Exception {
        var model = new Script();
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, model);
             var service = new AnswerActionServiceImpl(sessions, db.answerVersions, db.answerFeedback)) {
            sessions.submit("answer", "original", "查询结果"); settled(sessions, "answer", "original");
            String message = sessions.snapshot("answer").messages().stream().filter(m -> m.getRole() == MsgRole.ASSISTANT).reduce((a,b) -> b).orElseThrow().getId();
            UserContext.call("1", () -> {
                var meta = service.describe("answer", List.of(message)).get(message);
                assertTrue(meta.canRegenerate());
                long seq = sessions.log("answer").head().seq(), inbox = sessions.log("answer").inbox().head().seq();
                var version = service.regenerate("answer", message, "rewrite-request", meta.contentHash());
                assertEquals(version.id(), service.regenerate("answer", message, "rewrite-request", meta.contentHash()).id());
                for (int i = 0; i < 200 && !service.body("answer", message, version.id()).status().equals("COMPLETED"); i++) {
                    try { Thread.sleep(20); } catch (InterruptedException e) { throw new RuntimeException(e); }
                }
                assertEquals("COMPLETED", service.body("answer", message, version.id()).status());
                assertEquals(seq, sessions.log("answer").head().seq()); assertEquals(inbox, sessions.log("answer").inbox().head().seq());
                assertEquals(1, model.original.get()); assertEquals(1, model.rewrites.get());
                var f = service.feedback("answer", message, version.id(), "down", "需要更清晰", 0);
                assertEquals(1, f.revision());
                assertEquals(f, service.feedback("answer", message, version.id(), "down", "需要更清晰", 0));
                assertThrows(IllegalStateException.class, () -> service.feedback("answer", message, version.id(), "up", "", 0));
                assertNull(service.feedback("answer", message, version.id(), null, "", f.revision()).rating());
                assertFalse(service.describe("answer", List.of(message)).get(message).feedback().containsKey("original"));
                UserContext.run("2", () -> assertThrows(IllegalArgumentException.class, () -> service.body("answer", message, version.id())));
                model.invalidRewrite = true;
                var invalid = service.regenerate("answer", message, "invalid-model-output", meta.contentHash());
                for (int i = 0; i < 200 && !service.body("answer", message, invalid.id()).status().equals("FAILED"); i++) {
                    try { Thread.sleep(20); } catch (InterruptedException e) { throw new RuntimeException(e); }
                }
                assertEquals("FAILED", service.body("answer", message, invalid.id()).status());
                assertEquals(seq, sessions.log("answer").head().seq());
                assertEquals(1, model.original.get());
                model.invalidRewrite = false;
                return null;
            });
            sessions.submit("answer", "newer", "新问题"); settled(sessions, "answer", "newer");
            UserContext.run("1", () -> {
                assertFalse(service.describe("answer", List.of(message)).get(message).canRegenerate());
                assertThrows(IllegalStateException.class, () -> service.regenerate("answer", message, "old-request", AnswerActionServiceImpl.hash("A会议室，明天15点，结果待核验。")));
            });
        }
    }
}
