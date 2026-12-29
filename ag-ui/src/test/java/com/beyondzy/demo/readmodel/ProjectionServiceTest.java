package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.session.ChatSessions;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionEvent;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import com.beyondzy.demo.support.ChatTestDatabase;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;
import static org.junit.jupiter.api.Assertions.*;

/** 使用真实日志验证增量累加器在批次及进程边界上的行为。 */
class ProjectionServiceTest {
    @TempDir Path workspace;
    final ChatTestDatabase database = new ChatTestDatabase();
    @AfterEach void closeDatabase() { database.close(); }
    static class ModelStub implements Model {
        public String getModelName() { return "展示投影测试"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            return Flux.error(new AssertionError("读取历史不得调用模型"));
        }
    }
    static SessionEvent event(long seq, String type, Object data) {
        return new SessionEvent(1, "event-" + seq, seq, System.currentTimeMillis(), type, "run", "turn", true, ReadModelStore.json(data));
    }
    static SessionEvent chunk(long seq, String text) {
        return event(seq, "model/chunk", Map.of("modelCallId", "model", "chunk", Map.of("id", "answer",
                "content", List.of(Map.of("type", "text", "text", text)))));
    }
    void append(ChatSessions sessions, SessionEvent... events) {
        var log = sessions.log("thread"); var writer = log.acquire("writer", Duration.ofSeconds(10));
        try { log.commit(writer, UUID.randomUUID().toString(), log.head().seq(), List.of(events)); }
        finally { log.release(writer); }
    }

    static SessionEvent thinking(long seq, String text) {
        return event(seq, "model/chunk", Map.of("modelCallId", "model", "chunk", Map.of("id", "answer",
                "content", List.of(Map.of("type", "thinking", "thinking", text, "metadata", Map.of("signature", "private-marker"))))));
    }

    @Test void 跨检查点累加整轮耗时并排除审批等待() {
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, new SessionEvent(1, "start", 1, 1000, "run/start", "first", "turn", true, "{}"),
                    new SessionEvent(1, "pause", 2, 3500, "run/end", "first", "turn", true, "{\"status\":\"suspended\"}"),
                    new SessionEvent(1, "resume", 3, 90000, "run/start", "run", "turn", true, "{}"),
                    event(4, "turn/output", Map.of("message", Msg.builder().id("answer").role(MsgRole.ASSISTANT)
                            .textContent("已处理").build(), "status", "completed")));
            sessions.projection().sync("thread");
            assertNull(sessions.projection().store().page("thread", 50, null).items().getLast().item().get("turnDurationMs"));
        }
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, new SessionEvent(1, "end", 5, 95000, "run/end", "run", "turn", true, "{\"status\":\"completed\"}"));
            sessions.projection().sync("thread");
            var answer = sessions.projection().store().page("thread", 50, null).items().getLast().item();
            assertEquals(7500, answer.get("turnDurationMs"));
        }
    }

    @Test void 思考独立增量展示并在首段正文到达时收口() {
        String cursor;
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, thinking(1, "<signature>private-marker</signature>先确认时间。"));
            sessions.projection().sync("thread");
            var page = sessions.projection().store().page("thread", 50, null);
            assertEquals(1, page.items().size());
            var thought = page.items().getFirst().item();
            assertEquals("reasoning", thought.get("role"));
            assertEquals("先确认时间。", thought.get("text"));
            assertEquals(true, thought.get("partial"));
            assertFalse(ReadModelStore.json(page).contains("private-marker"));
            cursor = page.eventCursor();
        }
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, thinking(2, "再核对地点。"), chunk(3, "明天上午"));
            sessions.projection().sync("thread");
            var store = sessions.projection().store();
            assertEquals(2, store.changes("thread", cursor).size());
            var items = store.page("thread", 50, null).items();
            assertEquals("先确认时间。再核对地点。", items.getFirst().item().get("text"));
            assertEquals(false, items.getFirst().item().get("partial"));
            assertEquals("明天上午", items.getLast().item().get("text"));
            var message = Msg.builder().id("answer").role(MsgRole.ASSISTANT).textContent("明天上午开会。").build();
            append(sessions, event(4, "message/assistant", Map.of("message", message)),
                    event(5, "turn/output", Map.of("message", message, "status", "completed")),
                    event(6, "run/end", Map.of("status", "completed")));
            sessions.projection().sync("thread");
            var done = store.page("thread", 50, null).items();
            assertEquals(2, done.size());
            assertEquals(items.getFirst().item(), done.getFirst().item());
            assertEquals("明天上午开会。", done.getLast().item().get("text"));
            assertEquals("final", done.getLast().item().get("purpose"));
        }
    }

    @Test void 部分消息重开后只追加新增内容且旧页保持原样() {
        String old;
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, chunk(1, "第一段")); sessions.projection().sync("thread");
            var page = sessions.projection().store().page("thread", 50, null);
            old = page.eventCursor();
            assertEquals("第一段", page.items().get(0).item().get("text"));
        }
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, chunk(2, "第二段")); sessions.projection().sync("thread");
            var page = sessions.projection().store().page("thread", 50, null);
            assertEquals(1, page.items().size());
            assertEquals("第一段第二段", page.items().get(0).item().get("text"));
            assertEquals(1, sessions.projection().store().changes("thread", old).size());
            long revision = sessions.projection().store().state("thread").revision();
            sessions.projection().sync("thread");
            assertEquals(revision, sessions.projection().store().state("thread").revision());
        }
    }

    @Test void 草稿与落定消息归为同一项且与旧快照一致() {
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, chunk(1, "草稿")); sessions.projection().sync("thread");
            var finalMessage = Msg.builder().id("answer").role(MsgRole.ASSISTANT).content(TextBlock.builder().text("完整答案").build()).build();
            append(sessions, event(2, "message/assistant", Map.of("message", finalMessage)), event(3, "run/end", Map.of("status", "completed")));
            sessions.projection().sync("thread");
            var actual = sessions.projection().store().page("thread", 50, null);
            var expected = sessions.view("thread").view();
            assertEquals(1, actual.items().size());
            assertEquals(ReadModelStore.json(expected.get(0)), ReadModelStore.json(actual.items().get(0).item()));
        }
    }

    @Test void 工具参数分片跨检查点保持完整() {
        var first = event(1, "model/chunk", Map.of("modelCallId", "model", "chunk", Map.of("id", "answer", "content", List.of(
                Map.of("type", "tool_use", "id", "call", "name", "lookup_order", "content", "{\"order_id\":")))));
        var second = event(2, "model/chunk", Map.of("modelCallId", "model", "chunk", Map.of("id", "answer", "content", List.of(
                Map.of("type", "tool_use", "id", "call", "content", "\"A1001\"}")))));
        var source = new ChatItems(); source.apply(first);
        var restored = new ChatItems(); restored.restore(ReadModelStore.decode(ReadModelStore.json(source.checkpoint()), ChatItems.Checkpoint.class));
        source.apply(second); restored.apply(second);
        var expected = source.drainChanges(); var actual = restored.drainChanges();
        assertEquals(ReadModelStore.json(expected), ReadModelStore.json(actual));
    }

    @Test void 旧版本升级失败保留历史且成功后旧游标过期() {
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            var user = Msg.builder().id("legacy").role(MsgRole.USER).textContent("保留旧问题").build();
            append(sessions, event(1, "message/user", Map.of("message", user)));
            sessions.projection().sync("thread");
            var store = sessions.projection().store();
            var old = store.state("thread");
            var cursor = store.page("thread", 50, null).eventCursor();
            database.jdbc.update("UPDATE rm_head SET checkpoint = ?",
                    "{\"format\":6,\"openItems\":[],\"drafts\":[],\"aliases\":{},\"auxiliaryCalls\":[]}");
            database.jdbc.update("UPDATE rm_item SET payload=REPLACE(payload, '保留旧问题', '旧投影')");
            database.jdbc.execute("ALTER TABLE rm_head ADD CONSTRAINT only_old CHECK (generation = '" + old.generation() + "')");
            try (var projection = new ProjectionService(sessions::log, database.readModels)) {
                assertThrows(IllegalStateException.class, () -> projection.sync("thread"));
                assertEquals(old.generation(), store.state("thread").generation());
                assertEquals("旧投影", store.page("thread", 50, null).items().getFirst().item().get("text"));
                database.jdbc.execute("ALTER TABLE rm_head DROP CONSTRAINT only_old");
                database.jdbc.update("UPDATE rm_head SET exec_seq = 100");
                assertThrows(IllegalStateException.class, () -> projection.sync("thread"));
                assertEquals(old.generation(), store.state("thread").generation());
                database.jdbc.update("UPDATE rm_head SET exec_seq = 1");
                projection.sync("thread");
                assertThrows(ReadModelStore.Gone.class, () -> store.changes("thread", cursor));
                assertEquals("保留旧问题", store.page("thread", 50, null).items().getFirst().item().get("text"));
            }
        }
    }

    @Test void 同水位下更换旧代次时不能复用已缓存的格式判定() {
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, chunk(1, "原始正文"));
            var projection = sessions.projection();
            projection.sync("thread");
            database.jdbc.update("UPDATE rm_head SET generation = 'legacy', checkpoint = ?",
                    """
                    {"format":7,"openItems":[],"drafts":[],"aliases":{},"auxiliaryCalls":[],
                     "origin":{"turn":"turn","run":"run","kind":"submit","pending":["input"],"applied":[]}}
                    """);
            database.jdbc.update("UPDATE rm_item SET payload=REPLACE(payload, '原始正文', '旧投影')");
            projection.sync("thread");
            assertNotEquals("legacy", projection.store().state("thread").generation());
            assertEquals("原始正文", projection.store().page("thread", 10, null).items().getFirst().item().get("text"));
        }
    }

    @Test void 投影提交失败回滚全部条目且重试不跳过日志() {
        try (var sessions = database.sessions(workspace, new ModelStub())) {
            append(sessions, chunk(1, "事务回滚后的完整内容"));
            database.jdbc.execute("ALTER TABLE rm_head ADD CONSTRAINT reject_head CHECK (exec_seq < 1)");
            assertThrows(IllegalStateException.class, () -> sessions.projection().sync("thread"));
            assertEquals(0, database.jdbc.queryForObject("SELECT COUNT(*) FROM rm_item", Integer.class));
            assertEquals(0, database.jdbc.queryForObject("SELECT COUNT(*) FROM rm_raw", Integer.class));
            assertEquals(0, database.jdbc.queryForObject("SELECT COUNT(*) FROM rm_change", Integer.class));
            database.jdbc.execute("ALTER TABLE rm_head DROP CONSTRAINT reject_head");
            sessions.projection().sync("thread");
            var page = sessions.projection().store().page("thread", 50, null);
            assertEquals("事务回滚后的完整内容", page.items().getFirst().item().get("text"));
            assertEquals(1, sessions.projection().store().state("thread").execSeq());
        }
    }
}
