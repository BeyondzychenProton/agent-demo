package com.beyondzy.demo.readmodel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.enums.chat.MessageCompletion;
import com.beyondzy.demo.enums.chat.MessagePurpose;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.web.readmodel.ReadModelController;
import org.springframework.web.server.ResponseStatusException;
import io.agentscope.core.message.*;
import io.agentscope.core.model.Model;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 验证来源归属、窗口外/大结果、业务状态保真与拒绝伪造引用。 */
class ToolResultResolverTest {
    @TempDir Path workspace;

    private ChatItems.Item answer(boolean complete) {
        return new ChatItems.Item("message:answer", "message", "assistant", "turn", "run", 10, 1, 2, "completed",
                List.of(TextBlock.builder().text("原始回答").build()), List.of(), null, null, "",
                complete ? MessagePurpose.FINAL : MessagePurpose.COMMENTARY, MessageCompletion.COMPLETED);
    }
    private ChatItems.Item tool(String turn, String data) {
        return new ChatItems.Item("tool:" + turn + ":call", "tool", "tool", turn, "run", 5, 1, 2, "success",
                List.of(), List.of(), ToolUseBlock.builder().id("call").name("ticket_search").input(Map.of()).build(),
                ToolResultBlock.text(data).withState(ToolResultState.SUCCESS), "{}", null, null);
    }
    private void put(ReadModelStore store, ChatItems.Item answer, ChatItems.Item tool, long toolOrder) {
        store.commit("thread", store.state("thread"), new ReadModelStore.Progress(10, 0, "idle", "{}", "{}", false), List.of(tool, answer),
                Map.of(tool.id(), ThreadViewAssembler.item(tool), answer.id(), ThreadViewAssembler.item(answer)),
                Map.of(tool.id(), toolOrder, answer.id(), 10L));
    }
    @Test void readsFullRawResultOutsidePreviewAndDoesNotConvertBusinessFailureToSuccess() {
        try (var db = new ChatTestDatabase(); var store = new ReadModelStore(db.readModels)) {
            String raw = ReadModelStore.json(Map.of("tool", "ticket.search", "result", Map.of("status", "INVALID_ARGUMENT", "message", "大结果".repeat(3000))));
            put(store, answer(true), tool("turn", raw), 5);
            assertTrue(store.page("thread", 1, null).items().stream().noneMatch(row -> row.itemId().startsWith("tool:")));
            var source = ToolResultResolver.resolve(store, "thread", "message:answer", "call");
            assertEquals("ticket_search", source.name()); assertEquals("completed", source.status());
            assertEquals(ReadModelStore.decode(raw, Map.class), source.result());
            assertThrows(ReadModelStore.Gone.class, () -> ToolResultResolver.resolve(store, "other", "message:answer", "call"));
            assertThrows(ReadModelStore.Gone.class, () -> ToolResultResolver.resolve(store, "thread", "message:answer", "invented"));
        }
    }
    @Test void rejectsOtherTurnsLaterToolsAndNonFinalAnswers() {
        try (var db = new ChatTestDatabase(); var store = new ReadModelStore(db.readModels)) {
            put(store, answer(true), tool("other", "{}"), 5);
            assertThrows(ReadModelStore.Gone.class, () -> ToolResultResolver.resolve(store, "thread", "message:answer", "call"));
            put(store, answer(true), tool("turn", "{}"), 11);
            assertThrows(ReadModelStore.Gone.class, () -> ToolResultResolver.resolve(store, "thread", "message:answer", "call"));
            put(store, answer(false), tool("turn", "{}"), 5);
            assertThrows(ReadModelStore.Gone.class, () -> ToolResultResolver.resolve(store, "thread", "message:answer", "call"));
        }
    }
    @Test void controllerChecksLoggedInOwnershipBeforeReadingProjection() {
        var model = mock(Model.class); when(model.getModelName()).thenReturn("result-auth");
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model)) {
            db.agentSessions.register(2, "session-chat", "private-other");
            var response = new ReadModelController(sessions).toolResult("private-other", "call", "message:answer")
                    .contextWrite(ChatTestDatabase.security());
            assertEquals(404, assertThrows(ResponseStatusException.class, response::block).getStatusCode().value());
        }
    }
}
