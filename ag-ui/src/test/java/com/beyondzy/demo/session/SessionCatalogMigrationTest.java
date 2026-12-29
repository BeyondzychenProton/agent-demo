package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;

import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionKey;
import io.agentscope.core.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionCatalogMigrationTest {
    @TempDir Path workspace;
    private static final String AGENT = "session-chat";

    private void legacy(String id, long time) {
        var store = new UserWorkspaceLog(workspace).store();
        var log = store.open(new SessionKey("1", AGENT, id),
                RuntimeContext.builder().userId("1").sessionId(id).build());
        var writer = log.acquire("fixture", Duration.ofMinutes(1));
        try {
            var msg = Msg.builder().id(id).role(MsgRole.USER).textContent("首问").build();
            log.commit(writer, id, 0, List.of(new SessionEvent(1, id, 1, time,
                    "message/user", "fixture", id, false, JsonUtils.getJsonCodec().toJson(Map.of("message", msg))),
                    new SessionEvent(1, id + "end", 2, time + 800, "run/end", "fixture", id, false, "{}")));
        } finally { log.release(writer); }
    }

    @Test void migratesUnregisteredHistoryOnceAndPreservesObjects() {
        try (var db = new ChatTestDatabase(System.getenv("CATALOG_ISOLATED_TEST_URL"))) {
            var sql = db.jdbc;
            sql.execute("CREATE TABLE app_user(id BIGINT PRIMARY KEY)");
            sql.execute("INSERT INTO app_user VALUES(1)");
            legacy("a", 1000);
            legacy("b", 2000);
            legacy("c", 2000);
            legacy("d", 3000);
            db.agentSessions.register(1, AGENT, "b");
            for (var item : Map.of("thread-sidebar/session-chat", "{\"pinned\":[\"a\"],\"hidden\":[\"d\"]}",
                    "thread-titles/session-chat/a", "保留名称", "thread-title-attempts/session-chat/b", "1").entrySet())
                sql.update("""
                        INSERT INTO agent_session_object(user_id,object_path,version,payload,gmt_create,gmt_modified)
                        VALUES(1,?,7,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                        """, item.getKey(), item.getValue().getBytes(StandardCharsets.UTF_8));
            SessionCatalogMigration.run(sql, workspace, "check");
            assertNull(db.agentSessions.row(1, AGENT, "a"));
            for (var mode : List.of("apply", "apply", "verify")) SessionCatalogMigration.run(sql, workspace, mode);
            var first = ThreadCatalog.directory(db.agentSessions, 1, AGENT, 2, null);
            assertEquals(List.of("a","c"), first.threads().stream().map(ThreadCatalog.Summary::id).toList());
            assertEquals(1000, first.threads().getFirst().updatedAt());
            assertEquals("保留名称", first.threads().getFirst().title());
            assertEquals(7, db.agentSessions.titleState(1, AGENT, "a").revision());
            assertFalse(db.agentSessions.nameIfAbsent(1, AGENT, "a", "覆盖"));
            assertFalse(db.agentSessions.claimTitleGeneration(1, AGENT, "b"));
            var next = ThreadCatalog.directory(db.agentSessions, 1, AGENT, 2, first.nextCursor());
            assertEquals(List.of("b"), next.threads().stream().map(ThreadCatalog.Summary::id).toList());
            assertEquals("首问", next.threads().getFirst().title());
            assertEquals(3, sql.queryForObject("SELECT COUNT(*) FROM agent_session_object", Integer.class));
            db.agentSessions.rename(1, AGENT, "a", "切换后");
            assertThrows(IllegalStateException.class, () -> SessionCatalogMigration.run(sql, workspace, "apply"));
            sql.update("UPDATE agent_session SET last_message_time=NULL WHERE session_id='a'");
            SessionCatalogMigration.run(sql, workspace, "repair");
            assertEquals("切换后", db.agentSessions.title(1, AGENT, "a"));
            assertNotNull(db.agentSessions.row(1, AGENT, "a").getLastMessageTime());
            // 模拟 V26 前的跨用户同名历史，当前登记接口禁止新增这种记录。
            sql.update("INSERT INTO agent_session(user_id,agent_id,session_id,gmt_create,gmt_modified) "
                    + "VALUES (2,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", AGENT, "b");
            assertThrows(IllegalStateException.class, () -> SessionCatalogMigration.run(sql, workspace, "check"));
        }
    }
}
