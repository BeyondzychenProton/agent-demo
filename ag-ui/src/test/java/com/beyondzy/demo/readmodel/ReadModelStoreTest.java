package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.contract.ThreadView;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import com.beyondzy.demo.support.ChatTestDatabase;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** 历史翻页、实时覆盖与内容分块的契约测试，不依赖模型服务。 */
class ReadModelStoreTest {
    @TempDir Path workspace;
    final ChatTestDatabase database = new ChatTestDatabase();
    @AfterEach void closeDatabase() { database.close(); }
    private void put(ReadModelStore store, String id, long order, String text) {
        var state = store.state("thread");
        var message = new ThreadView.MessageItem("message", id, "turn", "run", "assistant", text, false);
        store.commit("thread", state, new ReadModelStore.Progress(state == null ? 1 : state.execSeq() + 1, 0, "idle", "{}", "{}", false),
                List.of(), Map.of(id, message), Map.of(id, order));
    }

    @Test void 翻页固定快照并与新消息隔离() {
        try (var store = new ReadModelStore(database.readModels)) {
            for (int i = 1; i <= 7; i++) put(store, "m" + i, i, "消息" + i);
            var first = store.page("thread", 3, null);
            assertEquals(List.of("m5", "m6", "m7"), first.items().stream().map(ReadModelStore.ViewItem::itemId).toList());
            put(store, "m4", 4, "修改后"); put(store, "m8", 8, "新增");
            var second = store.page("thread", 3, first.nextCursor());
            assertEquals(List.of("m2", "m3", "m4"), second.items().stream().map(ReadModelStore.ViewItem::itemId).toList());
            assertEquals("消息4", second.items().get(2).item().get("text"));
            var changes = store.changes("thread", first.eventCursor());
            assertEquals(List.of("m4", "m8"), changes.stream().map(change -> change.item().itemId()).toList());
            assertEquals("修改后", changes.get(0).item().item().get("text"));
            var last = store.page("thread", 3, second.nextCursor());
            assertFalse(last.hasMore()); assertEquals("m1", last.items().get(0).itemId());
            var down = store.page("thread", 3, null, null, 3L);
            assertEquals(List.of("m4", "m5", "m6"), down.items().stream().map(ReadModelStore.ViewItem::itemId).toList());
            assertEquals("修改后", down.items().getFirst().item().get("text"));
            assertTrue(down.hasMore());
            assertFalse(store.page("thread", 3, null, null, 6L).hasMore());
            assertEquals("m3", store.page("thread", 3, null, 4L, null).items().getLast().itemId());
            assertThrows(IllegalArgumentException.class, () -> store.page("thread", 3, null, 4L, 6L));
        }
    }

    @Test void 普通长消息的历史和增量返回同一版本完整正文() {
        try (var store = new ReadModelStore(database.readModels)) {
            put(store, "start", 1, "开始");
            var cursor = store.page("thread", 50, null).eventCursor();
            String prefix = "## 回答\n\n| 项 | 值 |\n|---|---|\n| A | **内容** |\n";
            String text = prefix + "x".repeat(4105 - prefix.getBytes(StandardCharsets.UTF_8).length);
            put(store, "m", 2, text);
            put(store, "m", 2, text + "中文🙂".repeat(5000));
            var changes = store.changes("thread", cursor);
            assertEquals(2, changes.size());
            assertEquals(text, changes.getFirst().item().item().get("text"));
            var latest = store.page("thread", 50, null).items().getLast();
            assertEquals(changes.getLast().item(), latest);
            assertEquals(text + "中文🙂".repeat(5000), latest.item().get("text"));
            assertFalse(latest.details().containsKey("text"));
        }
    }

    @Test void 整页预算不足时减少条数并可继续读取完整消息() {
        try (var store = new ReadModelStore(database.readModels)) {
            String text = "段落\n".repeat(14500);
            for (int i = 1; i <= 3; i++) put(store, "m" + i, i, text + i);
            String before = null;
            for (int i = 3; i > 0; i--) {
                var page = store.page("thread", 50, before);
                assertEquals(1, page.items().size());
                assertEquals(text + i, page.items().getFirst().item().get("text"));
                assertEquals(i > 1, page.hasMore());
                before = page.nextCursor();
            }
        }
    }

    @Test void 超长中文与表情按块读取完整且首屏有界() {
        String original = "中文🙂\n```java\n\"代码\"\\\n".repeat(400000);
        assertTrue(original.getBytes(StandardCharsets.UTF_8).length > 10 * 1024 * 1024);
        try (var store = new ReadModelStore(database.readModels)) {
            put(store, "long", 1, original);
            var page = store.page("thread", 50, null);
            assertTrue(ReadModelStore.json(page).getBytes(StandardCharsets.UTF_8).length < 256 * 1024);
            var item = page.items().get(0);
            assertEquals(original.getBytes(StandardCharsets.UTF_8).length, item.details().get("text").bytes());
            StringBuilder recovered = new StringBuilder(); int position = 0;
            do {
                var content = store.content("thread", "long", item.contentVersion(), "text", position);
                assertTrue(ReadModelStore.json(content).getBytes(StandardCharsets.UTF_8).length <= 128 * 1024);
                recovered.append(String.join("", content.blocks()));
                position = content.nextCursor() == null ? -1 : Integer.parseInt(content.nextCursor());
            } while (position >= 0);
            assertEquals(original, recovered.toString());
        }
    }

    @Test void 重开保持历史版本且跨会话游标被拒绝() {
        String cursor;
        try (var store = new ReadModelStore(database.readModels)) { put(store, "one", 1, "第一条"); cursor = store.page("thread", 1, null).eventCursor(); }
        try (var store = new ReadModelStore(database.readModels)) {
            assertEquals("one", store.page("thread", 1, null).items().get(0).itemId());
            assertTrue(store.changes("thread", cursor).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> store.page("thread", 1, cursor));
            assertThrows(IllegalArgumentException.class, () -> store.changes("thread", store.page("thread", 1, null).snapshotToken()));
            assertThrows(IllegalArgumentException.class, () -> store.changes("thread", "非法游标"));
            assertThrows(ReadModelStore.Gone.class, () -> store.content("thread", "missing", 1, "text", 0));
        }
    }
    @Test void openui真实投影边界与三类业务样例() throws Exception {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("meeting", "请填写会议条件。\n\n```openui-lang\n" + java.nio.file.Files.readString(Path.of("src/test/resources/openui/meeting.openui")) + "\n```");
        cases.put("procurement", "采购测算。\n\n```openui-lang\nroot = Stack([total, add])\n$qty = 5\ntotal = TextContent(\"合计：\" + ($qty * 10))\nadd = Button(\"增加数量\", Action([@Set($qty, $qty + 1)]))\n```");
        cases.put("tickets", "工单结果。\n\n```openui-lang\nroot = ToolResult(\"fixture-call\", \"/items\", [{label:\"工单\", path:\"/name\"}], \"table\")\n```");
        String compact = "```openui-lang\nroot = TextContent(\"完整小块\")\n```\n中文🙂";
        for (int bytes : new int[]{4095, 4096, 4097}) cases.put("boundary-" + bytes,
                compact + "x".repeat(bytes - compact.getBytes(StandardCharsets.UTF_8).length));
        List<Map<String, Object>> report = new ArrayList<>();
        try (var store = new ReadModelStore(database.readModels)) {
            for (var entry : cases.entrySet()) {
                var message = new ThreadView.MessageItem("message", "answer", "turn", "run", "assistant", entry.getValue(), false,
                        com.beyondzy.demo.enums.chat.MessagePurpose.FINAL, com.beyondzy.demo.enums.chat.MessageCompletion.COMPLETED);
                var state = store.state("thread");
                store.commit("thread", state, new ReadModelStore.Progress(state == null ? 1 : state.execSeq() + 1, 0, "idle", "{}", "{}", false),
                        List.of(), Map.of("answer", message), Map.of("answer", 20L));
                var projected = store.page("thread", 1, null).items().get(0);
                int bytes = entry.getValue().getBytes(StandardCharsets.UTF_8).length;
                assertEquals(bytes > 4096, projected.details().containsKey("text"));
                report.add(Map.of("scenario", entry.getKey(), "bytes", bytes, "entry", projected));
            }
        }
        java.nio.file.Files.writeString(Path.of("target/openui-projection.json"), ReadModelStore.json(report));
    }

}
