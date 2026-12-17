package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.Model;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
                // 未登记的历史日志也须可读，不能因读列表而认领。
                if (i != 0) db.agentSessions.register(1, "session-chat", id);
                var log = sessions.log(id);
                var writer = log.acquire("fixture", Duration.ofMinutes(1));
                var user = Msg.builder().id(id).role(MsgRole.USER).textContent("问题" + i).build();
                try {
                    log.commit(writer, id, 0, List.of(new SessionEvent(1, id, 1, 1000 + i,
                            "message/user", "fixture", id, false, JsonUtils.getJsonCodec().toJson(Map.of("message", user)))));
                } finally { log.release(writer); }
            }
            db.agentSessions.rename(1, "session-chat", "row-44", "我的标题");
            db.agentSessions.rename(2, "session-chat", "row-44", "其他账号");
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
            assertNull(db.agentSessions.findUserId("session-chat", "row-0"));
            db.agentSessions.register(2, "session-chat", "row-0");
            assertThrows(SessionNotFoundException.class, () -> sessions.threads(20, second.nextCursor()));
            assertTrue(firstQueries > 0 && firstQueries <= 3, "首页查询数 " + firstQueries);
            assertTrue(nextQueries > 0 && nextQueries <= 3, "续页查询数 " + nextQueries);
        }
    }

    private static int queries(ChatTestDatabase db) {
        return db.jdbc.queryForObject("SELECT COALESCE(SUM(EXECUTION_COUNT), 0) FROM INFORMATION_SCHEMA.QUERY_STATISTICS "
                + "WHERE LOWER(SQL_STATEMENT) LIKE 'select%from agent_session%' "
                + "AND LOWER(SQL_STATEMENT) NOT LIKE '%information_schema%'", Integer.class);
    }
}
