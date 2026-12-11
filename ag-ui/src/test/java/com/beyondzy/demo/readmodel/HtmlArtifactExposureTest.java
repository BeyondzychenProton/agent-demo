package com.beyondzy.demo.readmodel;

import io.agentscope.core.session.SessionEvent;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 唯一模拟标记覆盖参数、失败、进度及未知调用；普通业务正文不受影响。 */
class HtmlArtifactExposureTest {
    static final String SECRET = "HTML_SOURCE_UNIQUE_97ab";
    static SessionEvent event(String type, Object data) {
        return new SessionEvent(1, "e", 1, 1, type, "run", "turn", true, ReadModelStore.json(data));
    }
    static Map<String,Object> call(String name) {
        return Map.of("type", "tool_use", "id", "call", "name", name, "input", Map.of("html", SECRET), "content", SECRET);
    }
    @Test void 所有副本出口摘要且不修改事实() {
        var exposure = new HtmlArtifactExposure();
        var requested = event("tool/requested", Map.of("call", call(HtmlArtifactExposure.TOOL_NAME)));
        assertFalse(ReadModelStore.json(exposure.event(requested)).contains(SECRET));
        assertTrue(ReadModelStore.json(requested).contains(SECRET));
        for (String type : List.of("tool/chunk", "action/end")) {
            var value = event(type, Map.of("toolCallId", "call", "error", SECRET, "progress", SECRET,
                    "chunk", Map.of("type", "tool_result", "output", List.of(Map.of("type", "text", "text", SECRET))),
                    "result", Map.of("type", "tool_result", "id", "call", "output", List.of(Map.of("type", "text", "text", SECRET)))));
            assertFalse(ReadModelStore.json(exposure.event(value)).contains(SECRET), type);
        }
    }
    @Test void 未知参数失败关闭业务结果同名字段不被删除() {
        var exposure = new HtmlArtifactExposure();
        assertFalse(ReadModelStore.json(exposure.event(event("model/chunk", Map.of("chunk", Map.of("content",
                List.of(Map.of("type", "tool_use", "id", "unknown", "content", SECRET))))))).contains(SECRET));
        var normal = event("tool/requested", Map.of("call", call("business_query")));
        assertTrue(ReadModelStore.json(exposure.event(normal)).contains(SECRET));
        var result = event("tool/result", Map.of("message", Map.of("content", List.of(Map.of("type", "tool_result", "id", "call",
                "output", List.of(Map.of("type", "text", "text", "save_html_artifact " + SECRET)))))));
        assertTrue(ReadModelStore.json(exposure.event(result)).contains(SECRET));
    }
    @Test void 新模型调用不能继承前一调用的未知身份() {
        var exposure = new HtmlArtifactExposure();
        exposure.event(event("model/chunk", Map.of("modelCallId", "old", "chunk", Map.of("content", List.of(call("business_query"))))));
        var next = event("model/chunk", Map.of("modelCallId", "new", "chunk", Map.of("content", List.of(Map.of("type", "tool_use", "content", SECRET)))));
        assertFalse(ReadModelStore.json(exposure.event(next)).contains(SECRET));
    }
    @Test void 从中途游标恢复使用可信历史配对() {
        var seed = Map.of("items", List.of(Map.of("turnId", "turn", "call", call(HtmlArtifactExposure.TOOL_NAME))));
        var exposure = new HtmlArtifactExposure().seed(seed);
        var delta = event("model/chunk", Map.of("chunk", Map.of("content", List.of(Map.of("type", "tool_use", "id", "call", "content", SECRET)))));
        assertFalse(ReadModelStore.json(exposure.event(delta)).contains(SECRET));
    }
}
