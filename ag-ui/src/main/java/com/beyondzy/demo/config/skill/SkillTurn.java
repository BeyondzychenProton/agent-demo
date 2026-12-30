package com.beyondzy.demo.config.skill;

import com.beyondzy.demo.service.skill.support.SkillJson;
import com.beyondzy.demo.support.Payloads;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionRecorder;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.harness.agent.skill.runtime.SkillCatalog;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/** 一次执行私有。候选只证明本轮加载事实，不代表现在有权访问 Skill 或知识库。 */
public final class SkillTurn {
    public static final String TOOL_NAME = "chat_retrieval_tool";
    public static final String CORRECTION = "chat_skill_correction";
    private static final String LOAD = "load_skill_through_path";
    /** skillId 是 SDK 加载标识。platformId 是本轮固定的数据库主键，仅服务端用于鉴权。 */
    public record Candidate(long platformId, String skillId, String description, boolean visible) {}
    public record Call(String userId, String callId, List<Candidate> candidates, boolean loading,
                       BooleanSupplier allowCorrection) {
        public Call { candidates = List.copyOf(candidates); }
    }

    private final String user;
    private final String session;
    private final String turn;
    private final String tool;
    private final Map<String, Candidate> catalog = new HashMap<>();
    private final Map<String, Candidate> loaded = new LinkedHashMap<>();
    private final Map<String, Integer> corrections = new ConcurrentHashMap<>();
    private final Set<String> seen = new HashSet<>();
    private final Map<String, ToolUseBlock> pending = new HashMap<>();
    private final Map<String, Candidate> loading = new HashMap<>();
    private final Map<String, Call> calls = new HashMap<>();
    private boolean valid = true;

    SkillTurn(RuntimeContext context, String tool, String selected) {
        this.user = context.getUserId();
        this.session = context.getSessionId();
        this.turn = context.get(SessionRecorder.TURN_ID_KEY);
        this.tool = tool;
        var snapshot = context.get(VersionedSkillRepository.Snapshot.class);
        Map<String, AgentSkill> visible = new HashMap<>();
        for (var skill : snapshot.skills()) visible.put(skill.getName(), skill);
        snapshot.originalIds().forEach((name, id) -> {
            var skill = visible.get(name);
            // 恢复时已撤销的技能没有可用正文。保留旧 JDBC 加载标识仅用于识别并拒绝原调用。
            String skillId = skill == null ? name + "_" + SkillJdbc.SOURCE : skill.getSkillId();
            var candidate = new Candidate(id, skillId, skill == null ? "" : skill.getDescription(), skill != null);
            if (catalog.putIfAbsent(skillId, candidate) != null) valid = false;
            if (name.equals(selected)) loaded.put(skillId, candidate);
        });
        if (selected != null && loaded.isEmpty()) valid = false;
    }

    String instructions(AgentSkill skill) {
        if (tool == null) return skill.getSkillContent();
        return skill.getSkillContent() + "\n\n本轮为当前业务检索时，调用 " + tool
                + "，传入 question 和 skillId=" + SkillJson.write(skill.getSkillId())
                + "。同轮处理多个业务时，每次按问题选择对应标识。请在正文加载完成后的下一批检索。";
    }

    /** 只在恢复时重放原轮已提交的请求与终态。待批准的整批必须与重新执行的输入一致。 */
    void restore(List<SessionEvent> facts) {
        if (facts.isEmpty()) valid = false;
        String batch = null;
        Set<String> batches = new HashSet<>();
        for (var event : facts) {
            if (!turn.equals(event.turnId())) continue;
            if ("tool/requested".equals(event.type())) {
                if (!(event.data().get("messageId") instanceof String message) || message.isBlank()) {
                    valid = false;
                    return;
                }
                if (!message.equals(batch)) {
                    if (!pending.isEmpty() || !batches.add(message)) valid = false;
                    batch = message;
                }
                var call = Payloads.toolUse(event.data().get("call"));
                if (call.getId() == null || !call.getId().equals(event.data().get("toolCallId"))
                        || !seen.add(call.getId())) valid = false;
                pending.put(call.getId(), call);
            } else if ("tool/result".equals(event.type())) {
                var message = Payloads.message(event.data().get("message"));
                for (var result : message.getContentBlocks(ToolResultBlock.class)) {
                    var call = pending.remove(result.getId());
                    if (call == null || !call.getName().equals(result.getName()) || result.getState() == null) {
                        valid = false;
                        return;
                    }
                    if (body(call) && result.getState() == ToolResultState.SUCCESS) {
                        var candidate = catalog.get(call.getInput().get("skillId"));
                        if (candidate == null) valid = false;
                        else loaded.put(candidate.skillId(), candidate);
                    }
                    if (tool != null && tool.equals(call.getName()) && result.getState() == ToolResultState.ERROR)
                        restoreCorrection(call, result);
                }
            }
        }
    }

    private void restoreCorrection(ToolUseBlock call, ToolResultBlock result) {
        if (!(call.getInput().get("question") instanceof String q)) return;
        // 只信本地工具写入的结果元数据，不解析模型可见的错误文案。
        if (result.getMetadata() != null && Boolean.TRUE.equals(result.getMetadata().get(CORRECTION)))
            corrections.merge(q.strip(), 1, Integer::sum);
    }

    private static boolean body(ToolUseBlock call) {
        return LOAD.equals(call.getName()) && "SKILL.md".equals(call.getInput().get("path"));
    }

    /** 先冻结整批，再接收并行完成事件。结果先后不会改变同批任一检索的候选。 */
    synchronized void begin(List<ToolUseBlock> batch, SkillCatalog current) {
        calls.clear();
        if (!loading.isEmpty()) valid = false;
        boolean replay = !pending.isEmpty();
        if (!replay && batch.stream().anyMatch(c -> c.getState() == io.agentscope.core.message.ToolCallState.ALLOWED))
            valid = false;
        Set<String> ids = new HashSet<>();
        for (var call : batch) {
            String id = call.getId();
            if (id == null || id.isBlank() || !ids.add(id)) valid = false;
            if (replay) {
                var original = pending.remove(id);
                if (original == null || !original.getName().equals(call.getName())
                        || !Objects.equals(original.getInput(), call.getInput())) valid = false;
            } else if (!seen.add(id)) valid = false;
            if (!body(call)) continue;
            Object key = call.getInput().get("skillId");
            var entry = current != null && key instanceof String name ? current.get(name) : null;
            var candidate = catalog.get(key);
            if (entry == null || candidate == null || !candidate.visible()
                    || !entry.skill().getSkillId().equals(key)) candidate = null;
            loading.put(id, candidate);
        }
        if (!pending.isEmpty()) valid = false;
        boolean mixed = loading.values().stream().anyMatch(c -> c == null || !loaded.containsKey(c.skillId()));
        var before = List.copyOf(loaded.values());
        for (var call : batch) {
            if (tool == null || !tool.equals(call.getName())) continue;
            if (!(call.getInput().get("question") instanceof String question)) continue;
            calls.put(call.getId(), new Call(user, call.getId(), before, mixed,
                    () -> corrections.merge(question.strip(), 1, Integer::sum) <= 2));
        }
    }

    synchronized void complete(ToolResultEndEvent end) {
        if (!loading.containsKey(end.getToolCallId())) return;
        var candidate = loading.remove(end.getToolCallId());
        if (end.getState() != ToolResultState.SUCCESS) return;
        if (candidate == null || !LOAD.equals(end.getToolCallName())) valid = false;
        else loaded.put(candidate.skillId(), candidate);
    }

    /** 专业岗位的依赖工具只认本轮已成功加载的技能。未加载、混批或恢复证据不完整时不授予。 */
    public static Set<Long> loadedIds(RuntimeContext context) {
        var state = context.get(SkillTurn.class);
        if (state == null) return Set.of();
        synchronized (state) {
            if (!state.valid || !state.turn.equals(context.get(SessionRecorder.TURN_ID_KEY))
                    || !state.user.equals(context.getUserId()) || !state.session.equals(context.getSessionId()))
                return Set.of();
            return state.loaded.values().stream().filter(Candidate::visible)
                    .map(Candidate::platformId).collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
    }

    public static Call forCall(RuntimeContext context, ToolUseBlock request) {
        var state = context == null ? null : context.get(SkillTurn.class);
        if (state == null || request == null) return null;
        synchronized (state) {
            var recorder = SessionRecorder.from(context);
            if (!state.valid || recorder == null || !state.turn.equals(recorder.turnId())
                    || !state.user.equals(context.getUserId()) || !state.session.equals(context.getSessionId())
                    || state.tool == null || !state.tool.equals(request.getName())) return null;
            return state.calls.get(request.getId());
        }
    }
}
