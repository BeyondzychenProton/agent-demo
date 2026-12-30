package com.beyondzy.demo.config.skill;

import com.beyondzy.demo.service.skill.SkillVisibilityService;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionRecorder;
import io.agentscope.harness.agent.skill.runtime.SkillCatalog;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.skill.SkillFilter;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import io.agentscope.core.message.Msg;
import java.util.Map;

/** 每轮固定技能内容，审批恢复时仍按最新授权过滤；身份上下文不保存共享快照。 */
public final class SkillTurnMiddleware implements MiddlewareBase {
    private final String agentId;
    private final SkillVisibilityService visibility;
    private final VersionedSkillRepository versions;
    private final Function<RuntimeContext, Map<String, Object>> turnMetadata;
    private final java.util.function.Predicate<io.agentscope.core.skill.AgentSkill> approved;
    private final String retrievalTool;
    private final Function<RuntimeContext, List<SessionEvent>> turnFacts;
    private record SelectedInstructions(String content) {}

    public SkillTurnMiddleware(String agentId, SkillVisibilityService visibility, VersionedSkillRepository versions) {
        this(agentId, visibility, versions, context -> Map.of());
    }

    public SkillTurnMiddleware(String agentId, SkillVisibilityService visibility, VersionedSkillRepository versions,
                               Function<RuntimeContext, Map<String, Object>> turnMetadata) {
        this(agentId, visibility, versions, turnMetadata, null, context -> List.of(), skill -> true);
    }

    public SkillTurnMiddleware(String agentId, SkillVisibilityService visibility, VersionedSkillRepository versions,
            Function<RuntimeContext, Map<String, Object>> turnMetadata, String retrievalTool,
            Function<RuntimeContext, List<SessionEvent>> turnFacts,
            java.util.function.Predicate<io.agentscope.core.skill.AgentSkill> approved) {
        this.approved = approved;
        this.retrievalTool = retrievalTool;
        this.turnFacts = turnFacts;
        this.agentId = agentId;
        this.visibility = visibility;
        this.versions = versions;
        this.turnMetadata = turnMetadata;
    }

    @Override public Set<ExtensionPoint> activePoints() { return Set.of(ExtensionPoint.ON_AGENT, ExtensionPoint.ON_ACTING, ExtensionPoint.ON_SYSTEM_PROMPT); }

    /** 快照只装入本次执行的上下文，不修改被框架缓存的会话身份。 */
    public void prepare(RuntimeContext context) {
        prepare(context, Map.of());
    }

    private void prepare(RuntimeContext context, Map<String, Object> metadata) {
        if (versions != null && Boolean.TRUE.equals(metadata.get(VersionedSkillRepository.UNPINNED_TURN)))
            throw new IllegalStateException("旧轮次没有固定技能版本，无法安全恢复，请重新发起请求");
        context.put(SelectedInstructions.class, new SelectedInstructions(""));
        List<String> names;
        if (versions != null) {
            Object frozen = metadata.get(VersionedSkillRepository.TURN_PINS);
            var snapshot = frozen instanceof String pins
                    ? versions.restore(agentId, context.getUserId(), pins)
                    : versions.capture(agentId, context.getUserId());
            snapshot = snapshot.filter(approved);
            context.put(VersionedSkillRepository.Snapshot.class, snapshot);
            names = snapshot.skills().stream().map(io.agentscope.core.skill.AgentSkill::getName).toList();
        } else {
            names = visibility == null ? List.of() : visibility.namesFor(agentId, context.getUserId());
        }
        context.put(SkillFilter.class, names.isEmpty() ? SkillFilter.none() : SkillFilter.only(names.toArray(String[]::new)));
    }

    @Override public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext context, AgentInput input,
                                            Function<AgentInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> {
            boolean continuation = input.msgs().isEmpty() || input.msgs().stream().anyMatch(message ->
                    message.getMetadata().containsKey(Msg.METADATA_CONFIRM_RESULTS)
                            || !message.getContentBlocks(io.agentscope.core.message.ToolResultBlock.class).isEmpty());
            Map<String, Object> selected = continuation ? turnMetadata.apply(context) : input.msgs().stream()
                    .map(Msg::getMetadata).filter(metadata -> metadata.containsKey("selected_skill_name")
                            || metadata.containsKey(VersionedSkillRepository.TURN_PINS))
                    .findFirst().orElse(Map.of());
            prepare(context, selected);
            String name = (String) selected.get("selected_skill_name");
            var snapshot = context.get(VersionedSkillRepository.Snapshot.class);
            var skill = snapshot == null || name == null ? null : snapshot.skills().stream()
                    .filter(s -> s.getName().equals(name)).findFirst().orElse(null);
            if (name != null && (skill == null || !VersionedSkillRepository.fingerprint(skill).equals(selected.get("selected_skill_hash"))))
                return Flux.error(new IllegalStateException("本轮选定技能不可用或当前授权已变化，请重新发起请求"));
            SkillTurn turn = null;
            // SDK 先分配轮次 ID，再进入 onAgent，随后才创建当前执行的日志记录器。
            if ((retrievalTool != null || !SkillJdbc.SESSION_AGENT.equals(agentId))
                    && snapshot != null && context.get(SessionRecorder.TURN_ID_KEY) != null
                    && selected.get(VersionedSkillRepository.TURN_PINS) instanceof String
                    && java.util.Objects.equals(retrievalTool, selected.getOrDefault(SkillTurn.TOOL_NAME, retrievalTool))) {
                turn = new SkillTurn(context, retrievalTool, name);
                if (continuation) turn.restore(turnFacts.apply(context));
                context.put(SkillTurn.class, turn);
            }
            if (skill == null) return next.apply(input);
            context.put(SkillFilter.class, SkillFilter.only(name));
            context.put(SelectedInstructions.class, new SelectedInstructions(
                    "仅当前请求明确使用技能「" + name + "」，遵循以下技能内容；不作为后续新请求的默认技能，工具仍受当前权限限制：\n"
                            + (turn == null ? skill.getSkillContent() : turn.instructions(skill))));
            return next.apply(input);
        });
    }

    @Override public Flux<AgentEvent> onActing(Agent agent, RuntimeContext context, ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        var turn = context.get(SkillTurn.class);
        if (turn == null) return next.apply(input);
        turn.begin(input.toolCalls(), context.get(SkillCatalog.class));
        return next.apply(input).doOnNext(event -> {
            if (event instanceof ToolResultEndEvent result) turn.complete(result);
        });
    }

    @Override public reactor.core.publisher.Mono<String> onSystemPrompt(Agent agent, RuntimeContext context, String prompt) {
        var instructions = context.get(SelectedInstructions.class);
        return reactor.core.publisher.Mono.just(instructions == null || instructions.content().isEmpty()
                ? prompt : prompt + "\n\n" + instructions.content());
    }
}
