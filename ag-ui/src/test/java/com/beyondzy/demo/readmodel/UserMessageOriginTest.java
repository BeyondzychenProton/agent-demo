package com.beyondzy.demo.readmodel;

import static com.beyondzy.demo.readmodel.ProjectionServiceTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.contract.ThreadView;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.web.chat.ChatController;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionLog;
import io.agentscope.core.state.AgentState;
import io.agentscope.harness.agent.memory.compaction.ConversationCompactor;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UserMessageOriginTest {
    @TempDir Path workspace;
    private static final String TEXT = "<summary>## SESSION INTENT</summary>";

    private static Msg user(String id) {
        return Msg.builder().id(id).role(MsgRole.USER).textContent(TEXT).build();
    }

    private static SessionEvent userEvent(long seq, Msg msg) {
        return event(seq, "message/user", Map.of("message", msg));
    }

    private static SessionEvent start(long seq, String kind) {
        return event(seq, "inbox/started", Map.of("commandId", "cmd-" + seq, "kind", kind));
    }

    private static SessionEvent received(long seq, Msg msg) {
        return event(seq, "input/received", Map.of("messages", List.of(msg)));
    }

    private static SessionEvent applied(long seq, Msg msg) {
        return event(seq, "input/applied", Map.of("inputId", msg.getId()));
    }

    @Test void legacyAndMigratedHistoryKeepTypedTextButNotInternalMessages() {
        var summary = Msg.builder().id("old").role(MsgRole.USER)
                .name(ConversationCompactor.SUMMARY_MSG_NAME).textContent(TEXT).build();
        var synthetic = Msg.builder().id("auto").role(MsgRole.USER)
                .metadata(Map.of(Msg.METADATA_SYNTHETIC, true)).textContent(TEXT).build();
        var confirmation = Msg.builder().id("approval").role(MsgRole.USER)
                .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, List.of())).textContent(TEXT).build();
        var baseline = AgentState.builder().context(List.of(user("old-user"), summary, synthetic)).build();
        var facts = List.of(event(1, "migration/baseline", Map.of("stateJson", baseline.toJson())),
                userEvent(2, user("direct")), userEvent(3, summary), userEvent(4, confirmation),
                userEvent(5, user("__compaction_summary__:legacy-id")));
        assertEquals(List.of("message:old-user", "message:direct"), ChatItems.read(facts).stream().map(ChatItems.Item::id).toList());
        var head = new io.agentscope.core.session.SessionLog.Head(5, 0, null, 0, null);
        assertEquals(List.of("old-user", "direct"), ChatHistory.messagesFrom(head, facts).stream().map(Msg::getId).toList());
    }

    @Test void onlyAppliedSubmitCanProduceANewBubbleEvenWhenTextAndTurnMatch() {
        var real = user("real");
        var extra = user("extra");
        var facts = List.of(start(1, "submit"), received(2, real), applied(3, extra), userEvent(4, extra),
                applied(5, real), userEvent(6, real), userEvent(7, real),
                start(8, "respond"), received(9, extra), applied(10, extra), userEvent(11, extra),
                start(12, "resume"), received(13, real), applied(14, real), userEvent(15, real),
                start(16, "inject"), received(17, extra), applied(18, extra), userEvent(19, extra));
        assertEquals(List.of("message:real"), ChatItems.read(facts).stream().map(ChatItems.Item::id).toList());
        var changes = new IncrementalEventProjection().apply(facts);
        assertEquals(1, changes.size());
        assertEquals(TEXT, assertInstanceOf(ThreadView.MessageDelta.class, changes.getFirst()).chunk());
    }

    @Test void resumeMayFinishAnUnappliedSubmitButCannotIntroduceANewInput() {
        var original = user("original");
        var extra = user("additional");
        var facts = List.of(start(1, "submit"), received(2, original),
                event(3, "run/end", Map.of("status", "interrupted")),
                start(4, "resume"), received(5, original), received(6, extra),
                applied(7, original), userEvent(8, original), applied(9, extra), userEvent(10, extra));
        assertEquals(List.of("message:original"), ChatItems.read(facts).stream().map(ChatItems.Item::id).toList());
    }

    @Test void multipleInputsKeepIndependentStagesAcrossCheckpointAndRunBoundary() {
        var first = user("first");
        var second = user("second");
        var items = new ChatItems();
        items.apply(start(1, "submit"));
        items.apply(event(2, "input/received", Map.of("messages", List.of(first, second))));
        items.apply(applied(3, first));
        var restored = new ChatItems();
        restored.restore(ReadModelStore.decode(ReadModelStore.json(items.checkpoint()), ChatItems.Checkpoint.class));
        restored.apply(userEvent(4, second));
        restored.apply(userEvent(5, first));
        restored.apply(applied(6, second));
        restored.apply(event(7, "run/end", Map.of("status", "interrupted")));
        restored.apply(start(8, "resume"));
        restored.apply(userEvent(9, second));
        assertEquals(List.of("message:first"), restored.drainChanges().stream().map(ChatItems.Item::id).toList());
        restored.apply(applied(10, second));
        restored.apply(userEvent(11, second));
        assertEquals(List.of("message:second"), restored.drainChanges().stream().map(ChatItems.Item::id).toList());
    }

    @Test void subscriptionsAtSnapshotCursorReuseStateWithoutReplayingOrSharingMutableInputs() {
        var real = user("visible-once");
        var log = mock(SessionLog.class);
        when(log.head()).thenReturn(new SessionLog.Head(3, 0, null, 0, null));
        when(log.scan(0, 3)).thenReturn(List.of(start(1, "submit"), received(2, real), applied(3, real)));
        var history = ChatHistory.replay("thread", log);
        for (int i = 0; i < 2; i++) {
            var origin = history.originAt(log, 3);
            assertTrue(origin.accept(userEvent(4, real)));
            assertFalse(origin.accept(userEvent(5, real)));
        }
        verify(log, times(1)).scan(0, 3);
        assertThrows(IllegalArgumentException.class, () -> history.originAt(log, 4));
        assertFalse(ReadModelStore.json(history.snapshot()).contains(real.getId()));
    }

    @Test void checkpointAndStreamCursorResumeBetweenInputAndMessage() {
        var real = user("input-cmd-1-0");
        var prefix = List.of(start(1, "submit"), received(2, real), applied(3, real));
        var suffix = List.of(userEvent(4, user("unknown")), userEvent(5, real));
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, new ModelStub())) {
            var log = sessions.log("thread");
            var writer = log.acquire("seed", java.time.Duration.ofSeconds(10));
            try {
                log.commit(writer, "first", 0, prefix);
                sessions.projection().sync("thread");
                var cursor = sessions.projection().store().page("thread", 10, null).eventCursor();
                log.commit(writer, "second", 3, suffix);
                try (var reopened = new ProjectionService(sessions::log, db.readModels)) {
                    reopened.sync("thread");
                    var page = reopened.store().page("thread", 10, null);
                    assertEquals(List.of("message:" + real.getId()), page.items().stream().map(ReadModelStore.ViewItem::itemId).toList());
                    assertEquals(1, reopened.store().changes("thread", cursor).size());
                    assertNull(reopened.store().raw("thread", "message:unknown"));
                }
                for (int position = 1; position <= 4; position++) {
                    var origin = UserMessageOrigin.at(log, position);
                    var remaining = log.readAfter(position, 10);
                    var stream = new IncrementalEventProjection(origin.checkpoint()).apply(remaining);
                    assertEquals(1, stream.size());
                    assertEquals(real.getId(), assertInstanceOf(ThreadView.MessageDelta.class, stream.getFirst()).messageId());
                    assertEquals(1, remaining.stream().filter(origin::accept).filter(e -> "message/user".equals(e.type())).count());
                }
            } finally {
                log.release(writer);
            }
            var controller = new ChatController(sessions);
            // 从应用输入之后恢复，两种旧版 SSE 均需跳过第 4 条未登记消息并保留第 5 条真实输入。
            var raw = controller.stream("thread", "thread:3", null)
                    .filter(f -> "committed".equals(f.event())).next()
                    .contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10));
            var view = controller.viewEvents("thread", null, "thread:3")
                    .filter(f -> "view".equals(f.event())).next()
                    .contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10));
            assertEquals("thread:5", raw.id());
            assertEquals("thread:5", view.id());
            assertTrue(raw.data().contains(real.getId()));
            assertTrue(view.data().contains(real.getId()));
        }
    }
}
