package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.model.Model;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ThreadListQueryTest {
    @TempDir Path workspace;

    @Test void pagesBatchOwnershipAndTitlesAndRecheckAccess() {
        var model = mock(Model.class);
        when(model.getModelName()).thenReturn("目录查询测试");
        try (var db = new ChatTestDatabase(); var sessions = db.sessionsWithDirectory(workspace, model)) {
            for (int i = 0; i < 45; i++) {
                String id = "row-" + i;
                // 只有目录行，没有日志，列表仍应完整分页。
                db.agentSessions.register(1, "session-chat", id);
                db.agentSessions.accepted(1, "session-chat", id, "问题" + i, 1000 + i);
            }
            db.agentSessions.register(1, "session-chat", "empty");
            db.agentSessions.accepted(1, "session-chat", "row-1", "重放", 999);
            db.agentSessions.rename(1, "session-chat", "row-44", "我的标题");
            db.agentSessions.register(2, "session-chat", "another");
            db.agentSessions.accepted(2, "session-chat", "another", "其他账号", 2000);
            db.jdbc.execute("SET QUERY_STATISTICS TRUE");
            long start = System.nanoTime();
            var first = sessions.threads(20, null);
            long firstMillis = (System.nanoTime() - start) / 1_000_000;
            int firstQueries = queries(db);
            assertEquals("我的标题", first.threads().getFirst().title());
            assertEquals(20, first.threads().size());
            db.agentSessions.rename(1, "session-chat", "row-24", "翻页前改名");
            int before = queries(db);
            start = System.nanoTime();
            var second = sessions.threads(20, first.nextCursor());
            long nextMillis = (System.nanoTime() - start) / 1_000_000;
            int nextQueries = queries(db) - before;
            System.out.printf("catalog 45/20: first=%d SQL %dms, next=%d SQL %dms%n",
                    firstQueries, firstMillis, nextQueries, nextMillis);
            assertEquals("翻页前改名", second.threads().getFirst().title());
            assertEquals("row-5", second.threads().getLast().id());
            var last = sessions.threads(20, second.nextCursor());
            assertEquals(5, last.threads().size());
            assertEquals("row-1", last.threads().get(3).id());
            assertEquals(1001, last.threads().get(3).updatedAt());
            assertNull(last.nextCursor());
            assertEquals(1L, db.agentSessions.findUserId("session-chat", "row-0"));
            assertThrows(SessionNotFoundException.class, () -> db.agentSessions.register(2, "session-chat", "row-0"));
            // 正常登记已拦截异主写入。直接模拟 V26 之前的冲突行，仍需验证分页读取拒绝冲突。
            db.jdbc.update("INSERT INTO agent_session(user_id,agent_id,session_id,gmt_create,gmt_modified) "
                    + "VALUES (2,'session-chat','row-0',NOW(),NOW())");
            assertThrows(SessionNotFoundException.class, () -> sessions.threads(20, second.nextCursor()));
            assertTrue(firstQueries > 0 && firstQueries == 1, "首页查询数 " + firstQueries);
            assertTrue(nextQueries > 0 && nextQueries == 1, "续页查询数 " + nextQueries);
        }
    }

    private static int queries(ChatTestDatabase db) {
        return db.jdbc.queryForObject("SELECT COALESCE(SUM(EXECUTION_COUNT), 0) FROM INFORMATION_SCHEMA.QUERY_STATISTICS "
                + "WHERE LOWER(SQL_STATEMENT) LIKE 'select%from agent_session%' "
                + "AND LOWER(SQL_STATEMENT) NOT LIKE '%information_schema%'", Integer.class);
    }
}
