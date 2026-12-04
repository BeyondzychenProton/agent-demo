package com.beyondzy.demo.display;

import com.beyondzy.demo.contract.ThreadView;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import com.beyondzy.demo.support.ChatTestDatabase;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** 验证展示索引跨进程复用、类型恢复和水位隔离，不调用真实模型。 */
class DisplayViewStoreTest {
    @TempDir Path workspace;
    final ChatTestDatabase database = new ChatTestDatabase();
    @AfterEach void closeDatabase() { database.close(); }

    private ThreadView.SnapshotResponse view(long seq) {
        var message = new ThreadView.MessageItem("message", "m1", "t1", "r1", "user", "中文历史", false);
        var card = new ThreadView.ToolCardViewModel("tool-card", "c1", "t1", "r1", "lookup_order",
                "查询订单", "completed", Map.of("order_id", "A1001"), Map.of("价格", 100), null,
                null, new ThreadView.DiffStats(1, 0), null, null, null, null, 20L);
        return new ThreadView.SnapshotResponse("test", List.of(message, card), List.of(), seq,
                "test:" + seq, null);
    }

    @Test void 重开后消息与嵌套工具类型保持一致() {
        var store = new DisplayViewStore(database.display);
        store.save("test", 12, true, view(12));
        var saved = new DisplayViewStore(database.display).read("test", 12);
        assertNotNull(saved);
        assertEquals(view(12), saved.view());
        assertTrue(saved.hasInteractions());
        assertNull(store.read("test", 13));
        assertNull(store.read("other", 12));
    }

    @Test void 较旧写入不能覆盖新水位且拒绝错配视图() {
        var store = new DisplayViewStore(database.display);
        store.save("test", 13, false, view(13));
        store.save("test", 12, false, view(12));
        assertNotNull(store.read("test", 13));
        assertNull(store.read("test", 12));
        assertThrows(IllegalArgumentException.class, () -> store.save("test", 14, false, view(13)));
    }

    @Test void 损坏载荷与未知格式只作为未命中() throws Exception {
        var store = new DisplayViewStore(database.display);
        store.save("test", 12, false, view(12));
        database.jdbc.update("UPDATE display_view SET payload='无效内容'");
        assertNull(store.read("test", 12));
        store.save("test", 12, false, view(12));
        database.jdbc.update("UPDATE display_view SET format=999");
        assertNull(store.read("test", 12));
    }

    @Test void 升级前缺少消息分类的缓存即使水位相同也须重建() {
        var store = new DisplayViewStore(database.display);
        store.save("test", 12, false, view(12));
        database.jdbc.update("UPDATE display_view SET format=1");
        assertNull(new DisplayViewStore(database.display).read("test", 12));
        store.save("test", 12, false, view(12));
        assertNotNull(new DisplayViewStore(database.display).read("test", 12));
    }
}
