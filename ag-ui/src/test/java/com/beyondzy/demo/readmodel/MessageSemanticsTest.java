package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.service.chat.impl.AnswerActionServiceImpl;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static com.beyondzy.demo.readmodel.ProjectionServiceTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** 最终回答必须由日志确认，窗口位置、消息落定或 run 结束不能授予回答资格。 */
class MessageSemanticsTest {
    @TempDir Path workspace;

    private static Msg message(String id, String text) {
        return Msg.builder().id(id).role(MsgRole.ASSISTANT).textContent(text).build();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> view(ChatItems.Item item) {
        return ReadModelStore.decode(ReadModelStore.json(ThreadViewAssembler.item(item)), Map.class);
    }

    @Test void finalOutputPromotesTheSameItemAcrossBatchesAndRestart() {
        try (var db = new ChatTestDatabase()) {
            String cursor;
            long order;
            try (var sessions = db.sessions(workspace, new ModelStub())) {
                appendTo(sessions, chunk(1, "最终回答正在输出"));
                sessions.projection().sync("thread");
                var draft = sessions.projection().store().page("thread", 1, null).items().getFirst();
                assertEquals("unconfirmed", draft.item().get("purpose"));
                assertEquals("streaming", draft.item().get("completion"));
                appendTo(sessions, event(2, "message/assistant", Map.of("message", message("answer", "完整回答"))));
                sessions.projection().sync("thread");
                var settled = sessions.projection().store().page("thread", 1, null);
                assertEquals("unconfirmed", settled.items().getFirst().item().get("purpose"));
                assertEquals("completed", settled.items().getFirst().item().get("completion"));
                cursor = settled.eventCursor(); order = settled.items().getFirst().orderKey();
            }
            try (var sessions = db.sessions(workspace, new ModelStub())) {
                appendTo(sessions, event(3, "turn/output", Map.of("message", message("answer", "完整回答"), "status", "completed")),
                        event(4, "run/end", Map.of("status", "completed")));
                sessions.projection().sync("thread");
                var store = sessions.projection().store();
                var page = store.page("thread", 1, null);
                assertEquals(1, page.items().size());
                assertEquals("message:answer", page.items().getFirst().itemId());
                assertEquals(order, page.items().getFirst().orderKey());
                assertEquals("final", page.items().getFirst().item().get("purpose"));
                assertEquals("completed", page.items().getFirst().item().get("completion"));
                assertEquals("final", store.changes("thread", cursor).getLast().item().item().get("purpose"));
                assertEquals(ReadModelStore.json(sessions.view("thread").view().getFirst()), ReadModelStore.json(page.items().getFirst().item()));
            }
        }
    }

    @Test void completedRunWithoutOutputAndIncompleteOutputNeverBecomeCompletedAnswers() {
        for (String terminal : List.of("completed", "suspended", "failed", "interrupted")) {
            var reducer = new ChatItems();
            reducer.apply(chunk(1, "留下的文本"));
            reducer.apply(event(2, "message/assistant", Map.of("message", message("answer", "留下的文本"))));
            reducer.apply(event(3, "run/end", Map.of("status", terminal)));
            var item = reducer.drainChanges().getFirst();
            assertNotEquals("final", view(item).get("purpose"), terminal);
            if (Set.of("failed", "interrupted").contains(terminal)) assertEquals("incomplete", view(item).get("completion"));
        }
        var reducer = new ChatItems();
        reducer.apply(event(1, "turn/output", Map.of("message", message("answer", "不完整输出"), "status", "incomplete")));
        var incomplete = view(reducer.drainChanges().getFirst());
        assertEquals("final", incomplete.get("purpose"));
        assertEquals("incomplete", incomplete.get("completion"));
        assertEquals(false, incomplete.get("partial"));
        var interrupted = new ChatItems();
        interrupted.apply(chunk(1, "半段文本"));
        interrupted.apply(event(2, "run/end", Map.of("status", "failed")));
        var stopped = view(interrupted.drainChanges().getFirst());
        assertEquals("incomplete", stopped.get("completion"));
        assertEquals(false, stopped.get("partial"));
    }

    @Test void toolPreambleIsCommentaryWithoutNeedingAnyFollowingItem() {
        var reducer = new ChatItems();
        var preamble = Msg.builder().id("preamble").role(MsgRole.ASSISTANT).content(List.of(
                TextBlock.builder().text("我先查一下").build(),
                ToolUseBlock.builder().id("time").name("get_current_time").input(Map.of()).build())).build();
        reducer.apply(event(1, "message/assistant", Map.of("message", preamble)));
        var text = reducer.drainChanges().stream().filter(i -> "message".equals(i.kind())).findFirst().orElseThrow();
        assertEquals("commentary", view(text).get("purpose"));
        assertEquals("completed", view(text).get("completion"));
        assertFalse(text.isCompletedAnswer());
    }

    @Test void historicalBaselineDoesNotStayInThePendingOutputCheckpoint() {
        var reducer = new ChatItems();
        var state = io.agentscope.core.state.AgentState.builder()
                .context(List.of(message("history", "历史文本"))).build();
        reducer.apply(event(1, "migration/baseline", Map.of("stateJson", ReadModelStore.json(state))));
        reducer.apply(event(2, "run/end", Map.of("status", "completed")));
        var history = reducer.drainChanges().getFirst();
        assertEquals("unconfirmed", view(history).get("purpose"));
        assertFalse(history.isCompletedAnswer());
        reducer.compact();
        assertTrue(reducer.checkpoint().openItems().isEmpty());
    }

    @Test void replayedAssistantMessageCannotUpgradeAnIncompleteFinalOutput() {
        var reducer = new ChatItems();
        var answer = message("answer", "未完成的最终输出");
        reducer.apply(event(1, "turn/output", Map.of("message", answer, "status", "incomplete")));
        var output = reducer.drainChanges().getFirst();
        reducer.compact();
        var restored = new ChatItems(id -> output);
        restored.apply(event(2, "message/assistant", Map.of("message", answer)));
        var replayed = restored.drainChanges().getFirst();
        assertEquals("final", view(replayed).get("purpose"));
        assertEquals("incomplete", view(replayed).get("completion"));
        assertFalse(replayed.isCompletedAnswer());
    }

    @Test void oldProjectionIsRebuiltEvenWhenLogWatermarksHaveNotChanged() {
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, new ModelStub())) {
            appendTo(sessions, event(1, "turn/output", Map.of("message", message("answer", "完整回答"), "status", "completed")));
            sessions.projection().sync("thread");
            var before = sessions.projection().store().state("thread");
            var old = before.checkpoint().replace("\"format\":" + ChatItems.CHECKPOINT_FORMAT, "\"format\":1");
            db.jdbc.update("UPDATE rm_head SET checkpoint = ?", old);
            try (var projection = new ProjectionService(sessions::log, db.readModels)) {
                projection.sync("thread");
                var after = projection.store().state("thread");
                assertNotEquals(before.generation(), after.generation());
                assertEquals(before.execSeq(), after.execSeq());
                assertEquals("final", projection.store().page("thread", 1, null).items().getFirst().item().get("purpose"));
            }
        }
    }

    @Test void legacyStreamUsesTheSameFinalOutputClassification() {
        var message = message("answer", "完整回答");
        var events = new IncrementalEventProjection().apply(List.of(chunk(1, "完整回答"),
                event(2, "message/assistant", Map.of("message", message)),
                event(3, "turn/output", Map.of("message", message, "status", "completed"))));
        var delta = assertInstanceOf(com.beyondzy.demo.contract.ThreadView.MessageDelta.class, events.getLast());
        assertEquals("final", delta.purpose().code());
        assertEquals("completed", delta.completion().code());
        assertFalse(delta.partial());
    }

    @Test void commentaryAndIncompleteOutputAreRejectedByEveryAnswerOperation() {
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, new ModelStub());
             var service = new AnswerActionServiceImpl(sessions, db.answerVersions, db.answerFeedback)) {
            appendTo(sessions,
                    event(1, "message/assistant", Map.of("message", message("preamble", "我先查一下"))),
                    event(2, "message/assistant", Map.of("message", message("final", "查到了"))),
                    event(3, "turn/output", Map.of("message", message("final", "查到了"), "status", "completed")),
                    event(4, "turn/output", Map.of("message", message("incomplete", "未完成"), "status", "incomplete")),
                    event(5, "run/end", Map.of("status", "interrupted")));
            com.beyondzy.demo.contract.UserContext.run("1", () -> {
                assertEquals(Set.of("final"), service.describe("thread", List.of("preamble", "final", "incomplete")).keySet());
                for (String id : List.of("preamble", "incomplete")) {
                    assertThrows(IllegalArgumentException.class, () -> service.body("thread", id, "original"));
                    assertThrows(IllegalArgumentException.class, () -> service.feedback("thread", id, "original", "up", "", 0));
                    assertThrows(IllegalArgumentException.class, () -> service.regenerate("thread", id, "rewrite-" + id, "hash"));
                }
                assertEquals("查到了", service.body("thread", "final", "original").text());
            });
        }
    }

    private static void appendTo(com.beyondzy.demo.session.ChatSessions sessions, io.agentscope.core.session.SessionEvent... events) {
        var log = sessions.log("thread");
        var writer = log.acquire("writer", java.time.Duration.ofSeconds(10));
        try { log.commit(writer, UUID.randomUUID().toString(), log.head().seq(), List.of(events)); }
        finally { log.release(writer); }
    }
}
