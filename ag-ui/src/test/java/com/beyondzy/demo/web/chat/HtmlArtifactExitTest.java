package com.beyondzy.demo.web.chat;

import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.readmodel.*;
import io.agentscope.core.model.Model;
import io.agentscope.core.session.SessionEvent;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.reactive.server.WebTestClient;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 通过 HTTP 编解码验证快照及兼容 SSE，而非只检查组件 DOM。 */
class HtmlArtifactExitTest {
    @TempDir Path workspace;
    @Test void 快照和流从参数中途重连均不外发源码() {
        var model = mock(Model.class); when(model.getModelName()).thenReturn("html-exit-test");
        String marker = "HTTP_HTML_SOURCE_UNIQUE_61df";
        try (var db = new ChatTestDatabase(); var sessions = db.sessions(workspace, model)) {
            var log = sessions.log("thread");
            var writer = log.acquire("test-writer", Duration.ofSeconds(10));
            try {
                var call = Map.of("type", "tool_use", "id", "call", "name", HtmlArtifactExposure.TOOL_NAME,
                        "input", Map.of("html", marker), "content", marker);
                log.commit(writer, "batch", 0, List.of(
                    new SessionEvent(1, "e1", 1, 1, "tool/requested", "run", "turn", true, ReadModelStore.json(Map.of("call", call))),
                    new SessionEvent(1, "e2", 2, 2, "model/chunk", "run", "turn", true, ReadModelStore.json(Map.of("chunk", Map.of("content",
                        List.of(Map.of("type", "tool_use", "id", "call", "content", marker))))))));
            } finally { log.release(writer); }
            var client = WebTestClient.bindToController(new ChatController(sessions), new com.beyondzy.demo.web.readmodel.ReadModelController(sessions)).webFilter((exchange, chain) ->
                    chain.filter(exchange).contextWrite(ChatTestDatabase.security())).configureClient().responseTimeout(Duration.ofSeconds(5)).build();
            for (String path : List.of("/api/sessions/thread", "/api/threads/thread/view", "/api/v2/threads/thread/view", "/api/v2/threads/thread/interactions")) {
                var body = client.get().uri(path).exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
                assertFalse(body.contains(marker), path + ": " + body);
            }
            client.get().uri("/api/v2/threads/thread/items/tool:turn:call/content?version=1&field=arguments")
                    .exchange().expectStatus().isEqualTo(410);
            var state = sessions.projection().store().state("thread");
            String changes = ReadModelStore.eventCursor("thread", state.generation(), 0);
            for (String path : List.of("/api/v2/threads/thread/events?after=" + changes, "/api/sessions/thread/stream?after=thread:1", "/api/threads/thread/view/events?after=thread:1")) {
                var response = client.get().uri(path).exchange().expectStatus().isOk().returnResult(String.class);
                var body = response.getResponseBody().next().block(Duration.ofSeconds(5));
                assertNotNull(body); assertFalse(body.contains(marker), path + ": " + body);
            }
            assertTrue(ReadModelStore.json(sessions.snapshot("thread")).contains(marker));
        }
    }
}
