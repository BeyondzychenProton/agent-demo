package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.ToolUseBlock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 验收文件工具的展示副本，确保原始调用仍能用于恢复。 */
class OfficeToolExposureTest {
    @Test void 文件工具的参数和长结果不进入展示分块() {
        String marker = "OFFICE_PRIVATE_SAMPLE_42";
        try (var db = new ChatTestDatabase(); var store = new ReadModelStore(db.readModels)) {
            for (String name : List.of("execute", "deliver_artifact", "read_file", "write_file",
                    "edit_file", "list_files", "glob_files", "grep_files")) {
                var call = ToolUseBlock.builder().id("call").name(name).input(Map.of("command", marker)).build();
                var raw = new ChatItems.Item("tool:turn:call", "tool", "tool", "turn", "run", 1, 1, 0,
                        "completed", List.of(), List.of(), call, null, marker, null, null);
                var display = Map.of("kind", "tool-card", "name", name, "toolCallId", "call", "turnId", "turn",
                        "arguments", Map.of("command", marker), "result", marker.repeat(1000), "progress", marker);
                store.commit(name, null, new ReadModelStore.Progress(1, 0, "idle", marker, marker, false),
                        List.of(raw), Map.of(raw.id(), display), Map.of(raw.id(), 1L));
                assertTrue(ReadModelStore.json(store.raw(name, raw.id())).contains(marker), name);
                assertFalse(ReadModelStore.json(store.page(name, 50, null)).contains(marker), name);
                assertEquals(0, db.jdbc.queryForObject("SELECT COUNT(*) FROM rm_content", Integer.class), name);
            }
        }
    }
}
