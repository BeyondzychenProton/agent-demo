package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.session.WorkspaceSessionLogStore;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

/** 读取不准备执行；同一会话每次真正执行重新计算可见技能。 */
class SessionReadIsolationTest {
    @TempDir Path workspace;

    @Test void readsDoNotLoadSkillsOrClaimOwnershipAndEachRunRefreshesSkills() throws Exception {
        var visibility = mock(SkillVisibilityService.class);
        when(visibility.namesFor("session-chat", "1")).thenReturn(List.of("first"), List.of("second"));
        var ownership = mock(AgentSessionService.class);
        when(ownership.findUserId("session-chat", "thread")).thenReturn(1L);
        var calls = new AtomicInteger();
        Model model = new Model() {
            public String getModelName() { return "读取隔离回归"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                calls.incrementAndGet();
                return Flux.just(ChatResponse.builder().id("reply-" + calls.get())
                        .content(List.of(TextBlock.builder().text("完成").build())).finishReason("stop").build());
            }
        };
        try (var db = new ChatTestDatabase();
             var sessions = new ChatSessions(workspace, model,
                     new WorkspaceSessionLogStore(new LocalFilesystem(workspace)), "1", db.display, db.readModels,
                     ownership, null, null, null, null, visibility)) {
            for (int i = 0; i < 10; i++) {
                sessions.log("thread").head();
                sessions.snapshot("thread");
                sessions.pendingTask("thread");
            }
            verifyNoInteractions(visibility);
            verify(ownership, never()).register(anyLong(), anyString(), anyString());
            assertEquals(0, calls.get());
            for (int i = 1; i <= 2; i++) {
                String command = "request-" + i;
                sessions.submit("thread", command, "第" + i + "轮");
                long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
                while (!sessions.task("thread", command).settled() && System.nanoTime() < deadline) Thread.sleep(25);
                assertEquals("completed", sessions.task("thread", command).status());
            }
            assertEquals(2, calls.get());
            verify(visibility, times(2)).namesFor("session-chat", "1");
            verify(ownership, times(2)).register(1, "session-chat", "thread");
        }
    }
}
