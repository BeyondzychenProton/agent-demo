package com.beyondzy.demo.readmodel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.session.WorkspaceSessionLogStore;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.session.SessionKey;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 多个连接续期同一订阅时共享日志检查与短期状态查询。 */
class ProjectionPollingTest {
    @TempDir Path workspace;

    @Test void repeatedSubscribersShareInitializationAndStatusReads() {
        var opens = new AtomicInteger();
        var logs = new WorkspaceSessionLogStore(new LocalFilesystem(workspace));
        var context = RuntimeContext.builder().userId("1").sessionId("thread").build();
        try (var database = new ChatTestDatabase()) {
            var persistence = mock(com.beyondzy.demo.service.readmodel.ReadModelPersistenceService.class,
                    org.mockito.AdditionalAnswers.delegatesTo(database.readModels));
            try (var projection = new ProjectionService(thread -> {
                opens.incrementAndGet();
                return logs.open(new SessionKey("session-chat", "1", thread), context);
            }, persistence, 1000)) {
                UserContext.run("1", () -> projection.watch("thread"));
                int initialized = opens.get();
                clearInvocations(persistence);
                UserContext.run("1", () -> {
                    for (int i = 0; i < 100; i++) {
                        projection.watch("thread");
                        projection.status("thread");
                    }
                });
                // 容许后台 tick 的真实并发，查询量仍应显著少于连接数。
                assertTrue(opens.get() - initialized < 5);
                verify(persistence, atMost(5)).state("thread");
                verify(persistence, atMost(5)).pendingCount("thread");
                assertEquals(1000, projection.pollMillis());
            }
        }
    }
}
