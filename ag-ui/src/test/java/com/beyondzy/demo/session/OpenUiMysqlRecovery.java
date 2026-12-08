package com.beyondzy.demo.session;

import com.beyondzy.demo.config.chat.OpenUiTurnMiddleware;
import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.support.ChatTestDatabase;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in isolated MySQL acceptance; the URL is constrained by ChatTestDatabase. No application credentials. */
public final class OpenUiMysqlRecovery {
    public static void main(String[] args) throws Exception {
        var report = new ArrayList<Map<String, Object>>();
        Path root = Files.createTempDirectory("openui-mysql-recovery-");
        try (var db = new ChatTestDatabase("jdbc:mysql://127.0.0.1:13389/openui_acceptance?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai")) {
            assertEquals("8.0.45", db.jdbc.queryForObject("SELECT VERSION()", String.class));
            assertEquals("json", db.jdbc.queryForObject("SELECT DATA_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_mcp_tool' AND COLUMN_NAME='approval_display_json'", String.class));
            for (boolean before : List.of(true, false)) {
                var calls = new AtomicInteger(); var server = OpenUiCatalogRecoveryTest.business(calls); String thread = "mysql-" + UUID.randomUUID();
                var workspace = root.resolve(thread); Map<String, Object> accepted;
                try (var sessions = db.sessionsWithDirectory(workspace, new OpenUiCatalogRecoveryTest.ResumeModel(before), List.of(server), OpenUiCatalogTest.policy(OpenUiGenerationMode.ON_DEMAND, true))) {
                    sessions.submit(thread, "first", "隔离MySQL恢复", null, OpenUiTurnMiddleware.VERSION, "web-pc");
                    OpenUiCatalogTest.await(() -> sessions.pendingTask(thread) == null && !sessions.snapshot(thread).pending().isEmpty());
                    accepted = Map.copyOf(OpenUiCatalogRecoveryTest.accepted(sessions, thread));
                    assertEquals(0, calls.get()); sessions.projection().sync(thread);
                    assertFalse(sessions.projection().store().page(thread, 50, null).items().isEmpty());
                }
                try (var sessions = db.sessionsWithDirectory(workspace, new OpenUiCatalogRecoveryTest.ResumeModel(before), List.of(server), OpenUiCatalogTest.policy(OpenUiGenerationMode.INLINE, true))) {
                    assertEquals(accepted, OpenUiCatalogRecoveryTest.accepted(sessions, thread));
                    String command = before ? sessions.choose(thread, "before-choice", "a").commandId() : sessions.answer(thread, "business-call", "approve", "").commandId();
                    OpenUiCatalogTest.settled(sessions, thread, command); assertEquals(before ? 0 : 1, calls.get());
                    sessions.projection().sync(thread);
                    assertFalse(ReadModelStore.json(sessions.projection().store().page(thread, 50, null)).contains("Component Signatures"));
                    report.add(Map.of("beforeCatalog", before, "instances", 2, "database", "isolated MySQL 8.0.45",
                            "workspace", workspace.toString(), "restoredSeq", sessions.log(thread).head().seq(), "businessExecutions", calls.get(), "result", "passed"));
                }
            }
        }
        Files.writeString(Path.of(args[0]), ReadModelStore.json(report)); System.out.println(ReadModelStore.json(report));
    }
}
