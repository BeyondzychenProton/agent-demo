package com.beyondzy.demo.service.skill;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.config.skill.SkillTurn;

import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionFileMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionMapper;
import com.beyondzy.demo.mcp.McpCallResult;
import com.beyondzy.demo.mcp.McpServer;
import com.beyondzy.demo.mcp.McpToolDefinition;
import com.beyondzy.demo.service.skill.support.SkillDraft;
import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.support.Payloads;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.*;
import io.agentscope.core.session.*;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.util.JsonUtils;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.session.WorkspaceSessionLogStore;
import io.agentscope.harness.agent.skill.runtime.SkillCatalog;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import reactor.core.publisher.Flux;

/** T6 契约验证。使用真实 Harness 和工作区日志，只有模型和待审批业务工具是替身。 */
class SkillTurnEvidenceTest {
    private static final String LOAD = "load_skill_through_path";
    private static final Set<String> LOAD_RESULTS = Set.of("a=SUCCESS", "b=SUCCESS", "attachment=SUCCESS", "bad=ERROR");
    private static final String THREAD = "evidence";
    @TempDir Path workspace;

    @org.junit.jupiter.api.Test
    void restoresOnlyProvableIdentitiesAndRejectsSameNameRecreation() throws Exception {
        try (var h = SkillAdminHarness.open()) {
            h.user(1, null, 0, true);
            h.admin.create(1, new SkillDraft("quote", "报价", "BODY", "0", null, "0", List.of()));
            h.admin.replaceBindings(1, "session-chat", List.of("quote"), 0);
            var repo = new VersionedSkillRepository(h.repository, h.mapper(AgentSkillMapper.class),
                    h.mapper(SkillVersionMapper.class), h.mapper(SkillVersionFileMapper.class), h.visibility);
            var initial = repo.capture("session-chat", "1");
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            var pins = json.readTree(VersionedSkillRepository.freeze(initial));
            var pin = (com.fasterxml.jackson.databind.node.ObjectNode) pins.get(0);
            assertEquals(initial.originalIds().get("quote").longValue(), pin.get("skillId").longValue());
            pin.put("skillId", pin.get("skillId").longValue() + 1);
            assertTrue(repo.restore("session-chat", "1", pins.toString()).skills().isEmpty());
            pin.remove("skillId");
            pin.putNull("versionId");
            assertThrows(IllegalStateException.class, () -> repo.restore("session-chat", "1", pins.toString()));

            var draft = h.versions.create(1, new SkillVersionService.CreateRequest(
                    "quote", null, "新版", "BODY2", "0", null, List.of()));
            h.versions.publish(1, Long.parseLong(draft.id()),
                    new SkillVersionService.PublishRequest(draft.revision(), "2.0.0", List.of()));
            h.admin.replaceVersionBindings(1, "session-chat",
                    List.of(new SkillAdminService.Binding("quote", draft.id())), 1);
            var published = repo.capture("session-chat", "1");
            var old = json.readTree(VersionedSkillRepository.freeze(published));
            ((com.fasterxml.jackson.databind.node.ObjectNode) old.get(0)).remove("skillId");
            assertEquals(initial.originalIds(), repo.restore("session-chat", "1", old.toString()).originalIds());
        }
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true"})
    void reconstructOriginalBatchBeforeApprovingAfterReopen(boolean mixed, boolean revoke) throws Exception {
        try (var h = SkillAdminHarness.open(); var db = new ChatTestDatabase()) {
            h.user(1, null, 0, true);
            for (String name : List.of("quote", "delivery", "unused")) {
                h.admin.create(1, new SkillDraft(name, "测试说明", "BODY_" + name, "0", null, "0",
                        List.of(new SkillDraft.SkillFile("references/details.md", "RESOURCE"))));
            }
            h.admin.replaceBindings(1, "session-chat", List.of("quote", "delivery", "unused"), 0);
            var observer = new Observer();
            var model = new Script(mixed);
            var tool = new ApprovalTool();
            String request;
            String turn;
            String originalHash;
            try (var sessions = open(h, db, model, tool, observer)) {
                originalHash = quoteHash(sessions);
                sessions.submit(THREAD, "first", "查询");
                await(() -> sessions.pendingTask(THREAD) == null && !sessions.snapshot(THREAD).pending().isEmpty());
                request = (String) sessions.snapshot(THREAD).pending().getFirst().data().get("requestId");
                turn = observer.batches.getFirst().turn();
                assertNotNull(turn);
                assertEquals(0, tool.sends.get());
                var batch = observer.batches.getFirst();
                assertEquals(List.of("quote", "delivery", "unused"), batch.names());
                assertEquals(mixed, batch.ids().contains("ask"));
                assertEquals(mixed ? 1 : 2, observer.batches.size());
                assertEquals(mixed ? Set.of() : LOAD_RESULTS, Set.copyOf(observer.ends));
            }
            // 重建会话、仓库和中间件，先只读原轮次，随后再批准。
            if (revoke) h.admin.setEnabled("delivery", false);
            var resumed = new Observer();
            try (var sessions = open(h, db, model, tool, resumed)) {
                var log = sessions.log(THREAD);
                var inbox = log.inbox();
                var original = new ArrayList<SessionInbox.Command>();
                inbox.scan(0, inbox.head().seq()).forEach(event -> {
                    if (!"inbox/accepted".equals(event.type())) return;
                    var command = event.payload(SessionInbox.Command.class);
                    if ("submit".equals(command.kind()) && turn.equals(command.turnId())) original.add(command);
                });
                assertEquals(1, original.size());
                assertTrue(original.getFirst().messages().stream().anyMatch(msg ->
                        msg.getMetadata().containsKey(VersionedSkillRepository.TURN_PINS)));
                var calls = new LinkedHashMap<String, ToolUseBlock>();
                var batches = new HashMap<String, Object>();
                var results = new LinkedHashMap<String, String>();
                log.scan(0, log.head().seq()).forEach(event -> {
                    if (!turn.equals(event.turnId())) return;
                    if (event.type().equals("tool/requested")) {
                        var call = Payloads.toolUse(event.data().get("call"));
                        calls.put(call.getId(), call);
                        batches.put(call.getId(), event.data().get("messageId"));
                    } else if (event.type().equals("tool/result")) {
                        for (var result : Payloads.message(event.data().get("message")).getContentBlocks(ToolResultBlock.class))
                            results.put(result.getId(), result.getState().name());
                    }
                });
                // 同批存在待确认工具时，SDK 暂停整批，不能把已有请求算成加载成功。
                assertEquals(mixed ? Map.of() : Map.of("a", "SUCCESS", "b", "SUCCESS",
                        "attachment", "SUCCESS", "bad", "ERROR"), results);
                assertEquals("references/details.md", calls.get("attachment").getInput().get("path"));
                assertEquals("quote_" + SkillJdbc.SOURCE, calls.get("a").getInput().get("skillId"));
                assertEquals("SKILL.md", calls.get("a").getInput().get("path"));
                assertNotNull(batches.get("ask"));
                assertEquals(batches.get("a"), batches.get("b"));
                assertEquals(mixed, batches.get("a").equals(batches.get("ask")));
                // 即使恢复时目录已缩小，也不能把原来成功加载的两个候选误判为单选。
                var loaded = calls.values().stream()
                        .filter(call -> LOAD.equals(call.getName()))
                        .filter(call -> "SKILL.md".equals(call.getInput().get("path")))
                        .filter(call -> "SUCCESS".equals(results.get(call.getId())))
                        .filter(call -> !batches.get("ask").equals(batches.get(call.getId())))
                        .map(call -> call.getInput().get("skillId")).toList();
                assertEquals(mixed ? List.of() : List.of("quote_" + SkillJdbc.SOURCE,
                        "delivery_" + SkillJdbc.SOURCE), loaded);
                var receipt = sessions.answer(THREAD, request, "approve", "");
                await(() -> sessions.task(THREAD, receipt.commandId()).settled());
                assertEquals(originalHash, quoteHash(sessions));
                assertEquals(Map.of("a", calls.get("a").getInput().get("skillId"),
                        "b", calls.get("b").getInput().get("skillId")), model.observed);
                assertEquals(!revoke, resumed.batches.getFirst().visible().contains("delivery"));
                assertEquals(1, resumed.batches.size());
                var expected = new HashSet<String>();
                if (mixed) expected.addAll(LOAD_RESULTS);
                expected.add("ask=SUCCESS");
                assertEquals(expected, Set.copyOf(resumed.ends));
                assertEquals(observer.batches.getLast().ids(), resumed.batches.getFirst().ids());
                // 这里验证审批恢复的调用次数。替身不查知识库，撤权后的真实拒绝由 T7、T8 验收。
                assertEquals(1, tool.sends.get());
                assertEquals(calls.get("b").getInput().get("skillId"), tool.requestedSkillId);
                assertNotNull(tool.evidence);
                assertEquals(mixed, tool.evidence.loading());
                assertEquals(Set.copyOf(loaded), tool.evidence.candidates().stream()
                        .map(SkillTurn.Candidate::skillId).collect(java.util.stream.Collectors.toSet()));
                assertEquals(revoke, tool.evidence.candidates().stream().anyMatch(c -> !c.visible()));
                assertEquals(turn, resumed.batches.getFirst().turn());
                assertEquals("completed", sessions.task(THREAD, receipt.commandId()).status());
            }
        }
    }

    private static String quoteHash(ChatSessions sessions) {
        return sessions.skillOptions().stream().filter(s -> s.name().equals("quote"))
                .findFirst().orElseThrow().contentHash();
    }

    private ChatSessions open(SkillAdminHarness h, ChatTestDatabase db, Model model, McpServer tool, Observer observer) {
        var repo = new VersionedSkillRepository(h.repository, h.mapper(AgentSkillMapper.class),
                h.mapper(SkillVersionMapper.class), h.mapper(SkillVersionFileMapper.class), h.visibility);
        return new ChatSessions(workspace, model, new WorkspaceSessionLogStore(new LocalFilesystem(workspace)),
                "1", db.display, db.readModels, null, List.of(tool), repo, null, List.of(observer), h.visibility);
    }

    private record Batch(String turn, List<String> ids, List<String> names, List<String> visible) {}

    private static class Observer implements MiddlewareBase {
        final List<Batch> batches = new CopyOnWriteArrayList<>();
        final List<String> ends = new CopyOnWriteArrayList<>();
        public Set<ExtensionPoint> activePoints() { return Set.of(ExtensionPoint.ON_ACTING); }
        public Flux<AgentEvent> onActing(Agent agent, RuntimeContext context, ActingInput input,
                Function<ActingInput, Flux<AgentEvent>> next) {
            var catalog = context.get(SkillCatalog.class);
            var names = new ArrayList<String>();
            for (var call : input.toolCalls()) {
                if (!LOAD.equals(call.getName())) continue;
                var entry = catalog.get((String) call.getInput().get("skillId"));
                if (entry != null) names.add(entry.skill().getName());
            }
            batches.add(new Batch(SessionRecorder.from(context).turnId(),
                    input.toolCalls().stream().map(ToolUseBlock::getId).toList(), names,
                    context.get(VersionedSkillRepository.Snapshot.class).skills().stream()
                            .map(AgentSkill::getName).toList()));
            return next.apply(input).doOnNext(event -> {
                if (event instanceof ToolResultEndEvent end) ends.add(end.getToolCallId() + "=" + end.getState());
            });
        }
    }

    private static class Script implements Model {
        private final AtomicInteger step = new AtomicInteger();
        private final boolean mixed;
        private final Map<String, String> observed = new java.util.concurrent.ConcurrentHashMap<>();
        Script(boolean mixed) { this.mixed = mixed; }
        public String getModelName() { return "evidence"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            for (var msg : messages) {
                for (var result : msg.getContentBlocks(ToolResultBlock.class)) {
                    for (var output : result.getOutput()) {
                        if (output instanceof TextBlock text && text.getText().contains("skillId=")) {
                            var marker = text.getText().split("skillId=", 2)[1].split("\\\"")[1];
                            observed.put(result.getId(), marker.strip());
                        }
                    }
                }
            }
            int index = step.getAndIncrement();
            var blocks = new ArrayList<ContentBlock>();
            if (index == 0) {
                blocks.add(load("a", "quote", "SKILL.md"));
                blocks.add(load("b", "delivery", "SKILL.md"));
                blocks.add(load("attachment", "unused", "references/details.md"));
                blocks.add(load("bad", "unknown", "SKILL.md"));
            }
            if (index == (mixed ? 0 : 1)) {
                var args = Map.<String, Object>of("question", "查询", "skillId", "delivery_" + SkillJdbc.SOURCE);
                blocks.add(ToolUseBlock.builder().id("ask").name("ragflow_retrieval").input(args)
                        .content(JsonUtils.getJsonCodec().toJson(args)).build());
            }
            boolean stop = blocks.isEmpty();
            if (stop) blocks.add(TextBlock.builder().text("完成").build());
            return Flux.just(ChatResponse.builder().id("reply-" + index).content(blocks)
                    .finishReason(stop ? "stop" : "tool_calls").build());
        }

        private static ToolUseBlock load(String id, String name, String path) {
            var args = Map.<String, Object>of("skillId", name + "_" + SkillJdbc.SOURCE, "path", path);
            return ToolUseBlock.builder().id(id).name(LOAD).input(args)
                    .content(JsonUtils.getJsonCodec().toJson(args)).build();
        }
    }

    private static class ApprovalTool implements McpServer {
        volatile SkillTurn.Call evidence;
        volatile String requestedSkillId;
        public McpCallResult callTool(String name, Map<String, Object> args, String user, SkillTurn.Call call) {
            evidence = call;
            requestedSkillId = (String) args.get("skillId");
            return callTool(name, args, user);
        }
        final AtomicInteger sends = new AtomicInteger();
        public String id() { return "ragflow"; }
        public List<McpToolDefinition> listTools() {
            return List.of(new McpToolDefinition("ragflow_retrieval", "审批测试", Map.of("type", "object"), false));
        }
        public McpCallResult callTool(String name, Map<String, Object> args, String user) {
            sends.incrementAndGet();
            return McpCallResult.success("ok");
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("等待审批或执行结束超时");
            Thread.sleep(25);
        }
    }
}
