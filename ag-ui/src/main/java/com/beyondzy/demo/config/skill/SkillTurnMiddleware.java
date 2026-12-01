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

/** 每次执行开始时准备技能快照；会话句柄与日志读取只携带身份。 */
public final class SkillTurnMiddleware implements MiddlewareBase {
    private final String agentId;
    private final SkillVisibilityService visibility;
    private final VersionedSkillRepository versions;

    public SkillTurnMiddleware(String agentId, SkillVisibilityService visibility, VersionedSkillRepository versions) {
        this.agentId = agentId;
        this.visibility = visibility;
        this.versions = versions;
    }

    @Override public Set<ExtensionPoint> activePoints() { return Set.of(ExtensionPoint.ON_AGENT); }

    /** 快照只装入本次执行的上下文，不修改被框架缓存的会话身份。 */
    public void prepare(RuntimeContext context) {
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
            return next.apply(input);
        });
    }
}
