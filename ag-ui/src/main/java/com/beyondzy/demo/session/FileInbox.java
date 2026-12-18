package com.beyondzy.demo.session;

import io.agentscope.core.session.SessionInbox;
import io.agentscope.core.session.SessionLog;
import java.util.*;

/** 每次从原生双日志重建附件占用，不缓存命令状态。 */
record FileInbox(List<SessionInbox.Command> commands, Set<String> rejected, Set<String> started) {
    static final String KEY = "chat_files_v1";

    static FileInbox read(SessionLog log) {
        var snapshot = new SessionInbox(log).snapshot();
        var started = new HashSet<String>();
        for (var event : log.scan(0, log.head().seq())) {
            if ("inbox/started".equals(event.type()) && "submit".equals(event.data().get("kind")))
                started.add(Objects.requireNonNull((String) event.data().get("commandId")));
        }
        return new FileInbox(snapshot.commands(), snapshot.rejected().keySet(), started);
    }

    /** 清理和占用只在存在启动拒绝时才需要回看执行日志。 */
    static Set<String> occupied(SessionLog log) {
        var snapshot = new SessionInbox(log).snapshot();
        if (!snapshot.rejected().isEmpty()) return read(log).occupied();
        return new FileInbox(snapshot.commands(), Set.of(), Set.of()).occupied();
    }

    static List<String> input(SessionInbox.Command command) {
        if (!"submit".equals(command.kind())) throw new IllegalStateException("COMMAND_KIND_MISMATCH");
        for (var msg : command.messages()) {
            var meta = msg.getMetadata();
            if (meta == null || !meta.containsKey(KEY)) continue;
            if (!(meta.get(KEY) instanceof Map<?, ?> data) || !(data.get("attachment_ids") instanceof List<?> ids)
                    || ids.isEmpty() || ids.stream().anyMatch(v -> !(v instanceof String)))
                throw new IllegalStateException("INVALID_ATTACHMENT_SNAPSHOT");
            return ids.stream().map(String.class::cast).toList();
        }
        return List.of();
    }

    Set<String> occupied() {
        Set<String> ids = new HashSet<>();
        for (var command : commands) {
            if (!"submit".equals(command.kind())) continue;
            if (rejected.contains(command.id()) && !started.contains(command.id())) continue;
            ids.addAll(input(command));
        }
        return ids;
    }

    List<String> original(String turn) {
        var matches = commands.stream().filter(c -> "submit".equals(c.kind()) && turn.equals(c.turnId())).toList();
        if (matches.size() != 1 || !started.contains(matches.getFirst().id()))
            throw new IllegalStateException("ORIGINAL_SUBMIT_NOT_STARTED");
        return input(matches.getFirst());
    }
}
