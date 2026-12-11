package com.beyondzy.demo.config.chat;

import io.agentscope.core.agent.*;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.*;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/** 生命周期完成、日志已提交后仅派发后台标题任务，不延长回答流。 */
public final class ThreadTitleMiddleware implements MiddlewareBase {
    private final Consumer<RuntimeContext> completed;
    public ThreadTitleMiddleware(Consumer<RuntimeContext> completed) { this.completed = completed; }
    @Override public Set<ExtensionPoint> activePoints() { return Set.of(ExtensionPoint.ON_AGENT); }
    @Override public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext context, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        return next.apply(input).doOnComplete(() -> completed.accept(context));
    }
}
