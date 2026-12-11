package com.beyondzy.demo.service.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.exception.chat.HtmlArtifactException;
import com.beyondzy.demo.service.chat.impl.HtmlArtifactServiceImpl;
import com.beyondzy.demo.service.session.AgentSessionService;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HtmlArtifactServiceTest {
    @TempDir Path root;
    private AgentSessionService directory() {
        var directory = mock(AgentSessionService.class);
        when(directory.findUserId(eq("session-chat"), anyString())).thenReturn(1L);
        when(directory.sidebar(anyLong(), anyString())).thenReturn(AgentSessionService.Sidebar.empty());
        return directory;
    }
    private HtmlArtifactServiceImpl service(AgentSessionService directory) {
        return new HtmlArtifactServiceImpl(root, directory, "session-chat", user -> true, user -> true);
    }
    private HtmlArtifactService.Receipt save(HtmlArtifactService service, String run, String call, String html) {
        return service.save("1", "session", run, call, "标题", "摘要", html);
    }
    @Test void utf8BoundaryIdempotencyConflictAndRestart() throws Exception {
        var directory = directory(); var service = service(directory);
        var saved = save(service, "run", "call", "<p>中文</p>");
        assertEquals(13, saved.bytes());
        assertTrue(saved.artifactId().matches("[a-f0-9]{32}"));
        assertEquals(saved, save(service(directory), "run", "call", "<p>中文</p>"));
        assertEquals("idempotency_conflict", assertThrows(HtmlArtifactException.class,
                () -> save(service, "run", "call", "changed")).reasonCode());
        assertEquals("idempotency_conflict", assertThrows(HtmlArtifactException.class,
                () -> service.save("1", "session", "run", "call", "其他标题", "摘要", "<p>中文</p>")).reasonCode());
        assertEquals("<p>中文</p>", service(directory).read("1", "session", saved.artifactId()).html());
        save(service, "boundary", "call", "x".repeat(256 * 1024));
        assertEquals("invalid_input", assertThrows(HtmlArtifactException.class,
                () -> save(service, "over", "call", "x".repeat(256 * 1024 + 1))).reasonCode());
        assertThrows(HtmlArtifactException.class, () -> save(service, "bad", "call", "\ud800"));
        try (var files = Files.list(root.resolve("1/artifacts/session"))) { assertEquals(2, files.count()); }
    }
    @Test void refusesForeignMissingHiddenPathsAndDisabledWithoutRegistering() {
        var directory = directory(); var service = service(directory);
        var saved = save(service, "run", "call", "a");
        assertEquals("session_unavailable", assertThrows(HtmlArtifactException.class,
                () -> service.read("2", "session", saved.artifactId())).reasonCode());
        when(directory.findUserId("session-chat", "missing")).thenReturn(null);
        assertThrows(HtmlArtifactException.class, () -> service.read("1", "missing", saved.artifactId()));
        assertThrows(HtmlArtifactException.class, () -> service.read("1", "other", saved.artifactId()));
        assertThrows(HtmlArtifactException.class, () -> service.read("1", "../session", saved.artifactId()));
        when(directory.sidebar(1, "session-chat")).thenReturn(new AgentSessionService.Sidebar(Set.of(), Set.of("session")));
        assertThrows(HtmlArtifactException.class, () -> service.read("1", "session", saved.artifactId()));
        assertThrows(HtmlArtifactException.class, () -> save(service, "other", "call", "a"));
        verify(directory, never()).register(anyLong(), anyString(), anyString());
        var off = new HtmlArtifactServiceImpl(root, directory(), "session-chat", user -> false, user -> false);
        assertEquals("disabled", assertThrows(HtmlArtifactException.class, () -> save(off, "x", "x", "a")).reasonCode());
        assertEquals("disabled", assertThrows(HtmlArtifactException.class, () -> off.read("1", "session", saved.artifactId())).reasonCode());
        var broken = directory();
        when(broken.findUserId(anyString(), anyString())).thenThrow(new IllegalStateException("PRIVATE_DATABASE_DETAIL"));
        assertEquals("storage_unavailable", assertThrows(HtmlArtifactException.class,
                () -> service(broken).read("1", "session", saved.artifactId())).getMessage());
        doReturn(Long.MAX_VALUE).when(broken).findUserId(anyString(), anyString());
        var maxOwner = service(broken).save(Long.toString(Long.MAX_VALUE), "session", "run", "call", "标题", "摘要", "x");
        assertEquals("x", service(broken).read(Long.toString(Long.MAX_VALUE), "session", maxOwner.artifactId()).html());
        assertThrows(HtmlArtifactException.class, () -> service.read("9999999999999999999", "session", saved.artifactId()));
    }
    @Test void concurrentSameCallWritesOneFileAndRunQuotaIsAtomic() throws Exception {
        var service = service(directory());
        try (var pool = Executors.newFixedThreadPool(8)) {
            var calls = new ArrayList<Callable<String>>();
            for (int i = 0; i < 16; i++) calls.add(() -> save(service, "run", "same", "x").artifactId());
            var ids = new HashSet<String>(); for (var result : pool.invokeAll(calls)) ids.add(result.get());
            assertEquals(1, ids.size());
            var quota = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 8; i++) { int call = i; quota.add(() -> {
                try { save(service, "run", "call" + call, "x"); return true; }
                catch (HtmlArtifactException error) { assertEquals("quota_exceeded", error.reasonCode()); return false; }
            }); }
            int successes = 0; for (var result : pool.invokeAll(quota)) if (result.get()) successes++;
            assertEquals(3, successes);
        }
        try (var files = Files.list(root.resolve("1/artifacts/session"))) { assertEquals(4, files.count()); }
    }
    @Test void sessionCountQuotaAndSessionByteQuotaAreEnforced() {
        var service = service(directory());
        for (int i = 0; i < 50; i++) save(service, "run" + i, "call", "x");
        assertEquals("quota_exceeded", assertThrows(HtmlArtifactException.class,
                () -> save(service, "extra", "call", "x")).reasonCode());
        // 独立会话可继续使用；会话额度不影响其他会话。
        for (int i = 0; i < 40; i++) service.save("1", "bytes", "run" + i, "call", "标题", "摘要", "x".repeat(256 * 1024));
        assertEquals("quota_exceeded", assertThrows(HtmlArtifactException.class,
                () -> service.save("1", "bytes", "extra", "call", "标题", "摘要", "x")).reasonCode());
    }
    @Test void partialAndCorruptFilesAreNeverReadAndFailuresHaveNoPathOrSource() throws Exception {
        var service = service(directory()); var saved = save(service, "run", "call", "UNIQUE_SOURCE");
        Path dir = root.resolve("1/artifacts/session");
        Files.writeString(dir.resolve(".artifact-interrupted.tmp"), "UNIQUE_SOURCE");
        assertThrows(HtmlArtifactException.class, () -> service.read("1", "session", "0".repeat(32)));
        Path target = dir.resolve(saved.artifactId() + ".json");
        Files.writeString(target, Files.readString(target).replace("UNIQUE_SOURCE", "TAMPERED"));
        var error = assertThrows(HtmlArtifactException.class, () -> service.read("1", "session", saved.artifactId()));
        assertEquals("storage_unavailable", error.getMessage()); assertNull(error.getCause());
        assertEquals("storage_unavailable", assertThrows(HtmlArtifactException.class,
                () -> save(service, "run", "other", "x")).reasonCode());
    }
    @Test void restoredFilesAcrossSessionsCountTowardUserQuota() throws Exception {
        var directory = directory(); var service = service(directory);
        var saved = save(service, "seed", "call", "x".repeat(256 * 1024));
        String template = Files.readString(root.resolve("1/artifacts/session/" + saved.artifactId() + ".json"));
        // 重启装载夹具：399个有效文件加seed恰好100MiB，避免用反复保存的写放大测试配额。
        for (int i = 0; i < 399; i++) {
            String session = "restored" + (i / 40);
            String id = UUID.randomUUID().toString().replace("-", "");
            Path dir = Files.createDirectories(root.resolve("1/artifacts/" + session));
            Files.writeString(dir.resolve(id + ".json"), template.replace(saved.artifactId(), id)
                    .replace("\"session\":\"session\"", "\"session\":\"" + session + "\"")
                    .replace("\"runId\":\"seed\"", "\"runId\":\"restored" + i + "\""));
        }
        assertEquals("quota_exceeded", assertThrows(HtmlArtifactException.class,
                () -> service(directory).save("1", "new-session", "extra", "call", "标题", "摘要", "x")).reasonCode());
        assertEquals(saved, save(service(directory), "seed", "call", "x".repeat(256 * 1024)));
    }
    @Test void unwritableLayoutAndHideDuringCommitDoNotReturnSaved() throws Exception {
        Files.writeString(root.resolve("1"), "not-a-directory");
        assertEquals("storage_unavailable", assertThrows(HtmlArtifactException.class,
                () -> save(service(directory()), "run", "call", "x")).reasonCode());
        Files.delete(root.resolve("1"));
        var directory = directory(); var checks = new java.util.concurrent.atomic.AtomicInteger();
        when(directory.sidebar(1, "session-chat")).thenAnswer(invocation -> checks.incrementAndGet() >= 3
                ? new AgentSessionService.Sidebar(Set.of(), Set.of("session")) : AgentSessionService.Sidebar.empty());
        assertEquals("session_unavailable", assertThrows(HtmlArtifactException.class,
                () -> save(service(directory), "run", "call", "x")).reasonCode());
        assertThrows(HtmlArtifactException.class, () -> service(directory).read("1", "session", "0".repeat(32)));
    }
    @Test void rejectsSymbolicLinkWhenPlatformPermitsCreation() throws Exception {
        Path outside = Files.createTempDirectory(root, "outside");
        try { Files.createSymbolicLink(root.resolve("1"), outside); }
        catch (java.io.IOException | UnsupportedOperationException | SecurityException error) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "当前用户无法创建符号链接");
        }
        assertEquals("storage_unavailable", assertThrows(HtmlArtifactException.class,
                () -> save(service(directory()), "run", "call", "x")).reasonCode());
    }
}
