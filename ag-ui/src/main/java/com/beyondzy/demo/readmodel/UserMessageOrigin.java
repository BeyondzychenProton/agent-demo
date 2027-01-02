package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.support.Payloads;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionLog;
import io.agentscope.harness.agent.memory.compaction.ConversationCompactor;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 每条会话按执行日志顺序独立判定用户消息。SessionExecution 在同一个 run 中先记录
 * inbox/started，再将冻结后的命令消息交给 input/received，无需逐条跨库查 Inbox。
 * 只保留尚未落为气泡的输入 ID，既不复制正文，也不把审批、注入或恢复当成新提交。
 */
public final class UserMessageOrigin {
    public enum Stage { RECEIVED, APPLIED }
    public record State(String turn, String run, String kind, Map<String, Stage> inputs, java.util.Set<String> supplements) {}

    private final java.util.Set<String> supplements = new java.util.HashSet<>();
    private String turn;
    private String run;
    private String kind;
    private final Map<String, Stage> inputs = new HashMap<>();

    public State checkpoint() {
        return new State(turn, run, kind, Map.copyOf(inputs), java.util.Set.copyOf(supplements));
    }

    public void restore(State saved) {
        turn = saved.turn();
        run = saved.run();
        kind = saved.kind();
        inputs.clear();
        inputs.putAll(saved.inputs());
        supplements.clear();
        supplements.addAll(saved.supplements());
    }

    /** 旧版 SSE 可从任意执行序号接续，补齐游标之前的输入身份，不回发旧消息。 */
    static UserMessageOrigin at(SessionLog log, long through) {
        var origin = new UserMessageOrigin();
        if (through > 0) log.scan(0, through).forEach(origin::accept);
        return origin;
    }

    /** 无命令日志的历史和迁移基线也要排除确定的内部消息，不能按正文关键词过滤。 */
    public static boolean chatInput(Msg message) {
        return message.getRole() == MsgRole.USER
                && !message.getMetadata().containsKey("chat_operation_result")
                && !ConversationCompactor.SUMMARY_MSG_NAME.equals(message.getName())
                && !Objects.toString(message.getId(), "").startsWith(ConversationCompactor.SUMMARY_MSG_NAME + ":")
                && !Boolean.TRUE.equals(message.getMetadata().get(Msg.METADATA_SYNTHETIC))
                && !message.getMetadata().containsKey(Msg.METADATA_CONFIRM_RESULTS);
    }

    /** 每个事件只推进一次。非用户事件仍由各自的投影处理。 */
    public boolean accept(SessionEvent event) {
        return observe(event) != null || !"message/user".equals(event.type());
    }

    /** 只返回已经核实的用户消息，聚合器可直接复用解码结果。 */
    public Msg observe(SessionEvent event) {
        switch (event.type()) {
            case "inbox/started" -> {
                String next = Objects.toString(event.data().get("kind"), "unknown");
                // 恢复只继承同一轮未展示的输入，新 run 必须重新看到 input/applied。
                if (!Objects.equals(turn, event.turnId()) || "submit".equals(next)) {
                    inputs.clear();
                    supplements.clear();
                }
                else inputs.replaceAll((id, stage) -> Stage.RECEIVED);
                kind = next;
                turn = event.turnId();
                run = event.executionRunId();
            }
            case "input/received" -> {
                if ("submit".equals(kind) && matches(event) && event.data().get("messages") instanceof List<?> messages) {
                    for (var value : messages) {
                        Msg input = Payloads.message(value);
                        if (chatInput(input) && input.getId() != null) inputs.putIfAbsent(input.getId(), Stage.RECEIVED);
                    }
                }
            }
            case "input/applied" -> {
                if (matches(event) && ("submit".equals(kind) || "resume".equals(kind))
                        && event.data().get("inputId") instanceof String id) inputs.replace(id, Stage.APPLIED);
            }
            case "run/end" -> {
                if (kind != null && matches(event)) kind = "ended";
            }
            case "message/user" -> {
                var value = event.data().get("message");
                if (value == null) return null;
                Msg message = Payloads.message(value);
                if (!chatInput(message)) return null;
                // 早期只有执行日志。出现命令边界后永久进入严格模式，后续缺失证据不能降级。
                if (kind == null) return message;
                if ("ended".equals(kind) || !matches(event)) return null;
                // 服务端只给纯文本 steer 冻结这组标记。message/user 已能定位气泡；
                // 是否应用由 CommandProjection 等待 inbox/applied 独立确认。
                var metadata = message.getMetadata();
                if (metadata.get("chat_input_request") instanceof String id
                        && turn != null && turn.equals(metadata.get("chat_input_turn"))
                        && metadata.get("chat_input_hash") instanceof String
                        && metadata.get("chat_input_accepted_at") instanceof Number
                        && ("input-" + id + "-0").equals(message.getId()))
                    return supplements.add(id) ? message : null;
                return inputs.remove(message.getId(), Stage.APPLIED) ? message : null;
            }
            default -> { }
        }
        return null;
    }

    private boolean matches(SessionEvent event) {
        return Objects.equals(run, event.executionRunId()) && Objects.equals(turn, event.turnId());
    }
}
