package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.service.chat.ChatFileService.Scope;
import com.beyondzy.demo.support.ChatFileFixture;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.sandbox.*;
import io.agentscope.harness.agent.sandbox.impl.docker.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "OFFICE_TEST_IMAGE", matches = ".+@sha256:[a-f0-9]{64}")
class OfficeDockerTest {
    @TempDir Path root;

    private record Bound(RuntimeContext ctx, OfficeContainer box, SandboxAcquireResult result) implements AutoCloseable {
        @Override public void close() {
            if (result.beginRelease()) {
                try { box.shutdown(); } finally { result.getLease().close(); }
            }
        }
    }

    private Bound open(OfficeSandboxFactory office, String user, String session, String saved) throws Exception {
        var ctx = office.bind(user, session);
        var sandbox = ctx.get(SandboxContext.class);
        var client = (BoundedSandboxClient) sandbox.getClient();
        var lease = office.spec().getExecutionGuard().tryEnter(
                SandboxIsolationKey.resolve(IsolationScope.SESSION, ctx, "session-chat").orElseThrow());
        OfficeContainer box = null;
        try {
            box = (OfficeContainer) (saved == null
                    ? client.create(sandbox.getWorkspaceSpec(), sandbox.getSnapshotSpec(),
                        (DockerSandboxClientOptions) sandbox.getClientOptions())
                    : client.resume(client.deserializeState(saved, sandbox.getSnapshotSpec())));
            box.start();
            var result = SandboxAcquireResult.selfManaged(box, lease);
            ctx.put(SandboxAcquireResult.class, result);
            return new Bound(ctx, box, result);
        } catch (Exception error) {
            if (box != null) box.shutdown();
            lease.close();
            throw error;
        }
    }

    @Test void boundedCreateAndResume() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            f.register();
            var office = factory(f);
            String saved = null;
            String previous = null;
            for (int branch = 0; branch < 2; branch++) {
                try (var bound = open(office, "1", "thread", saved)) {
                    var box = bound.box();
                    assertNotEquals(previous, box.getState().getContainerId());
                    previous = box.getState().getContainerId();
                    var ctx = bound.ctx();
                    saved = ctx.get(SandboxContext.class).getClient().serializeState(box.getState());
                    assertTrue(box.exec(ctx, "truncate -s 10485760 outputs/a.xlsx && ln -s a.xlsx outputs/s.xlsx && mkfifo outputs/f.xlsx", 10).ok());
                    assertThrows(IllegalStateException.class, () -> box.downloadFile("outputs/a.xlsx"));
                    assertEquals(10485760, office.download(ctx, "outputs/a.xlsx").length);
                    assertTrue(box.exec(ctx, "truncate -s 10485761 outputs/a.xlsx", 10).ok());
                    for (String path : List.of("outputs/a.xlsx", "outputs/s.xlsx", "outputs/f.xlsx",
                            "outputs/../files/a.xlsx", "/workspace/outputs/a.xlsx", "work/a.xlsx")) {
                        assertTrue(box.supportsFileTransfer(path));
                        assertThrows(IllegalStateException.class, () -> office.download(ctx, path));
                    }
                    assertTrue(f.files.list(f.scope).isEmpty());
                }
                office.requireVacant(f.scope);
            }
            var ctx = office.bind("1", "thread");
            var sandbox = ctx.get(SandboxContext.class);
            var client = (BoundedSandboxClient) sandbox.getClient();
            try (var lease = office.spec().getExecutionGuard().tryEnter(
                    SandboxIsolationKey.resolve(IsolationScope.SESSION, ctx, "session-chat").orElseThrow())) {
                String wrong = saved.replace("thread", "foreign");
                assertThrows(IllegalStateException.class, () -> client.deserializeState(wrong, sandbox.getSnapshotSpec()));
                assertThrows(IllegalStateException.class, () -> client.create(sandbox.getWorkspaceSpec(),
                        sandbox.getSnapshotSpec(), (DockerSandboxClientOptions) sandbox.getClientOptions()));
            }
        }
    }

    @Test void simultaneousBindingsAndRejectedFallback() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            f.register();
            var office = factory(f);
            for (long user : List.of(1L, 2L)) {
                String other = "other-" + user;
                f.db.agentSessions.register(user, "session-chat", other);
                try (var a = open(office, "1", "thread", null);
                     var b = open(office, Long.toString(user), other, null)) {
                    Files.writeString(a.box().run.files().resolve("same.xlsx"), "first");
                    Files.writeString(b.box().run.files().resolve("same.xlsx"), "second");
                    assertEquals("first", a.box().exec(a.ctx(), "cat files/same.xlsx", 10).stdout());
                    assertEquals("second", b.box().exec(b.ctx(), "cat files/same.xlsx", 10).stdout());
                    assertFalse(a.box().exec(a.ctx(), "echo bad > files/same.xlsx", 10).ok());
                    assertTrue(b.box().exec(b.ctx(), "touch work/test outputs/test && test ! -e staging && test ! -e metadata", 10).ok());
                    a.ctx().put(SandboxAcquireResult.class, null);
                    assertThrows(SandboxException.ExecException.class, () -> b.box().exec(a.ctx(), "pwd", 10));
                    a.ctx().put(SandboxAcquireResult.class, a.result());
                    a.close();
                    assertThrows(IllegalStateException.class, () -> office.require(a.ctx()));
                }
                office.requireVacant(f.scope);
                office.requireVacant(new Scope(user, other));
            }
        }
    }

    @Test void timeoutAndRevokedUserStopContainer() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            f.register();
            var office = factory(f);
            try (var bound = open(office, "1", "thread", null)) {
                assertThrows(IllegalStateException.class, () -> factory(f).requireVacant(f.scope));
                assertThrows(SandboxException.ExecException.class, () -> bound.box().exec(bound.ctx(), "sleep 5", 1));
                assertFalse(bound.box().isRunning());
            }
            office.requireVacant(f.scope);
            try (var bound = open(office, "1", "thread", null)) {
                org.mockito.Mockito.when(f.users.findById(1L)).thenReturn(null);
                assertThrows(SandboxException.ExecException.class, () -> bound.box().exec(bound.ctx(), "pwd", 1));
                assertFalse(bound.box().isRunning());
            }
            office.requireVacant(f.scope);
        }
    }

    @Test void expandedFormatsUseSameBoundedDeliveryAndReopen() throws Exception {
        try (var f = new ChatFileFixture(root)) {
            f.register();
            String image = System.getenv("OFFICE_TEST_IMAGE");
            var settings = new ChatFileSettings(true, true, f.root, image);
            var files = new com.beyondzy.demo.service.chat.impl.LocalChatFiles(settings, f.db.agentSessions, f.users,
                    f.clock, new com.beyondzy.demo.service.chat.impl.LocalChatFiles.Limits(25, 30_000_000, 0, 20_000_000, 100),
                    new ChatFileFormats(Set.of("xlsx", "csv", "docx", "pdf", "txt", "md", "html")));
            var office = new OfficeSandboxFactory(settings, files, f.db.agentSessions, f.users);
            var target = new com.beyondzy.demo.service.chat.impl.LocalArtifactDeliveryTarget(office, files);
            var inputs = new ArrayList<String>();
            String generator = """
                    python3 - <<'PY'
                    import docx,matplotlib.pyplot as plt,pypdf
                    d=docx.Document()
                    d.add_paragraph('保留')
                    d.add_paragraph('待改')
                    d.add_table(1,1).cell(0,0).text='单元格'
                    d.save('outputs/original.docx')
                    plt.rcParams['pdf.fonttype']=42
                    plt.text(0.4,0.5,'page-one')
                    plt.savefig('work/sample.pdf')
                    w=pypdf.PdfWriter(clone_from='work/sample.pdf')
                    w.add_blank_page(100,100)
                    w.write('outputs/source.pdf')
                    w.encrypt('test')
                    w.write('outputs/locked.pdf')
                    PY
                    """;
            // 夹具通过未挂载的独立进程输出合成材料。测试服务仍走标准上传入口。
            byte[] data = OfficeDocker.run((generator + "tar cf - -C outputs original.docx source.pdf locked.pdf\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8), 45, 1_000_000,
                    "run", "--rm", "--pull=never", "--network=none", "--read-only", "--user=10001:10001",
                    "--cap-drop=ALL", "--security-opt=no-new-privileges", "--pids-limit=128", "--cpus=1",
                    "--memory=2g", "--memory-swap=2g", "--tmpfs", "/tmp:rw,size=128m",
                    "--tmpfs", "/workspace/work:rw,size=256m,uid=10001,gid=10001",
                    "--tmpfs", "/workspace/outputs:rw,size=128m,uid=10001,gid=10001", "-i", image, "sh", "-s").checked();
            try (var stream = new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
                    new java.io.ByteArrayInputStream(data))) {
                for (var entry = stream.getNextEntry(); entry != null; entry = stream.getNextEntry()) {
                    var bytes = stream.readNBytes((int) entry.getSize());
                    if (entry.getName().equals("locked.pdf")) {
                        var error = assertThrows(IllegalArgumentException.class, () -> files.stage(f.scope, "锁定.pdf", bytes));
                        assertEquals("ENCRYPTED_PDF", error.getMessage());
                    } else inputs.add(files.stage(f.scope, entry.getName(), bytes).file_id());
                }
            }
            for (String csv : List.of("部门,金额\n销售,100\n", "部门,金额\n销售,50\n研发,-20\n"))
                inputs.add(files.stage(f.scope, "明细.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)).file_id());
            byte[] text = "中文\r\n第二行\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            inputs.add(files.stage(f.scope, "原文.txt", text).file_id());
            assertThrows(IllegalArgumentException.class, () -> files.stage(f.scope, "伪装.docx", ChatFileFixture.workbook(1)));
            try (var bound = open(office, "1", "thread", null)) {
                var ctx = bound.ctx();
                ctx.put(io.agentscope.core.session.SessionRecorder.TURN_ID_KEY, "turn");
                files.publishInputs(bound.box().run, "turn", inputs);
                String command = """
                        python3 - <<'PY'
                        import docx,pypdf,csv
                        from pathlib import Path
                        rows=[]
                        for p in Path('files').glob('*.csv'):
                            with p.open() as f: rows.extend(csv.DictReader(f))
                        assert len(rows)==3 and sum(int(r['金额']) for r in rows)==130
                        with open('outputs/total.csv','w') as f: f.write('笔数,合计\\n3,130\\n')
                        d=docx.Document(next(Path('files').glob('*.docx')))
                        d.paragraphs[1].text='已改'
                        d.save('outputs/edited.docx')
                        d=docx.Document('outputs/edited.docx')
                        assert [p.text for p in d.paragraphs]==['保留','已改'] and d.tables[0].cell(0,0).text=='单元格'
                        pdf=pypdf.PdfReader(next(Path('files').glob('*.pdf')))
                        d=docx.Document()
                        for i,p in enumerate(pdf.pages,1):
                            d.add_paragraph(str(i)+': '+(p.extract_text().strip() or '未提取，无文字层'))
                        d.save('outputs/pages.docx')
                        pages=docx.Document('outputs/pages.docx').paragraphs
                        assert len(pages)==2 and pages[0].text.startswith('1: ') and 'page-one' in pages[0].text
                        assert pages[1].text=='2: 未提取，无文字层'
                        for suffix in ['txt','md']:
                            Path('outputs/result.'+suffix).write_bytes(next(Path('files').glob('*.txt')).read_bytes())
                        Path('outputs/result.html').write_text('<html><body>下载附件</body></html>')
                        print('verified')
                        PY
                        """;
                var result = bound.box().exec(ctx, command, 45);
                assertTrue(result.ok() && result.stdout().contains("verified"), result.stderr());
                for (String name : List.of("total.csv", "edited.docx", "pages.docx", "result.txt", "result.md", "result.html"))
                    target.deliverArtifact(ctx, "outputs/" + name, name, null, false);
                target.deliverArtifact(ctx, "outputs/result.html", "伪装.md", null, false);
                target.deliverArtifact(ctx, "outputs/total.csv", "覆盖.csv", null, true);
                var saved = files.list(f.scope);
                assertEquals(6, saved.size());
                for (var item : saved) {
                    var content = files.download(f.scope, item.file_id()).bytes();
                    if (item.name().matches("result\\.(md|txt)")) assertArrayEquals(text, content);
                    if (item.name().endsWith(".csv")) assertEquals("笔数,合计\n3,130\n", new String(content, java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            office.requireVacant(f.scope);
        }
    }

    private static OfficeSandboxFactory factory(ChatFileFixture f) {
        return new OfficeSandboxFactory(new ChatFileSettings(true, true, f.root, System.getenv("OFFICE_TEST_IMAGE")),
                f.files, f.db.agentSessions, f.users);
    }
}
