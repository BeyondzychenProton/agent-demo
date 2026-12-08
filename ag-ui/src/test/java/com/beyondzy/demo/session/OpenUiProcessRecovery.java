package com.beyondzy.demo.session;

import com.beyondzy.demo.config.chat.*;
import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.support.ChatTestDatabase;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Two separate JVM invocations, durable isolated MySQL + filesystem logs, no business configuration. */
public final class OpenUiProcessRecovery {
    public static void main(String[] args) throws Exception {
        String phase = args[0]; Path workspace = Path.of(args[1]).toAbsolutePath().normalize();
        assertTrue(workspace.startsWith(Path.of("C:/Users/shanH/.codex/tmp/openui-delivery-20261208/process-recovery").toAbsolutePath().normalize()));
        boolean before = Boolean.parseBoolean(args[2]), generationAfter = Boolean.parseBoolean(args[3]);
        Files.createDirectories(workspace); Path writes = workspace.resolve("controlled-writes.jsonl");
        var delegate = OpenUiCatalogRecoveryTest.business(new AtomicInteger());
        McpServer server = new McpServer() {
            public String id() { return delegate.id(); }
            public List<McpToolDefinition> listTools() { return delegate.listTools(); }
            public McpCallResult callTool(String name, Map<String, Object> input, String user) {
                try { Files.writeString(writes, "controlled fixture write\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND); }
                catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
                return delegate.callTool(name, input, user);
            }
        };
        String thread = "process-" + workspace.getFileName(); Path expected = workspace.resolve("expected.json");
        try (var db = new ChatTestDatabase("jdbc:mysql://127.0.0.1:13389/openui_acceptance?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai");
             var sessions = db.sessionsWithDirectory(workspace, new OpenUiCatalogRecoveryTest.ResumeModel(before), List.of(server),
                     OpenUiCatalogTest.policy(phase.equals("prepare") ? OpenUiGenerationMode.ON_DEMAND : OpenUiGenerationMode.INLINE,
                             phase.equals("prepare") || generationAfter))) {
            if (phase.equals("prepare")) {
                sessions.submit(thread, "first", "跨进程恢复验证", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                OpenUiCatalogTest.await(() -> sessions.pendingTask(thread) == null && !sessions.snapshot(thread).pending().isEmpty());
                assertFalse(Files.exists(writes));
                Files.writeString(expected, ReadModelStore.json(Map.of("metadata", OpenUiCatalogRecoveryTest.accepted(sessions, thread),
                        "turnId", sessions.task(thread, "first").turnId(), "seq", sessions.log(thread).head().seq(), "pid", ProcessHandle.current().pid())));
            } else {
                assertEquals("resume", phase); var saved = ReadModelStore.decode(Files.readString(expected), Map.class);
                assertNotEquals(((Number) saved.get("pid")).longValue(), ProcessHandle.current().pid());
                assertEquals(saved.get("metadata"), ReadModelStore.decode(ReadModelStore.json(OpenUiCatalogRecoveryTest.accepted(sessions, thread)), Map.class));
                assertEquals(saved.get("turnId"), sessions.submit(thread, "first", "跨进程恢复验证", null, "unknown-original-retry", "unknown").turnId());
                String command = before ? sessions.choose(thread, "before-choice", "a").commandId()
                        : sessions.answer(thread, "business-call", "approve", "").commandId();
                OpenUiCatalogTest.settled(sessions, thread, command);
                int executions = Files.exists(writes) ? Files.readAllLines(writes).size() : 0;
                assertEquals(before ? 0 : 1, executions);
                assertTrue(sessions.log(thread).head().seq() > ((Number) saved.get("seq")).longValue());
                sessions.projection().sync(thread);
                assertFalse(ReadModelStore.json(sessions.projection().store().page(thread, 50, null)).contains("Component Signatures"));
                Files.writeString(workspace.resolve("recovered.json"), ReadModelStore.json(Map.of("preparePid", saved.get("pid"),
                        "resumePid", ProcessHandle.current().pid(), "beforeCatalog", before, "generationAfter", generationAfter,
                        "acceptedMode", "on-demand", "restartMode", "inline", "turnId", saved.get("turnId"), "businessExecutions", executions,
                        "restoredSeq", sessions.log(thread).head().seq(), "result", "passed")));
            }
        }
    }
}
