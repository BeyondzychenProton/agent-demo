package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 展示摘要和旧详情拒绝不破坏恢复数据。 */
class HtmlArtifactRecoveryTest {
    @Test void 工具结果引用只返回验证过的小收据() {
        String marker = HtmlArtifactExposureTest.SECRET;
        var call = ToolUseBlock.builder().id("call").name(HtmlArtifactExposure.TOOL_NAME).input(Map.of("html", marker)).build();
        var receipt = Map.of("status", "saved", "artifactId", "a".repeat(32), "sha256", "b".repeat(64), "bytes", 100,
                "html", marker, "title", marker, "summary", marker);
        var result = ToolResultBlock.builder().id("call").name(HtmlArtifactExposure.TOOL_NAME)
                .output(List.of(TextBlock.builder().text(ReadModelStore.json(receipt)).build())).state(ToolResultState.SUCCESS).build();
        var raw = new ChatItems.Item("tool:turn:call", "tool", "tool", "turn", "run", 1, 1, 2, "success",
                List.of(), List.of(), call, result, marker, null, null);
        var answer = new ChatItems.Item("message:answer", "message", "assistant", "turn", "run", 3, 1, 3, "completed",
                List.of(TextBlock.builder().text("完成").build()), List.of(), null, null, "",
                com.beyondzy.demo.enums.chat.MessagePurpose.FINAL, com.beyondzy.demo.enums.chat.MessageCompletion.COMPLETED);
        try (var db = new ChatTestDatabase(); var store = new ReadModelStore(db.readModels)) {
            store.commit("thread", null, new ReadModelStore.Progress(3, 0, "idle", "{}", "{}", false), List.of(raw, answer),
                    Map.of(raw.id(), ThreadViewAssembler.item(raw), answer.id(), ThreadViewAssembler.item(answer)),
                    Map.of(raw.id(), 1L, answer.id(), 2L));
            var source = ToolResultResolver.resolve(store, "thread", answer.id(), "call");
            assertFalse(ReadModelStore.json(source).contains(marker));
            assertTrue(ReadModelStore.json(source).contains("a".repeat(32)));
            assertTrue(ReadModelStore.json(store.raw("thread", raw.id())).contains(marker));
        }
    }
    @Test void 原参数和检查点保持原样但展示与详情不可外发() {
        String marker = HtmlArtifactExposureTest.SECRET;
        var call = ToolUseBlock.builder().id("call").name(HtmlArtifactExposure.TOOL_NAME).input(Map.of("html", marker)).build();
        var raw = new ChatItems.Item("tool:turn:call", "tool", "tool", "turn", "run", 1, 1, 0, "running",
                List.of(), List.of(), call, null, marker, null, null);
        try (var db = new ChatTestDatabase(); var store = new ReadModelStore(db.readModels)) {
            // 模拟HITL decorate重新加入原参数后的最终展示形状，保护应在分块之前生效。
            var decorated = Map.of("kind", "tool-card", "name", HtmlArtifactExposure.TOOL_NAME,
                    "toolCallId", "call", "turnId", "turn", "arguments", marker.repeat(1000),
                    "hitl", Map.of("requestId", "call", "payload", marker.repeat(1000)));
            store.commit("thread", null, new ReadModelStore.Progress(1, 0, "idle", marker, marker, false), List.of(raw),
                    Map.of(raw.id(), decorated), Map.of(raw.id(), 1L));
            assertFalse(db.jdbc.queryForObject("SELECT payload FROM rm_item", String.class).contains(marker));
            assertEquals(0, db.jdbc.queryForObject("SELECT COUNT(*) FROM rm_content", Integer.class));
            assertTrue(ReadModelStore.json(store.raw("thread", raw.id())).contains(marker));
            assertEquals(marker, store.state("thread").checkpoint());
            assertEquals(marker, store.state("thread").control());
            assertFalse(ReadModelStore.json(store.page("thread", 50, null)).contains(marker));
            // 模拟旧展示版本仍含长正文，不迁移/删除内部事实，读出口即时摘要并封闭旧详情。
            var unsafe = new ReadModelStore.ViewItem(raw.id(), 1, 1, Map.of("kind", "tool-card", "name", HtmlArtifactExposure.TOOL_NAME,
                    "toolCallId", "call", "turnId", "turn", "arguments", marker, "result", marker, "progress", marker,
                    "hitl", Map.of("payload", marker)), Map.of("arguments", new ReadModelStore.Detail(9999, "json")));
            db.jdbc.update("UPDATE rm_item SET payload = ?", ReadModelStore.json(unsafe));
            assertFalse(ReadModelStore.json(store.page("thread", 50, null)).contains(marker));
            var cursor = ReadModelStore.eventCursor("thread", store.state("thread").generation(), 0);
            assertFalse(ReadModelStore.json(store.changes("thread", cursor)).contains(marker));
            assertTrue(store.page("thread", 50, null).items().getFirst().details().isEmpty());
            assertThrows(ReadModelStore.Gone.class, () -> store.content("thread", raw.id(), 1, "arguments", 0));
        }
    }
}
