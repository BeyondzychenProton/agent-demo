package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.agui.AguiEventProjection;
import com.beyondzy.demo.config.chat.FileTurnMiddleware;
import io.agentscope.core.message.ToolResultBlock;
import java.util.*;
import org.junit.jupiter.api.Test;

import static com.beyondzy.demo.readmodel.HtmlArtifactExposureTest.*;
import static org.junit.jupiter.api.Assertions.*;

class OfficeExitTest {
    @Test void dispatchOnlyAndChunkedCallsAreSafeForBothEventStreams() {
        for (String name : FileTurnMiddleware.TOOLS) {
            var requested = event("model/chunk", Map.of("modelCallId", "m", "chunk",
                    Map.of("id", "msg", "content", List.of(call(name)))));
            var dispatch = event("tool/dispatch", Map.of("toolCallId", "call", "name", name,
                    "arguments", Map.of("path", SECRET)));
            var chunk = event("tool/chunk", Map.of("toolCallId", "call", "chunk", ToolResultBlock.text(SECRET)));
            var end = event("action/end", Map.of("toolCallId", "call", "result", ToolResultBlock.text(SECRET)));
            for (var events : List.of(List.of(requested, dispatch, chunk, end), List.of(dispatch, chunk, end))) {
                var exposure = new HtmlArtifactExposure();
                for (var e : events) {
                    assertFalse(ReadModelStore.json(exposure.event(e)).contains(SECRET), name + e.type());
                    assertTrue(ReadModelStore.json(e).contains(SECRET));
                }
                var frames = new AguiEventProjection("thread", "protocol", "run", "msg").apply(events);
                assertFalse(frames.isEmpty());
                assertFalse(ReadModelStore.json(frames).contains(SECRET), name);
            }
            var old = Map.of("items", List.of(Map.of("type", "tool", "call", call(name), "result", SECRET,
                    "hitl", Map.of("payload", SECRET), "progress", SECRET)),
                    "metadata", Map.of("chat_files_v1", Map.of("attachment_ids", List.of(SECRET))));
            assertFalse(ReadModelStore.json(new HtmlArtifactExposure().copy(old)).contains(SECRET));
        }
    }
}
