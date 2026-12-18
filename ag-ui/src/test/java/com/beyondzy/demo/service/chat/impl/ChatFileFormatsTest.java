package com.beyondzy.demo.service.chat.impl;

import com.beyondzy.demo.config.chat.*;
import com.beyondzy.demo.support.ChatFileFixture;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ChatFileFormatsTest {
    @TempDir Path root;

    @Test void singleSwitchAndDowngradeDoNotChangePublishedBytes() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            f.register();
            var csv = new LocalChatFiles(new ChatFileSettings(true, true, f.root, ""), f.db.agentSessions,
                    f.users, f.clock, new LocalChatFiles.Limits(20, 30_000_000, 0, 20_000_000, 100),
                    new ChatFileFormats(Set.of("xlsx", "csv")));
            var bytes = "\ufeff部门,金额\r\n\"销\n售\",100\r\n".getBytes(UTF_8);
            assertThrows(IllegalArgumentException.class, () -> f.files.stage(f.scope, "表.csv", bytes));
            for (String name : List.of("表.md", "表.docx", "表.xlsm", "表.html", "表.pdf", "表.txt"))
                assertThrows(IllegalArgumentException.class, () -> csv.stage(f.scope, name, bytes));
            for (byte[] bad : List.of(new byte[]{(byte) 0xff}, "A,B\n\"x".getBytes(UTF_8),
                    "a,b\n1,2,3".getBytes(UTF_8), ChatFileFixture.workbook(1)))
                assertThrows(IllegalArgumentException.class, () -> csv.stage(f.scope, "表.csv", bad));
            String id = csv.stage(f.scope, "表.CSV", bytes).file_id();
            var run = csv.acquire(f.scope);
            var input = csv.publishInputs(run, "turn", List.of(id)).getFirst();
            assertEquals("files/" + id + ".csv", input.relativePath());
            String result = csv.deliver(run, "turn", "结果.csv", bytes, false).file_id();
            csv.release(run);
            var restricted = f.files.acquire(f.scope);
            try (var paths = Files.list(restricted.files())) { assertEquals(0, paths.count()); }
            assertTrue(f.files.list(f.scope).isEmpty());
            f.files.release(restricted);
            var next = csv.acquire(f.scope);
            assertArrayEquals(bytes, Files.readAllBytes(next.files().resolve(id + ".csv")));
            assertArrayEquals(bytes, csv.download(f.scope, result).bytes());
            csv.release(next);
        }
    }

    @Test void skillsRequireBothFormatAndExactReviewedVersion() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            var settings = new ChatFileSettings(true, true, root, "test@sha256:" + "a".repeat(64));
            var files = new LocalChatFiles(settings, f.db.agentSessions, f.users, f.clock,
                    new LocalChatFiles.Limits(20, 30_000_000, 0, 20_000_000, 100),
                    new ChatFileFormats(Set.of("xlsx", "docx", "pdf")));
            for (String name : List.of("spreadsheet", "document", "pdf")) {
                Map<String, Object> metadata = Map.of("name", name, "description", "测试", "chat_bound_version", 3);
                var reviewed = new io.agentscope.core.skill.AgentSkill(metadata, "说明", Map.of(), "test");
                var hashes = Map.of(name, com.beyondzy.demo.config.skill.VersionedSkillRepository.fingerprint(reviewed));
                var approved = new OfficeSandboxFactory(settings, files, f.db.agentSessions, f.users, hashes);
                assertTrue(approved.approved(reviewed));
                assertFalse(approved.approved(new io.agentscope.core.skill.AgentSkill(metadata, "内容已变", Map.of(), "test")));
                assertFalse(approved.approved(new io.agentscope.core.skill.AgentSkill(metadata, "说明", Map.of("extra", "脚本"), "test")));
                assertEquals(name.equals("spreadsheet"),
                        new OfficeSandboxFactory(settings, f.files, f.db.agentSessions, f.users, hashes).approved(reviewed));
            }
        }
    }

    @Test void inputAndOutputAllowListsAreIndependent() {
        var formats = new ChatFileFormats(Set.of("xlsx", "csv", "docx", "pdf", "txt", "md", "html"));
        assertThrows(IllegalArgumentException.class, () -> formats.require("内容.html", false));
        assertThrows(IllegalArgumentException.class, () -> formats.require("内容.pdf", true));
        assertEquals("pdf", formats.require("文档.PDF", false));
        assertEquals("html", formats.require("附件.html", true));
    }
}
