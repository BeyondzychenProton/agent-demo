package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

import com.beyondzy.demo.mapper.agent.SpecialistMapper.Work;
import com.beyondzy.demo.service.agent.SpecialistRuntime.Pending;
import com.beyondzy.demo.service.skill.support.SkillJson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceTakeoverTest {
    @TempDir Path root;

    /** 子进程保留一个待审批轮次与后续排队命令，退出时故意不走应用的 close。 */
    public static void main(String[] args) throws Exception {
        var fixture = new SpecialistRuntimeTest();
        fixture.workspace = Path.of(args[0]);
        var owner = WorkspaceOwner.acquire(fixture.workspace,0);
        fixture.setup();
        var runtime = fixture.open();
        var ticket = fixture.run(runtime,fixture.meeting,"first","订会","suspended");
        var queued = runtime.submit(fixture.meeting,"second","查询空闲");
        assertEquals("queued",queued.command().status());
        assertEquals(0,fixture.writes.get());
        var pending = new Pending(ticket.workId(),ticket.command().turnId(),"book-1");
        Files.writeString(fixture.workspace.resolve("handoff.json"),SkillJson.write(pending));
        Files.createFile(fixture.workspace.resolve("ready"));
        System.in.read();
        java.lang.ref.Reference.reachabilityFence(owner);
    }

    @Test void secondJvmWaitsForOwnershipAndRestoresExactlyOneDecision() throws Exception {
        var java = Path.of(System.getProperty("java.home"),"bin","java");
        var log = root.resolve("worker.log");
        var builder = new ProcessBuilder(java.toString(), WorkspaceTakeoverTest.class.getName(), root.toString());
        builder.environment().put("CLASSPATH",System.getProperty("java.class.path"));
        var child = builder.redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            for (int i=0; i<450 && child.isAlive() && !Files.exists(root.resolve("ready")); i++) Thread.sleep(100);
            assertTrue(Files.exists(root.resolve("ready")), () -> "测试子进程未就绪，检查 " + log);
            assertThrows(IllegalStateException.class, () -> WorkspaceOwner.acquire(root,0));
            child.getOutputStream().close();
            try (var owner = WorkspaceOwner.acquire(root,15)) {
                assertTrue(child.waitFor(10,TimeUnit.SECONDS));
                assertEquals(0,child.exitValue());
                assertThrows(IllegalStateException.class, () -> WorkspaceOwner.acquire(root,0));
                var pending = SkillJson.read(Files.readString(root.resolve("handoff.json")), Pending.class);
                var fixture = new SpecialistRuntimeTest();
                fixture.workspace = root;
                fixture.setup();
                var work = new Work(pending.workId(),11,"root","meeting");
                fixture.works.put(work.workId(),work);
                when(fixture.mapper.page("")).thenReturn(List.of(work));
                try (var runtime = fixture.open()) {
                    runtime.recover();
                    var key = fixture.meeting;
                    var session = runtime.owned(key,work.workId());
                    assertEquals("queued",session.task("job-second").status());
                    assertEquals("pending",runtime.interactions(key).get("book-1").hitl().interactionStatus());
                    assertEquals(0,fixture.writes.get());
                    var answer = runtime.answer(key,pending,"approve",null);
                    assertEquals("completed",runtime.awaitAnswer(key,pending,answer).block(Duration.ofSeconds(15)).status());
                    assertFalse(runtime.answer(key,pending,"approve",null).created());
                    assertEquals("completed",session.await(session.task("job-second")).block(Duration.ofSeconds(15)).status());
                    assertEquals(1,fixture.writes.get());
                }
            }
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(10,TimeUnit.SECONDS);
        }
    }
}
