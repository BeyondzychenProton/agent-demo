package com.beyondzy.demo.service.chat.impl;

import com.beyondzy.demo.config.chat.ChatFileSettings;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.service.chat.ChatFileService.Scope;
import com.beyondzy.demo.support.ChatFileFixture;
import java.nio.file.*;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static com.beyondzy.demo.support.ChatFileFixture.workbook;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class LocalChatFilesTest {
    @TempDir Path root;
    private static final long DAY = Duration.ofDays(1).toMillis();

    @Test void versionsAuthorizationAndExpiry() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            var s = f.scope;
            var files = f.files;
            var input = files.stage(s, "明细.xlsx", workbook(10));
            assertNull(f.db.agentSessions.findUserId("session-chat", "thread"));
            assertThrows(SessionNotFoundException.class, () -> files.list(s));
            f.register();
            var run = files.acquire(s);
            assertThrows(SessionNotFoundException.class, () -> files.deliver(run, "t", "结果.xlsx", workbook(1), false));
            files.publishInputs(run, "t", List.of(input.file_id()));
            byte[] original = workbook(1);
            var first = files.deliver(run, "t", "结果.xlsx", original, false);
            var another = files.deliver(run, "t", "另一份.xlsx", original, false);
            assertEquals(2, files.list(s).size());
            assertNotEquals(first.file_id(), another.file_id());
            assertThrows(SessionNotFoundException.class, () -> files.download(s, input.file_id()));
            assertThrows(SessionNotFoundException.class, () -> files.download(new Scope(2, "thread"), first.file_id()));
            f.db.agentSessions.register(1, "session-chat", "other");
            assertThrows(SessionNotFoundException.class, () -> files.download(new Scope(1, "other"), first.file_id()));
            assertThrows(IllegalStateException.class, () -> files.deliver(run, "t", first.name(), workbook(2), false));
            assertThrows(IllegalArgumentException.class, () -> files.deliver(run, "t", first.name(), original, true));
            files.release(run);
            assertThrows(SessionNotFoundException.class, () -> files.deliver(run, "t", first.name(), original, false));
            var reopened = f.reopen();
            when(f.clock.millis()).thenReturn(f.now + DAY);
            var retry = reopened.acquire(s);
            reopened.publishInputs(retry, "t", List.of(input.file_id()));
            assertEquals(first, reopened.deliver(retry, "t", first.name(), original, false));
            reopened.release(retry);
            var next = reopened.acquire(s);
            reopened.publishInputs(next, "next", List.of());
            var second = reopened.deliver(next, "next", first.name(), workbook(2), false);
            assertNotEquals(first.file_id(), second.file_id());
            assertArrayEquals(original, reopened.download(s, first.file_id()).bytes());
            when(f.clock.millis()).thenReturn(f.now + 7 * DAY);
            reopened.cleanup(s, Set.of());
            var oldPath = next.files().resolve(first.file_id() + ".xlsx");
            assertTrue(Files.exists(oldPath));
            assertThrows(SessionNotFoundException.class, () -> reopened.download(s, first.file_id()));
            reopened.release(next);
            reopened.cleanup(s, Set.of());
            assertFalse(Files.exists(oldPath));
            assertEquals(List.of(second), reopened.list(s));
            var activeUser = f.users.findById(1);
            when(f.users.findById(1)).thenReturn(null);
            assertThrows(SessionNotFoundException.class, () -> reopened.download(s, second.file_id()));
            when(f.users.findById(1)).thenReturn(activeUser);
            f.db.agentSessions.hide(1, "session-chat", "thread");
            assertThrows(SessionNotFoundException.class, () -> reopened.list(s));
            assertThrows(SessionNotFoundException.class, () -> reopened.download(s, second.file_id()));
        }
    }

    @Test void interruptedBatchResumesOnlyOriginalTurnAndQuarantinesOrphans() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            f.register();
            var files = f.files;
            var s = f.scope;
            var a = files.stage(s, "表.xlsx", workbook(1));
            var b = files.stage(s, "表.xlsx", workbook(2));
            var ids = List.of(a.file_id(), b.file_id());
            var run = files.acquire(s);
            files.publishInputs(run, "first", ids);
            Path staged = root.resolve("1/thread/staging/" + b.file_id() + ".xlsx");
            Files.move(run.files().resolve(b.file_id() + ".xlsx"), staged);
            Path orphan = Files.writeString(run.files().resolve("orphan.xlsx"), "orphan");
            var recovered = f.reopen();
            var lease = recovered.acquire(s);
            assertFalse(Files.exists(orphan));
            assertThrows(SessionNotFoundException.class, () -> recovered.publishInputs(lease, "next", ids));
            assertEquals(ids, recovered.publishInputs(lease, "first", ids).stream().map(i -> i.id()).toList());
            var result = recovered.deliver(lease, "first", "成品.xlsx", workbook(3), false);
            Path entity = lease.files().resolve(result.file_id() + ".xlsx");
            Files.writeString(entity, "damaged");
            assertTrue(recovered.list(s).isEmpty());
            assertThrows(SessionNotFoundException.class, () -> recovered.download(s, result.file_id()));
            recovered.release(lease);
            var after = recovered.acquire(s);
            assertFalse(Files.exists(entity));
            Files.delete(after.files().resolve(b.file_id() + ".xlsx"));
            assertThrows(SessionNotFoundException.class, () -> recovered.publishInputs(after, "first", ids));
            assertThrows(SessionNotFoundException.class, () -> recovered.deliver(after, "first", "失败.xlsx", workbook(1), false));
        }
    }

    @Test void stagingExpiryRejectedAndQueueProtection() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            var s = f.scope;
            var files = f.files;
            String queued = files.stage(s, "表.xlsx", workbook(1)).file_id();
            String rejected = files.stage(s, "表.xlsx", workbook(2)).file_id();
            f.register();
            files.validateBatch(s, List.of(rejected), Set.of(queued));
            assertThrows(IllegalStateException.class, () -> files.validateBatch(s, List.of(queued), Set.of(queued)));
            when(f.clock.millis()).thenReturn(f.now + DAY);
            files.cleanup(s, Set.of(queued));
            assertFalse(Files.exists(root.resolve("1/thread/staging/" + rejected + ".xlsx")));
            var run = files.acquire(s);
            assertEquals(1, files.publishInputs(run, "turn", List.of(queued)).size());
            files.release(run);
            when(f.clock.millis()).thenReturn(f.now + 7 * DAY);
            var expired = files.acquire(s);
            assertThrows(IllegalArgumentException.class, () -> files.publishInputs(expired, "turn", List.of(queued)));
        }
    }

    @Test void formatLimitsAndDuplicateInput() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            var s = f.scope;
            var bytes = workbook(1);
            for (String name : List.of("../foo.xlsx", "foo.xlsm", "foo.xlsx\n", "foo:bar.xlsx"))
                assertThrows(IllegalArgumentException.class, () -> f.files.stage(s, name, bytes));
            assertThrows(IllegalArgumentException.class, () -> f.files.stage(s, "表.xlsx", new byte[]{1}));
            assertThrows(IllegalArgumentException.class, () -> f.files.stage(s, "表.xlsx", new byte[10485761]));
            var settings = new ChatFileSettings(true, true, f.root, "");
            var constrained = new LocalChatFiles(settings, f.db.agentSessions, f.users, f.clock,
                    new LocalChatFiles.Limits(1, 100000, 0, 10, 100));
            assertThrows(IllegalArgumentException.class, () -> constrained.stage(s, "表.xlsx", bytes));
            String id = f.files.stage(s, "表.xlsx", bytes).file_id();
            assertThrows(IllegalStateException.class, () -> constrained.stage(s, "表.xlsx", bytes));
            assertThrows(IllegalArgumentException.class, () -> f.files.validateBatch(s, List.of(id, id), Set.of()));
            assertThrows(IllegalArgumentException.class, () -> f.files.validateBatch(s, java.util.Collections.nCopies(6, id), Set.of()));
        }
    }
}
