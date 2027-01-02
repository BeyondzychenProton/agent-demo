package com.beyondzy.demo.readmodel;

import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionInbox;
import java.util.*;

/** 从双日志投影命令阶段，区分已接收、排队、执行和终态；不重新扫描历史任务。 */
public final class CommandProjection {
    public record Command(String commandId, String turnId, String runId, String status, String reason, Long acceptedAt,
                          String messageId, String preview) {
        Command(String id,String turn,String run,String status,String reason,Long acceptedAt) {
            this(id,turn,run,status,reason,acceptedAt,null,null);
        }
        public boolean busy() { return Set.of("queued", "running", "finishing", "processing").contains(status); }
    }
    public record Checkpoint(List<Command> commands, Map<String, String> runEnds) {}
    private final LinkedHashMap<String, Command> commands = new LinkedHashMap<>();
    private final Map<String, String> runEnds = new HashMap<>();

    public void execution(SessionEvent event) {
        if (event.type().equals("inbox/applied") && event.data().get("commandIds") instanceof List<?> ids) {
            for (Object id : ids) {
                var command = commands.get(id);
                if (command != null && "processing".equals(command.status())
                        && Objects.equals(command.turnId(),event.turnId()))
                    commands.put(command.commandId(),new Command(command.commandId(),command.turnId(),
                            event.executionRunId(),"applied",null,command.acceptedAt()));
            }
        }
        if (event.type().equals("run/end")) runEnds.put(event.executionRunId(), String.valueOf(event.data().get("status")));
    }

    private static String preview(String text) {
        return text.codePointCount(0,text.length())<=80 ? text : text.substring(0,text.offsetByCodePoints(0,80))+"…";
    }

    public void inbox(SessionEvent event) {
        switch (event.type()) {
            case "inbox/accepted" -> {
                var command = event.payload(SessionInbox.Command.class);
                if ("steer".equals(command.kind()) && command.messages().size()==1
                        && command.id().equals(command.messages().getFirst().getMetadata().get("chat_input_request")))
                    commands.putIfAbsent(command.id(),new Command(command.id(),command.turnId(),null,
                            "processing",null,event.occurredAt(),command.messages().getFirst().getId(),
                            preview(command.messages().getFirst().getTextContent())));
                if (command.execution()) commands.putIfAbsent(command.id(),
                        new Command(command.id(), command.turnId(), null, "queued", null, event.occurredAt()));
            }
            case "inbox/opened" -> {
                // 同一 turn 的审批续跑会有新命令，仅关联尚未开启执行的命令。
                for (var entry : commands.entrySet()) {
                    var command = entry.getValue();
                    if (Objects.equals(command.turnId(), event.turnId()) && command.status().equals("queued")) {
                        entry.setValue(new Command(command.commandId(), command.turnId(), event.executionRunId(), "running", null, command.acceptedAt()));
                        break;
                    }
                }
            }
            case "inbox/closed" -> commands.replaceAll((id, command) ->
                    Objects.equals(command.runId(), event.executionRunId()) && command.busy()
                            ? new Command(id, command.turnId(), command.runId(), "finishing", null, command.acceptedAt()) : command);
            case "inbox/rejected" -> {
                String id = String.valueOf(event.data().get("commandId"));
                var command = commands.get(id);
                String reason = String.valueOf(event.data().get("reason"));
                if (reason.codePointCount(0, reason.length()) > 128)
                    reason = reason.substring(0, reason.offsetByCodePoints(0, 128)) + "…";
                if (command != null) commands.put(id, new Command(id, command.turnId(), command.runId(),
                        "rejected", reason, command.acceptedAt()));
            }
            default -> { }
        }
    }

    public Checkpoint checkpoint() {
        commands.replaceAll((id, command) -> command.runId() != null && runEnds.containsKey(command.runId())
                && command.busy() ? new Command(id, command.turnId(), command.runId(), runEnds.get(command.runId()), null, command.acceptedAt()) : command);
        // 保留所有未完成命令及最近64个已收口回执，避免普通多轮会话使状态体无限增长。
        int settled = (int) commands.values().stream().filter(command -> !command.busy()).count();
        var iterator = commands.values().iterator();
        while (settled > 64 && iterator.hasNext()) if (!iterator.next().busy()) { iterator.remove(); settled--; }
        var runs = new HashSet<String>();
        commands.values().forEach(command -> { if (command.runId() != null) runs.add(command.runId()); });
        runEnds.keySet().retainAll(runs);
        return new Checkpoint(List.copyOf(commands.values()), Map.copyOf(runEnds));
    }

    public void restore(Checkpoint checkpoint) {
        checkpoint.commands().forEach(command -> commands.put(command.commandId(), command));
        runEnds.putAll(checkpoint.runEnds());
    }
}
