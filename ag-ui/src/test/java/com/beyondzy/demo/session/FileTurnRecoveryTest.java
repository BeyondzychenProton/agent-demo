package com.beyondzy.demo.session;

import com.beyondzy.demo.config.chat.HtmlUiPolicy;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.support.ChatFileFixture;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionInbox;
import io.agentscope.harness.agent.session.AgentSession;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;
import static com.beyondzy.demo.support.ChatFileFixture.workbook;
import static org.junit.jupiter.api.Assertions.*;

class FileTurnRecoveryTest {
    @TempDir Path root;

    private ChatSessions open(ChatFileFixture f) {
        return open(f, true);
    }

    private ChatSessions open(ChatFileFixture f, boolean enabled) {
        Model model = new Model() {
            public String getModelName() { return "本地回归"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder().id("reply")
                        .content(List.of(TextBlock.builder().text("完成").build())).finishReason("stop").build());
            }
        };
        return new ChatSessions(root.resolve("logs"), model, null, "1", f.db.display, f.db.readModels,
                f.db.agentSessions, List.of(), null, f.users, null, null, 100, ChatTestDatabase.openUiPolicy(),
                HtmlUiPolicy.disabled(), null, enabled ? f.files : null);
    }

    private AgentSession.Task submit(ChatSessions sessions, String key, String text, List<String> ids) {
        return UserContext.call("1", () -> sessions.submit("thread", key, text, null, null, null, null, null, ids));
    }

    private static void waitFor(ChatSessions sessions, String key) throws Exception {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!sessions.task("thread", key).settled() && System.nanoTime() < limit) Thread.sleep(20);
        assertEquals("completed", sessions.task("thread", key).status());
    }

    @Test void compareBeforeMetadataReuseAndRecoverPublishedRetry() throws Exception {
        try (var f = new ChatFileFixture(java.nio.file.Files.createDirectory(root.resolve("files")))) {
            // 第二份先上传完成，重开时仍须按本轮提交顺序定位同名原件。
            String b = f.files.stage(f.scope, "表.xlsx", workbook(2)).file_id();
            String a = f.files.stage(f.scope, "表.xlsx", workbook(1)).file_id();
            List<String> ids = List.of(a, b);
            String turn;
            try (var sessions = open(f)) {
                assertThrows(IllegalArgumentException.class, () -> submit(sessions, "invalid", "输入", List.of(a, a)));
                assertNull(f.db.agentSessions.findUserId("session-chat", "thread"));
                var task = submit(sessions, "one", "输入", ids);
                turn = task.turnId();
                waitFor(sessions, "one");
                var run = f.files.acquire(f.scope);
                assertEquals(ids, sessions.publishInputs(run, turn).stream().map(file -> file.id()).toList());
                f.files.release(run);
                for (var other : List.of(List.of(b, a), List.of(a), List.<String>of(), List.of(b, b))) {
                    var error = assertThrows(IllegalStateException.class, () -> submit(sessions, "one", "输入", other));
                    assertEquals("ATTACHMENT_MISMATCH", error.getMessage());
                }
                assertThrows(IllegalArgumentException.class, () -> submit(sessions, "one", "改正文", ids));
                assertThrows(IllegalStateException.class, () -> submit(sessions, "other", "占用", ids));
                submit(sessions, "two", "后续", List.of());
                waitFor(sessions, "two");
            }
            try (var sessions = open(f)) {
                assertEquals(turn, submit(sessions, "one", "输入", ids).turnId());
                var facts = FileInbox.read(sessions.log("thread"));
                assertEquals(ids, facts.original(turn));
                var run = f.files.acquire(f.scope);
                var reopened = sessions.publishInputs(run, turn);
                assertEquals(ids, reopened.stream().map(file -> file.id()).toList());
                assertEquals(List.of("files/" + a + ".xlsx", "files/" + b + ".xlsx"),
                        reopened.stream().map(file -> file.relativePath()).toList());
                f.files.release(run);
                assertEquals(2, facts.commands().size());
                assertEquals("输入", facts.commands().getFirst().messages().getFirst().getTextContent());
                assertTrue(FileInbox.input(facts.commands().getLast()).isEmpty());
            }
        }
    }

    @Test void queueRejectedAndRespondHaveDifferentOwnership() throws Exception {
        try (var f = new ChatFileFixture(java.nio.file.Files.createDirectory(root.resolve("files")));
             var sessions = open(f)) {
            String id = f.files.stage(f.scope, "表.xlsx", workbook(1)).file_id();
            f.register();
            var log = sessions.log("thread");
            var message = Msg.builder().role(MsgRole.USER).textContent("输入")
                    .metadata(Map.of(FileInbox.KEY, Map.of("attachment_ids", List.of(id)))).build();
            var queued = new SessionInbox.Command("a", "submit", "turn", List.of(message), List.of());
            var inbox = new SessionInbox(log);
            inbox.locked(tx -> tx.accept(queued));
            assertThrows(IllegalStateException.class, () -> submit(sessions, "b", "新请求", List.of(id)));
            assertThrows(IllegalStateException.class, () -> FileInbox.read(log).original("turn"));
            inbox.locked(tx -> { tx.reject(queued, "拒绝"); return null; });
            assertTrue(FileInbox.read(log).occupied().isEmpty());
            var task = submit(sessions, "b", "新请求", List.of(id));
            waitFor(sessions, "b");
            inbox.locked(tx -> tx.accept(new SessionInbox.Command("c", "respond", task.turnId(), List.of(), List.of())));
            inbox.locked(tx -> tx.accept(new SessionInbox.Command("d", "submit", "later", List.of(message), List.of())));
            assertEquals(List.of(id), FileInbox.read(log).original(task.turnId()));
            assertThrows(IllegalStateException.class, () -> submit(sessions, "c", "键冲突", List.of()));
        }
    }

    @Test void concurrentSubmissionsHaveOneWinner() throws Exception {
        try (var f = new ChatFileFixture(java.nio.file.Files.createDirectory(root.resolve("files")));
             var sessions = open(f); var pool = Executors.newFixedThreadPool(2)) {
            String id = f.files.stage(f.scope, "表.xlsx", workbook(1)).file_id();
            var gate = new CyclicBarrier(2);
            Callable<String> attempt = () -> {
                gate.await(5, TimeUnit.SECONDS);
                try { return submit(sessions, UUID.randomUUID().toString(), "输入", List.of(id)).commandId(); }
                catch (IllegalStateException e) { assertEquals("ATTACHMENT_IN_USE", e.getMessage()); return null; }
            };
            var a = pool.submit(attempt);
            var b = pool.submit(attempt);
            var winner = a.get(10, TimeUnit.SECONDS);
            var other = b.get(10, TimeUnit.SECONDS);
            assertNotEquals(winner == null, other == null);
            waitFor(sessions, winner == null ? other : winner);
            assertEquals(1, FileInbox.read(sessions.log("thread")).commands().size());
        }
    }

    @Test void cleanupReadsQueueAndHiddenFactsWithoutStartingTask() throws Exception {
        try (var f = new ChatFileFixture(java.nio.file.Files.createDirectory(root.resolve("files")));
             var sessions = open(f)) {
            f.register();
            String id = f.files.stage(f.scope, "表.xlsx", workbook(1)).file_id();
            var message = Msg.builder().role(MsgRole.USER).textContent("测试")
                    .metadata(Map.of(FileInbox.KEY, Map.of("attachment_ids", List.of(id)))).build();
            var command = new SessionInbox.Command("q", "submit", "turn", List.of(message), List.of());
            var log = sessions.log("thread");
            var inbox = new SessionInbox(log);
            inbox.locked(tx -> tx.accept(command));
            org.mockito.Mockito.when(f.clock.millis()).thenReturn(f.now + TimeUnit.DAYS.toMillis(2));
            sessions.cleanupFiles(f.scope);
            Path staged = f.root.resolve("1/thread/staging/" + id + ".xlsx");
            assertTrue(java.nio.file.Files.isRegularFile(staged));
            inbox.locked(tx -> { tx.reject(command, "未启动"); return null; });
            f.db.agentSessions.hide(1, "session-chat", "thread");
            sessions.cleanupFiles(f.scope);
            assertFalse(java.nio.file.Files.exists(staged));
            assertEquals(0, log.head().seq());
        }
    }

    @Test void hiddenArtifactExpiresWithoutReopeningSession() throws Exception {
        try (var f = new ChatFileFixture(java.nio.file.Files.createDirectory(root.resolve("files")));
             var sessions = open(f)) {
            f.register();
            var run = f.files.acquire(f.scope);
            f.files.publishInputs(run, "turn", List.of());
            var result = f.files.deliver(run, "turn", "报告.xlsx", workbook(1), false);
            f.files.release(run);
            Path path = f.root.resolve("1/thread/files/" + result.file_id() + ".xlsx");
            assertTrue(java.nio.file.Files.isRegularFile(path));
            f.db.agentSessions.hide(1, "session-chat", "thread");
            org.mockito.Mockito.when(f.clock.millis()).thenReturn(f.now + TimeUnit.DAYS.toMillis(8));
            sessions.cleanupFiles(f.scope);
            assertFalse(java.nio.file.Files.exists(path));
        }
    }

    @Test void rollbackDoesNotStartQueuedCommandEvenOnPlainSubmit() throws Exception {
        try (var f = new ChatFileFixture(java.nio.file.Files.createDirectory(root.resolve("files")))) {
            f.register();
            try (var sessions = open(f)) {
                var inbox = new SessionInbox(sessions.log("thread"));
                var msg = Msg.builder().role(MsgRole.USER).textContent("待处理").build();
                inbox.locked(tx -> tx.accept(new SessionInbox.Command("queued", "submit", "turn", List.of(msg), List.of())));
            }
            java.nio.file.Files.writeString(root.resolve("logs/.chat-files-instance"), "fixture");
            try (var disabled = open(f, false)) {
                var error = assertThrows(IllegalStateException.class, () -> submit(disabled, "next", "普通消息", List.of()));
                assertTrue(error.getMessage().contains("暂停自动恢复"), error::getMessage);
                assertEquals(1, FileInbox.read(disabled.log("thread")).commands().size());
                assertEquals(0, disabled.log("thread").head().seq());
            }
        }
    }

    @Test void optionalJsonFieldPreservesOldClientAndExposesConflict() throws Exception {
        try (var f = new ChatFileFixture(java.nio.file.Files.createDirectory(root.resolve("files")));
             var sessions = open(f)) {
            var client = org.springframework.test.web.reactive.server.WebTestClient.bindToController(
                    new com.beyondzy.demo.web.chat.ChatController(sessions))
                    .webFilter((e, chain) -> chain.filter(e).contextWrite(ChatTestDatabase.security())).build();
            String url = "/api/sessions/thread/turns";
            String id = f.files.stage(f.scope, "表.xlsx", workbook(1)).file_id();
            client.post().uri(url).bodyValue(Map.of("request_id", "a", "message", "处理", "attachment_ids", List.of(id)))
                    .exchange().expectStatus().isOk();
            waitFor(sessions, "a");
            var error = client.post().uri(url).bodyValue(Map.of("request_id", "a", "message", "处理"))
                    .exchange().expectStatus().isEqualTo(409).expectBody(Map.class).returnResult().getResponseBody();
            assertEquals("ATTACHMENT_MISMATCH", error.get("error"));
            client.post().uri(url).bodyValue(Map.of("request_id", "b", "message", "后续"))
                    .exchange().expectStatus().isOk();
            waitFor(sessions, "b");
            var commands = FileInbox.read(sessions.log("thread")).commands();
            assertEquals(List.of(id), FileInbox.input(commands.getFirst()));
            assertTrue(FileInbox.input(commands.getLast()).isEmpty());
        }
    }
}
