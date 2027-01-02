package com.beyondzy.demo.session;

import com.beyondzy.demo.contract.UserContext;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolChoice;
import io.agentscope.core.session.*;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/** 只在 SDK 已完成工具配对、尚未向 acting 交回控制权的推理阶段接收补充。 */
final class SteerAdmission implements MiddlewareBase {
    private final Supplier<InputQueue> queue;

    SteerAdmission(Supplier<InputQueue> queue) { this.queue = queue; }

    private record TimeoutCloseout(String turn) {}

    @Override public Set<ExtensionPoint> activePoints() {
        return Set.of(ExtensionPoint.ON_REASONING, ExtensionPoint.ON_ACTING);
    }

    @Override public Flux<AgentEvent> onActing(Agent agent, RuntimeContext context, ActingInput input,
                                              Function<ActingInput, Flux<AgentEvent>> next) {
        var closed=context.get(TimeoutCloseout.class);
        var recorder=SessionRecorder.from(context);
        if (closed!=null && recorder!=null && closed.turn().equals(recorder.turnId()) && !input.toolCalls().isEmpty())
            return Flux.error(new IllegalStateException("审批超时收尾期间禁止再次调用工具"));
        return next.apply(input);
    }

    @Override public Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext context, ReasoningInput input,
                                                Function<ReasoningInput, Flux<AgentEvent>> next) {
        var q = queue.get();
        var recorder = SessionRecorder.from(context);
        if (q == null || recorder == null || SessionExecution.from(context) == null)
            return next.apply(input);
        String thread = context.getSessionId();
        // SDK 已在 beforeStep 读取本步输入。此时新投递的 steer 要到下一步才可见，
        // 因此超时原轮仅允许文字收尾，队首保留到新轮，不能用过期上下文再次申请工具。
        return Flux.defer(() -> {
            if (UserContext.call(context.getUserId(), () -> q.timeoutCloseout(thread,recorder.turnId()))) {
                context.put(TimeoutCloseout.class,new TimeoutCloseout(recorder.turnId()));
                var options=GenerateOptions.mergeOptions(
                        GenerateOptions.builder().toolChoice(new ToolChoice.None()).build(),input.options());
                return next.apply(new ReasoningInput(input.messages(),List.of(),options));
            }
            return admit(q,thread,recorder,context,input,next);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Flux<AgentEvent> admit(InputQueue q,String thread,SessionRecorder recorder,RuntimeContext context,
                                   ReasoningInput input,Function<ReasoningInput,Flux<AgentEvent>> next) {
        // using 的 eager 清理在完成、失败、取消时都先关闭窗口，再允许下游进入 acting。
        return Flux.using(() -> {
            var window = new Window(recorder.turnId(),recorder.runId(),List.copyOf(input.messages()));
            UserContext.run(context.getUserId(), () -> q.open(thread,window));
            return window;
        }, window -> next.apply(input), window -> q.close(thread,window), true);
    }

    record Window(String turn, String run, List<Msg> context) {
        private boolean paired() {
            var pending = new HashSet<String>();
            for (var msg : context) {
                for (var call : msg.getContentBlocks(ToolUseBlock.class)) pending.add(call.getId());
                for (var result : msg.getContentBlocks(ToolResultBlock.class))
                    if (!result.isSuspended()) pending.remove(result.getId());
            }
            return pending.isEmpty();
        }

        SessionInbox.Command steer(SessionLog log, String request, String text, String hash, long acceptedAt) {
            // BETA1 的公开 steer 重载会生成随机命令。单条纯文本按 AgentSession.freeze
            // 的冻结 ID 约定构造，交给原生 Transaction.accept 序列化及去重。不复制新轮权限或 Skill。
            var message = Msg.builder().id("input-" + request + "-0").role(MsgRole.USER).textContent(text)
                    .metadata(Map.of("chat_input_request",request,"chat_input_turn",turn,
                            "chat_input_hash",hash,"chat_input_accepted_at",acceptedAt)).build();
            return new SessionInbox(log).locked(tx -> {
                var view = tx.snapshot();
                for (var c : view.commands()) if (request.equals(c.id())) return c;
                if (!turn.equals(view.turnId()) || !run.equals(view.runId()) || !paired()
                        || !SessionInteractions.pending(log).isEmpty()
                        || !SessionProjection.read(log).uncertainToolCalls().isEmpty()) return null;
                var head = log.head();
                if (!run.equals(head.owner()) || head.leaseUntil() <= System.currentTimeMillis()) return null;
                return tx.accept(new SessionInbox.Command(request,"steer",turn,List.of(message),List.of()));
            });
        }
    }
}
