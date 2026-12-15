package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.config.chat.OpenUiPolicy;
import com.beyondzy.demo.config.chat.OpenUiTurnMiddleware;
import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import com.beyondzy.demo.readmodel.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.web.chat.ChatController;
import io.agentscope.core.message.*;
import io.agentscope.core.model.Model;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.mockito.Mockito.*;

class OpenUiPolicyTest {
    @TempDir Path workspace;
    @Test void independentSwitchesChannelsAndUsersDoNotGrantBusinessAuthorization() {
        assertEquals(false, OpenUiPolicy.disabled().capabilities("1", "web-pc").get("renderEnabled"));
        for (int flags = 0; flags < 8; flags++) {
            boolean generation = (flags & 1) != 0, render = (flags & 2) != 0, interaction = (flags & 4) != 0;
            var policy = new OpenUiPolicy(generation, OpenUiGenerationMode.INLINE, render, interaction, true, false, Set.of("1"), "test");
            var caps = policy.capabilities("1", "web-pc");
            assertEquals(render, caps.get("renderEnabled")); assertEquals(generation && render, caps.get("generationEnabled"));
            assertEquals(render && interaction, caps.get("interactionEnabled")); assertEquals(false, caps.get("openUrlEnabled"));
            assertEquals(false, policy.capabilities("2", "web-pc").get("renderEnabled"));
            assertEquals(false, policy.capabilities("1", "web-h5").get("renderEnabled"));
            assertEquals(false, policy.capabilities("1", "forged").get("renderEnabled"));
            assertFalse(caps.containsKey("users")); assertFalse(caps.containsKey("specification"));
        }
    }
    @Test void onDemandPinsFormatWhileDefaultsStayInlineAndUnknownVersionRejects() {
        var policy = new OpenUiPolicy(true, OpenUiGenerationMode.ON_DEMAND, true, true, true, true, Set.of("1"), "c0");
        assertEquals("on-demand", ((Map<?, ?>) policy.metadata("1", OpenUiTurnMiddleware.VERSION, "web-pc").get(OpenUiPolicy.POLICY_KEY)).get("mode"));
        assertFalse(policy.metadata("1", OpenUiTurnMiddleware.VERSION, "web-pc").containsKey(OpenUiTurnMiddleware.PROMPT_KEY));
        assertThrows(IllegalArgumentException.class, () -> policy.metadata("1", "unknown", "web-pc"));
        assertTrue(policy.metadata("1", null, "web-pc").isEmpty());
    }
    @Test void internalCatalogNeverLeavesWebCopiesAndCannotBeAResultSource() {
        var model = mock(Model.class); when(model.getModelName()).thenReturn("catalog-boundary");
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model)) {
            db.agentSessions.register(1, "session-chat", "catalog");
            String secret = "CATALOG_SPECIFICATION_DO_NOT_EXPOSE";
            var call = ToolUseBlock.builder().id("catalog-call").name(OpenUiPolicy.TOOL_NAME).input(Map.of()).build();
            var result = ToolResultBlock.text("{\"status\":\"loaded\",\"specification\":\"" + secret + "\"}")
                    .withIdAndName(call.getId(), call.getName()).withState(ToolResultState.SUCCESS);
            var events = List.of(
                    fact(1, "tool/requested", Map.of("call", call)),
                    fact(2, "action/end", Map.of("toolCallId", call.getId(), "result", result, "status", "success")),
                    fact(3, "tool/result", Map.of("message", Msg.builder().role(MsgRole.TOOL).content(result).build())),
                    fact(4, "turn/output", Map.of("message", Msg.builder().id("answer").role(MsgRole.ASSISTANT).textContent("完成").build(), "status", "completed")),
                    fact(5, "run/end", Map.of("status", "completed")));
            var log = sessions.log("catalog"); var writer = log.acquire("seed", Duration.ofSeconds(10));
            try { log.commit(writer, "seed", 0, events); } finally { log.release(writer); }
            assertTrue(ReadModelStore.json(sessions.snapshot("catalog")).contains(secret));
            var exposure = new OpenUiCatalogExposure().seed(sessions.snapshot("catalog"));
            assertFalse(ReadModelStore.json(exposure.copy(sessions.snapshot("catalog"))).contains(secret));
            var controller = new ChatController(sessions);
            assertFalse(controller.snapshot("catalog").contextWrite(ChatTestDatabase.security()).block().contains(secret));
            var rawFrames = controller.stream("catalog", null, null).filter(f -> "committed".equals(f.event())).take(events.size())
                    .collectList().contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10));
            assertEquals(events.size(), rawFrames.size()); assertFalse(ReadModelStore.json(rawFrames.stream().map(org.springframework.http.codec.ServerSentEvent::data).toList()).contains(secret));
            var viewFrames = controller.viewEvents("catalog", null, null).filter(f -> "view".equals(f.event()))
                    .takeUntil(f -> f.id().equals("catalog:5")).collectList().contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10));
            assertFalse(ReadModelStore.json(viewFrames.stream().map(org.springframework.http.codec.ServerSentEvent::data).toList()).contains(secret));
            assertFalse(ReadModelStore.json(sessions.view("catalog")).contains(secret));
            sessions.projection().sync("catalog");
            var page = sessions.projection().store().page("catalog", 50, null);
            assertFalse(ReadModelStore.json(page).contains(secret));
            assertTrue(page.items().stream().filter(i -> i.itemId().startsWith("tool:")).allMatch(i -> i.details().isEmpty()));
            assertThrows(ReadModelStore.Gone.class, () -> ToolResultResolver.resolve(sessions.projection().store(), "catalog", "message:answer", call.getId()));
            var safeEvents = events.stream().map(exposure::event).toList();
            assertEquals(events.stream().map(SessionEvent::seq).toList(), safeEvents.stream().map(SessionEvent::seq).toList());
            assertFalse(ReadModelStore.json(new IncrementalEventProjection().apply(safeEvents)).contains(secret));
            assertFalse(ReadModelStore.json(new com.beyondzy.demo.agui.AguiEventProjection("catalog", "run", "run", "answer").apply(events)).contains(secret));
            assertTrue(log.readAfter(0, 20).stream().anyMatch(e -> e.payloadJson().contains(secret)));
        }
    }
    @Test void oldUnsafeReadCacheIsRebuiltAfterInstanceRestart() {
        var model = mock(Model.class); when(model.getModelName()).thenReturn("cache-upgrade");
        try (var db = new ChatTestDatabase()) {
            try (var sessions = db.sessionsWithDirectory(workspace, model)) {
                db.agentSessions.register(1, "session-chat", "cache");
                var call = ToolUseBlock.builder().id("c").name(OpenUiPolicy.TOOL_NAME).input(Map.of()).build();
                var result = ToolResultBlock.text("PRIVATE_CATALOG").withIdAndName("c", call.getName()).withState(ToolResultState.SUCCESS);
                var log = sessions.log("cache"); var writer = log.acquire("seed", Duration.ofSeconds(10));
                try { log.commit(writer, "seed", 0, List.of(fact(1, "tool/requested", Map.of("call", call)),
                        fact(2, "action/end", Map.of("toolCallId", "c", "result", result, "status", "success")))); }
                finally { log.release(writer); }
                sessions.projection().sync("cache");
                var store = sessions.projection().store(); var state = store.state("cache");
                var checkpoint = new LinkedHashMap<>(ReadModelStore.decode(state.checkpoint(), Map.class)); checkpoint.put("format", 5);
                var row = store.page("cache", 1, null).items().getFirst();
                var bad = new LinkedHashMap<>(row.item()); bad.put("result", "PRIVATE_CATALOG");
                var card = JsonUtils.getJsonCodec().convertValue(bad, com.beyondzy.demo.contract.ThreadView.ToolCardViewModel.class);
                store.commit("cache", state, new ReadModelStore.Progress(state.execSeq(), state.inboxSeq(), state.leaseTag(), ReadModelStore.json(checkpoint), state.control(), false),
                        List.of(), Map.of(row.itemId(), card), Map.of(row.itemId(), row.orderKey()));
                assertTrue(ReadModelStore.json(store.page("cache", 1, null)).contains("PRIVATE_CATALOG"));
            }
            try (var restored = db.sessionsWithDirectory(workspace, model)) {
                restored.projection().sync("cache");
                assertFalse(ReadModelStore.json(restored.projection().store().page("cache", 1, null)).contains("PRIVATE_CATALOG"));
                assertTrue(ReadModelStore.json(restored.snapshot("cache")).contains("PRIVATE_CATALOG"));
            }
        }
    }
    private static SessionEvent fact(long seq, String type, Map<String, Object> data) {
        return new SessionEvent(1, "event-" + seq, seq, 1000, type, "run", "turn", true, JsonUtils.getJsonCodec().toJson(data));
    }
}
