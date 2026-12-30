package com.beyondzy.demo.service.agent;

import io.agentscope.core.session.SessionEvent;
import java.util.*;

/** 仅计岗位原轮次。派发与结果按调用 ID 关联，不累加流式片段，也不把人工等待算作运行。 */
public record WorkUsage(int modelCalls, int reportedCalls, Long inputTokens, Long outputTokens, Long activeMillis) {
    static WorkUsage read(List<SessionEvent> facts) {
        Set<String> calls = new HashSet<>();
        Set<String> ended = new HashSet<>();
        int reported = 0;
        long input = 0, output = 0, elapsed = 0;
        String running = null;
        long start = 0;
        boolean timed = false, valid = true;
        for (var e : facts) {
            switch (e.type()) {
                case "run/start" -> {
                    if (running != null || e.executionRunId() == null) valid = false;
                    running = e.executionRunId();
                    start = e.occurredAt();
                }
                case "run/end" -> {
                    if (running == null || !running.equals(e.executionRunId()) || e.occurredAt() < start) valid = false;
                    else elapsed += e.occurredAt() - start;
                    running = null;
                    timed = true;
                }
                case "model/dispatch" -> {
                    if (e.data().get("modelCallId") instanceof String id) calls.add(id);
                }
                case "model/end" -> {
                    var data = e.data();
                    if (data.get("modelCallId") instanceof String id && calls.contains(id) && ended.add(id)
                            && data.get("usage") instanceof Map<?,?> usage
                            && usage.get("inputTokens") instanceof Integer in && in >= 0
                            && usage.get("outputTokens") instanceof Integer out && out >= 0) {
                        input += in;
                        output += out;
                        reported++;
                    }
                }
                default -> { }
            }
        }
        boolean complete = reported > 0 && reported == calls.size();
        return new WorkUsage(calls.size(),reported,complete ? input : null,complete ? output : null,
                valid && timed && running == null ? elapsed : null);
    }
}
