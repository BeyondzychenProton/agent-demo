package com.beyondzy.demo.session;

import com.beyondzy.demo.config.chat.*;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.support.*;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionKey;
import io.agentscope.core.session.SessionViews;
import io.agentscope.core.util.JsonUtils;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import io.agentscope.harness.agent.memory.compaction.ConversationCompactor;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

import static org.junit.jupiter.api.Assertions.*;

/** 真实 SDK、用户日志、Docker、Python 与文件服务。模型只按脚本发工具调用。 */
@EnabledIfEnvironmentVariable(named = "OFFICE_TEST_IMAGE", matches = ".+@sha256:[a-f0-9]{64}")
public class OfficeExcelIntegrationTest {
    @TempDir Path root;
    private static final String FIRST = """
            import openpyxl as x
            from openpyxl.chart import BarChart,Reference
            sums={}
            for path in INPUTS:
                with open(path,'rb') as f:
                    rows=list(x.load_workbook(f).active.values)
                    print('OPENED',f.name,len(rows)-1)
                    assert rows[0]==('部门','金额')
                    for k,v in rows[1:]: sums[k]=sums.get(k,0)+v
            w=x.Workbook()
            s=w.active
            s.append(['部门','金额'])
            for k,v in sums.items(): s.append([k,v])
            s.append(['合计',sum(sums.values())])
            chart=BarChart()
            chart.add_data(Reference(s,min_col=2,min_row=2,max_row=3))
            chart.set_categories(Reference(s,min_col=1,min_row=2,max_row=3))
            s.add_chart(chart,'E2')
            """;
    private static final String SECOND = """
            import openpyxl as x
            with open(INPUTS[0],'rb') as f:
                w=x.load_workbook(f)
                print('OPENED',f.name)
            s=w.active
            assert s.max_column==2
            s['C1']='占比'
            for i in (2,3):
                cell=s.cell(i,3,s.cell(i,2).value/s['B4'].value)
                cell.number_format='0.00%'
            """;
    private static final String THIRD = """
            import openpyxl as x
            from collections import Counter
            counts=Counter()
            for path in INPUTS:
                with open(path,'rb') as f:
                    rows=list(x.load_workbook(f).active.values)
                    print('OPENED',f.name)
                    counts.update(k for k,v in rows[1:])
            w=x.Workbook()
            s=w.active
            s.append(['部门','笔数'])
            for k,v in reversed(counts.items()): s.append([k,v])
            """;
    private static final String FOURTH = """
            import openpyxl as x
            with open(INPUTS[0],'rb') as f:
                w=x.load_workbook(f)
                print('OPENED',f.name)
            with open(INPUTS[1],'rb') as f:
                counts=dict(list(x.load_workbook(f).active.values)[1:])
                print('OPENED',f.name)
            s=w.active
            s['D1']='笔数'
            for i in (2,3): s.cell(i,4,counts[s.cell(i,1).value])
            """;
    private static final String VERIFY = """
            target='outputs/result.xlsx'
            w.save(target)
            check=x.load_workbook(target).active
            if check['B1'].value=='笔数':
                assert list(check.values)[1:]==[('研发部',2),('销售部',3)]
            else:
                assert [check.cell(i,2).value for i in (2,3,4)]==[300,60,360]
                assert len(check._charts)==1
                if check.max_column==4: assert [check.cell(i,4).value for i in (2,3)]==[3,2]
            print('REOPENED',check.max_column)
            """;

    private record Call(String name, Map<String,Object> args) {}
    private static final class Script implements Model {
        final List<Call> calls = new ArrayList<>();
        final List<String> observations = new ArrayList<>();
        final List<String> contexts = new ArrayList<>();
        volatile int step;
        Script(List<String> ids, int round) {
            if (round == 1) {
                calls.add(new Call("list_files", Map.of("path", "files")));
                calls.add(new Call("glob_files", Map.of("path", "files", "pattern", "*.xlsx")));
                calls.add(new Call("write_file", Map.of("path", "work/sample.txt", "content", "before")));
                calls.add(new Call("edit_file", Map.of("path", "work/sample.txt", "old_string", "before", "new_string", "after")));
                calls.add(new Call("read_file", Map.of("path", "work/sample.txt")));
                calls.add(new Call("grep_files", Map.of("path", "work", "pattern", "after")));
                calls.add(new Call("execute", Map.of("working_directory", "work", "command", "cat sample.txt")));
            }
            String paths = JsonUtils.getJsonCodec().toJson(ids.stream().map(id -> "files/" + id + ".xlsx").toList());
            calls.add(new Call("execute", Map.of("command", "python3 - <<'PY'\n"
                    + List.of(FIRST, SECOND, THIRD, FOURTH).get(round - 1).replace("INPUTS", paths) + VERIFY + "PY")));
            calls.add(new Call("deliver_artifact", Map.of("filePath", "outputs/result.xlsx", "fileName", "汇总.xlsx")));
        }

        @Override public String getModelName() { return "local-script"; }
        @Override public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            String title = ChatTestDatabase.titleInput(messages, tools);
            ContentBlock block;
            if (title != null) block = TextBlock.builder().text(title).build();
            else {
                contexts.add(messages.stream().map(Msg::getTextContent).reduce("", String::concat));
                var results = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream()).toList();
                if (step > 0 && !results.isEmpty()) {
                    var last = results.getLast();
                    observations.add(last.getName() + " " + last.getState() + " " + ContentValues.resultText(last));
                }
                if (step == calls.size()) block = TextBlock.builder().text("已核验").build();
                else {
                    Call call = calls.get(step++);
                    block = ToolUseBlock.builder().id(UUID.randomUUID().toString()).name(call.name())
                            .input(call.args()).content(JsonUtils.getJsonCodec().toJson(call.args())).build();
                }
            }
            return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
                    .finishReason(block instanceof ToolUseBlock ? "tool_calls" : "stop").build());
        }
    }

    /** 仅供独立桌面夹具，首轮从实际注入的引用、后续从交付回执读取目标。 */
    public static Model desktopModel() {
        return new Model() {
            private final List<String> inputs = new ArrayList<>();
            private final List<String> outputs = new ArrayList<>();
            private Script current;

            public String getModelName() { return "desktop-script"; }

            @Override public synchronized Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                String title = ChatTestDatabase.titleInput(messages, tools);
                if (title != null) return Flux.just(ChatResponse.builder().id("title")
                        .content(List.of(TextBlock.builder().text(title).build())).finishReason("stop").build());
                if (current == null) {
                    int round = outputs.size() + 1;
                    if (round == 1) {
                        var refs = java.util.regex.Pattern.compile("files/([0-9a-f-]{36})\\.xlsx")
                                .matcher(messages.stream().map(Msg::getTextContent).reduce("", String::concat));
                        while (refs.find()) inputs.add(refs.group(1));
                        assertEquals(2, inputs.size());
                    }
                    current = new Script(switch (round) {
                        case 1, 3 -> inputs;
                        case 2 -> List.of(outputs.getFirst());
                        case 4 -> List.of(outputs.get(1), outputs.get(2));
                        default -> throw new IllegalStateException("仅用于单会话四轮测试");
                    }, round);
                }
                boolean finished = current.step == current.calls.size();
                var response = current.stream(messages, tools, options);
                if (finished) {
                    String receipt = current.observations.getLast();
                    var id = java.util.regex.Pattern.compile("files/([0-9a-f-]{36})\\.xlsx").matcher(receipt);
                    if (!id.find()) throw new IllegalStateException("交付回执没有版本");
                    outputs.add(id.group(1));
                    current = null;
                }
                return response;
            }
        };
    }

    private String round(ChatFileFixture f, List<String> ids, int round) throws Exception {
        boolean first = round == 1;
        var office = new OfficeSandboxFactory(new ChatFileSettings(true, true, f.root, System.getenv("OFFICE_TEST_IMAGE")),
                f.files, f.db.agentSessions, f.users);
        var model = new Script(ids, round);
        String key = "round" + round;
        String message = List.of("两份表按部门汇总，给我带柱状图的 Excel。", "给刚才的报告加一列占比。",
                "回到最初两份表，统计每个部门有几条记录，部门逆序。", "把占比和记录数合成一张表。").get(round - 1);
        try (var sessions = new ChatSessions(root.resolve("logs"), model, null, "1", f.db.display, f.db.readModels,
                f.db.agentSessions, List.of(), null, f.users, null, null, 100, ChatTestDatabase.openUiPolicy(),
                HtmlUiPolicy.disabled(), null, f.files, office)) {
            var api = org.springframework.test.web.reactive.server.WebTestClient.bindToController(
                    new com.beyondzy.demo.web.chat.OpenUiCapabilitiesController(sessions),
                    new com.beyondzy.demo.web.readmodel.ReadModelController(sessions),
                    new com.beyondzy.demo.web.chat.ChatFileController(f.files))
                    .webFilter((e, chain) -> chain.filter(e).contextWrite(ChatTestDatabase.security())).build();
            if (first) {
                var pc = api.get().uri("/api/chat/ui-capabilities?channel=web-pc").exchange().expectStatus().isOk()
                        .expectBody(Map.class).returnResult().getResponseBody();
                assertEquals(Map.of("uploadEnabled", true, "downloadEnabled", true), pc.get("files"));
                var h5 = api.get().uri("/api/chat/ui-capabilities?channel=web-h5").exchange().expectStatus().isOk()
                        .expectBody(Map.class).returnResult().getResponseBody();
                assertFalse(h5.containsKey("files"));
                var response = api.get().uri("/api/v2/threads/thread/view").exchange().expectStatus().isOk()
                        .expectBody(String.class).returnResult().getResponseBody();
                var view = JsonUtils.getJsonCodec().fromJson(response, Map.class);
                assertEquals(true, view.get("unregistered"));
                assertEquals(List.of(), ((Map<?, ?>) view.get("page")).get("items"));
                assertNull(f.db.agentSessions.findUserId("session-chat", "thread"));
            }
            var submitted = UserContext.call("1", () -> sessions.submit("thread", key, message, null,
                    null, null, null, null, first ? ids : List.of()));
            var task = sessions.session("thread").await(submitted).block(java.time.Duration.ofSeconds(110));
            assertEquals("completed", task.status(), () -> "step=" + model.step + ", " + task.error());
            assertEquals(model.calls.size(), model.observations.size());
            for (String observation : model.observations)
                assertFalse(observation.contains(" ERROR ") || observation.contains("Error:"), observation::toString);
            String execution = model.observations.get(model.observations.size() - 2);
            assertTrue(execution.contains("REOPENED " + List.of(2, 3, 2, 4).get(round - 1)), execution);
            for (String id : ids) assertTrue(execution.contains("OPENED files/" + id + ".xlsx"), execution);
            if (first) {
                assertTrue(model.observations.get(6).contains("after"));
                for (String id : ids) {
                    String marker = id + " · ";
                    String prompt = model.contexts.getFirst();
                    assertTrue(prompt.contains(marker));
                    assertEquals(prompt.indexOf(marker), prompt.lastIndexOf(marker));
                }
            }
            assertEquals(message, FileInbox.read(sessions.log("thread")).commands().getLast().messages().getFirst().getTextContent());
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (true) {
                try { office.requireVacant(f.scope); break; }
                catch (IllegalStateException e) { if (System.nanoTime() > until) throw e; Thread.sleep(100); }
            }
            var exposed = new com.beyondzy.demo.readmodel.HtmlArtifactExposure().copy(sessions.snapshot("thread"));
            var shared = sessions.shareSnapshot("thread");
            assertEquals(round * 2, shared.messages().size());
            for (var view : List.of(exposed, shared)) {
                String json = JsonUtils.getJsonCodec().toJson(view);
                assertFalse(json.contains("openpyxl") || json.contains("OPENED files") || json.contains(FileInbox.KEY));
            }
            String id = f.files.list(f.scope).stream().filter(item -> item.turn_id().equals(task.turnId()))
                    .findFirst().orElseThrow().file_id();
            api.get().uri("/api/sessions/thread/files").exchange().expectStatus().isOk()
                    .expectBodyList(Map.class).hasSize(round);
            byte[] body = api.get().uri("/api/sessions/thread/files/" + id).exchange().expectStatus().isOk()
                    .expectBody().returnResult().getResponseBody();
            assertArrayEquals(f.files.download(f.scope, id).bytes(), body);
            return id;
        }
    }

    private static String xml(byte[] bytes, String path) throws Exception {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry())
                if (entry.getName().equals(path)) return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
        }
        throw new AssertionError(path);
    }

    public static void main(String[] args) throws Exception {
        var test = new OfficeExcelIntegrationTest();
        test.root = Path.of(args[0]);
        System.setProperty("agentscope.state.home", test.root.resolve("state").toString());
        try (var f = new ChatFileFixture(test.root.resolve("files"))) {
            int round = Integer.parseInt(args[1]);
            if (round > 1) {
                f.register(); // 每个进程是独立 H2，只重建同一条归属登记。
                assertEquals(round - 1, f.files.list(f.scope).size());
            }
            String result = test.round(f, Arrays.asList(args).subList(2, args.length), round);
            Files.writeString(test.root.resolve("result.id"), result);
        }
    }

    private String fork(int round, String... ids) throws Exception {
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path args = Files.writeString(root.resolve("java.args"), "-cp\n\"" + cp.replace('\\', '/') + "\"\n");
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "@" + args, getClass().getName(), root.toString(), Integer.toString(round)));
        command.addAll(List.of(ids));
        var output = root.resolve("script.log");
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(150, TimeUnit.SECONDS));
            if (process.exitValue() != 0)
                fail(Files.readAllLines(output).stream().filter(line -> line.contains("Exception in thread")
                        || line.contains("OfficeExcelIntegrationTest.java")).limit(6).toList().toString());
            return Files.readString(root.resolve("result.id"));
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    @Test void fourRoundsAcrossReopen() throws Exception {
        String old = System.getProperty("agentscope.state.home");
        System.setProperty("agentscope.state.home", root.resolve("state").toString());
        try (var f = new ChatFileFixture(Files.createDirectory(root.resolve("files")))) {
            byte[] one = ChatFileFixture.departmentSheet(100, 150, 80);
            byte[] two = ChatFileFixture.departmentSheet(50, -20);
            var a = f.files.stage(f.scope, "部门明细.xlsx", one);
            var b = f.files.stage(f.scope, "部门明细.xlsx", two);
            String first = fork(1, a.file_id(), b.file_id());
            f.register();
            var saved = f.reopen().download(f.scope, first).bytes();
            String second = fork(2, first);
            assertNotEquals(first, second);
            assertArrayEquals(saved, f.files.download(f.scope, first).bytes());
            var updated = f.files.download(f.scope, second).bytes();
            for (byte[] result : List.of(saved, updated)) {
                String sheet = xml(result, "xl/worksheets/sheet1.xml");
                for (int value : List.of(300, 60, 360)) assertTrue(sheet.contains("<v>" + value + "</v>"));
                String chart = xml(result, "xl/charts/chart1.xml");
                assertTrue(chart.contains("$A$2:$A$3") && chart.contains("$B$2:$B$3"));
            }
            assertFalse(xml(saved, "xl/worksheets/sheet1.xml").contains("C2"));
            var cells = xml(updated, "xl/worksheets/sheet1.xml");
            assertTrue(cells.contains("0.833333") && cells.contains("0.166666"));
            assertTrue(xml(updated, "xl/styles.xml").contains("0.00%") || xml(updated, "xl/styles.xml").contains("numFmtId=\"10\""));
            String third = fork(3, a.file_id(), b.file_id());
            String fourth = fork(4, second, third);
            assertEquals(4, f.files.list(f.scope).size());
            assertArrayEquals(updated, f.files.download(f.scope, second).bytes());
            assertArrayEquals(saved, f.files.download(f.scope, first).bytes());
            String counts = xml(f.files.download(f.scope, third).bytes(), "xl/worksheets/sheet1.xml");
            assertTrue(counts.contains("B2\" t=\"n\"><v>2</v>") && counts.contains("B3\" t=\"n\"><v>3</v>"));
            String joined = xml(f.files.download(f.scope, fourth).bytes(), "xl/worksheets/sheet1.xml");
            assertTrue(joined.contains("D2\" t=\"n\"><v>3</v>") && joined.contains("D3\" t=\"n\"><v>2</v>"));
            assertTrue(joined.contains("0.833333") && joined.contains("0.166666"));
            assertArrayEquals(one, Files.readAllBytes(f.root.resolve("1/thread/files/" + a.file_id() + ".xlsx")));
            assertArrayEquals(two, Files.readAllBytes(f.root.resolve("1/thread/files/" + b.file_id() + ".xlsx")));
            verifyCompaction(Set.of(a.file_id(), b.file_id(), first, second, third, fourth));
        } finally {
            if (old == null) System.clearProperty("agentscope.state.home");
            else System.setProperty("agentscope.state.home", old);
        }
    }

    /** 从四轮真实日志重开。脚本摘要只回显压缩输入中的引用，不验证真实模型的版本选择。 */
    private void verifyCompaction(Set<String> expectedIds) {
        var context = RuntimeContext.builder().userId("1").sessionId("thread").build();
        var log = new UserWorkspaceLog(root.resolve("logs")).store()
                .open(new SessionKey("1", "session-chat", "thread"), context);
        var history = new ArrayList<>(SessionViews.transcript(log).messages());
        int originalSize = history.size();
        String firstPrompt = "两份表按部门汇总";
        assertTrue(history.stream().anyMatch(m -> m.getTextContent().contains(firstPrompt)));
        for (int i = 0; i < 10; i++) {
            history.add(Msg.builder().role(MsgRole.USER).textContent("普通对话" + i).build());
            history.add(Msg.builder().role(MsgRole.ASSISTANT).textContent("收到" + i).build());
        }
        Model summary = new Model() {
            @Override public String getModelName() { return "summary-script"; }
            @Override public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                String prompt = messages.stream().map(Msg::getTextContent).collect(java.util.stream.Collectors.joining("\n"));
                var references = expectedIds.stream().filter(prompt::contains).toList();
                return Flux.just(ChatResponse.builder().id("summary").finishReason("stop")
                        .content(List.of(TextBlock.builder().text("ARTIFACTS " + references).build())).build());
            }
        };
        var config = CompactionConfig.builder().triggerMessages(5).triggerTokens(3000).keepMessages(2)
                .keepTokens(180).keepTokensMin(100).keepTokensMax(180).reserved(0)
                .flushBeforeCompact(false).model(summary).build();
        var compacted = new ConversationCompactor(summary, null)
                .compactIfNeeded(context, history, config, "session-chat", "thread")
                .block(java.time.Duration.ofSeconds(10)).orElseThrow();
        assertTrue(compacted.size() < history.size());
        assertTrue(compacted.stream().noneMatch(m -> m.getTextContent().contains(firstPrompt)));
        assertTrue(expectedIds.stream().allMatch(compacted.getFirst().getTextContent()::contains),
                "压缩输入或摘要遗漏了原件或成品引用");
        assertEquals(originalSize, SessionViews.transcript(log).messages().size());
    }
}
