package com.beyondzy.demo.config.skill;

import com.beyondzy.demo.service.skill.SkillVisibilityService;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.skill.SkillFilter;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Function;

/** 每次执行开始时准备技能快照；会话句柄与日志读取只携带身份。 */
public final class SkillTurnMiddleware implements MiddlewareBase {
    private final String agentId;
    private final SkillVisibilityService visibility;
    private final VersionedSkillRepository versions;
    private final Function<RuntimeContext, Map<String, Object>> selection;
    private record SelectedInstructions(String content) {}

    public SkillTurnMiddleware(String agentId, SkillVisibilityService visibility, VersionedSkillRepository versions) {
        this(agentId, visibility, versions, context -> Map.of());
    }

    public SkillTurnMiddleware(String agentId, SkillVisibilityService visibility, VersionedSkillRepository versions,
                               Function<RuntimeContext, Map<String, Object>> selection) {
        this.agentId = agentId;
        this.visibility = visibility;
        this.versions = versions;
        this.selection = selection;
    }

    @Override public Set<ExtensionPoint> activePoints() { return Set.of(ExtensionPoint.ON_AGENT, ExtensionPoint.ON_SYSTEM_PROMPT); }

    /** 快照只装入本次执行的上下文，不修改被框架缓存的会话身份。 */
    public void prepare(RuntimeContext context) {
        context.put(SelectedInstructions.class, new SelectedInstructions(""));
        List<String> names;
        if (versions != null) {
            var snapshot = versions.capture(agentId, context.getUserId());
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
            prepare(context);
            Map<String, Object> selected = input.msgs().stream()
                    .map(Msg::getMetadata).filter(metadata -> metadata.containsKey("selected_skill_name"))
                    .findFirst().orElseGet(() -> {
                        boolean continuation = input.msgs().isEmpty() || input.msgs().stream().anyMatch(message ->
                                message.getMetadata().containsKey(Msg.METADATA_CONFIRM_RESULTS)
                                        || !message.getContentBlocks(io.agentscope.core.message.ToolResultBlock.class).isEmpty());
                        return continuation ? selection.apply(context) : Map.of();
                    });
            if (!selected.containsKey("selected_skill_name")) return next.apply(input);
            String name = String.valueOf(selected.get("selected_skill_name"));
            var snapshot = context.get(VersionedSkillRepository.Snapshot.class);
            var skill = snapshot == null ? null : snapshot.skills().stream().filter(s -> s.getName().equals(name)).findFirst().orElse(null);
            if (skill == null || !VersionedSkillRepository.fingerprint(skill).equals(selected.get("selected_skill_hash")))
                return Flux.error(new IllegalStateException("选定技能已变化或不可用，请重新选择"));
            context.put(SkillFilter.class, SkillFilter.only(name));
            context.put(SelectedInstructions.class, new SelectedInstructions(
                    "仅当前请求明确使用技能「" + name + "」，遵循以下技能内容；不作为后续新请求的默认技能，工具仍受当前权限限制：\n" + skill.getSkillContent()));
            return next.apply(input);
        });
    }

    @Override public reactor.core.publisher.Mono<String> onSystemPrompt(Agent agent, RuntimeContext context, String prompt) {
        var instructions = context.get(SelectedInstructions.class);
        return reactor.core.publisher.Mono.just(instructions == null || instructions.content().isEmpty()
                ? prompt : prompt + "\n\n" + instructions.content());
    }
}
