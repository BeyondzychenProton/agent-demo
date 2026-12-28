package com.beyondzy.demo.config.skill;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionRecorder;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.util.JsonUtils;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class SkillTurnTest {
    private static final String TOOL = "ragflow_retrieval_mcp";
    private static final String TURN = "turn";
    private static final Map<String, Object> QUESTION = Map.of("question", "原问题");

    @Test void concurrentUsersDoNotShareSelectionOrCounters() {
        var first = CompletableFuture.supplyAsync(() -> run("1", "quote"));
        var second = CompletableFuture.supplyAsync(() -> run("2", "delivery"));
        assertEquals("quote_" + SkillJdbc.SOURCE, first.join().candidates().getFirst().skillId());
        assertEquals("delivery_" + SkillJdbc.SOURCE, second.join().candidates().getFirst().skillId());
        assertTrue(first.join().allowCorrection().getAsBoolean());
        assertTrue(first.join().allowCorrection().getAsBoolean());
        assertFalse(first.join().allowCorrection().getAsBoolean());
        assertTrue(second.join().allowCorrection().getAsBoolean());
    }

    private SkillTurn.Call run(String user, String name) {
        var ctx = context(user);
        var state = new SkillTurn(ctx, TOOL, name);
        ctx.put(SkillTurn.class, state);
        var request = call("same", TOOL, QUESTION);
        state.begin(List.of(request), null);
        return SkillTurn.forCall(ctx, request);
    }

    @Test void onlyCommittedOriginalBatchRestoresIdentityAndCorrectionBudget() {
        var ctx = context("1");
        var state = new SkillTurn(ctx, TOOL, null);
        ctx.put(SkillTurn.class, state);
        var load = call("load", "load_skill_through_path", Map.of("path", "SKILL.md",
                "skillId", "quote_" + SkillJdbc.SOURCE));
        var wrong = call("wrong", TOOL, QUESTION);
        var pending = call("ask", TOOL, QUESTION);
        state.restore(List.of(request(1, load), result(2, load, ToolResultBlock.text("ok").withState(ToolResultState.SUCCESS)),
                request(3, wrong), result(4, wrong, ToolResultBlock.of(ToolResultBlock.error("显示文案").getOutput(),
                        Map.of(SkillTurn.CORRECTION, true)).withState(ToolResultState.ERROR)), request(5, pending)));
        state.begin(List.of(pending), null);
        var evidence = SkillTurn.forCall(ctx, pending);
        assertEquals(11, evidence.candidates().getFirst().platformId());
        assertEquals(load.getInput().get("skillId"), evidence.candidates().getFirst().skillId());
        assertTrue(evidence.allowCorrection().getAsBoolean());
        assertFalse(evidence.allowCorrection().getAsBoolean());
        assertNull(SkillTurn.forCall(ctx, wrong));
        var incomplete = new SkillTurn(ctx, TOOL, null);
        ctx.put(SkillTurn.class, incomplete);
        incomplete.restore(List.of(request(1, load), request(2, pending)));
        incomplete.begin(List.of(pending), null);
        assertNull(SkillTurn.forCall(ctx, pending));
    }

    private RuntimeContext context(String user) {
        var recorder = mock(SessionRecorder.class);
        when(recorder.turnId()).thenReturn(TURN);
        var quote = new AgentSkill("quote", "报价", "正文", Map.of(), SkillJdbc.SOURCE);
        var delivery = new AgentSkill("delivery", "交付", "正文", Map.of(), SkillJdbc.SOURCE);
        return RuntimeContext.builder().userId(user).sessionId("same")
                .put(SessionRecorder.TURN_ID_KEY, TURN).put(SessionRecorder.CONTEXT_KEY, recorder)
                .put(VersionedSkillRepository.Snapshot.class, new VersionedSkillRepository.Snapshot(
                        List.of(quote, delivery), Map.of("quote", 11L, "delivery", 22L))).build();
    }

    private ToolUseBlock call(String id, String name, Map<String, Object> args) {
        return ToolUseBlock.builder().id(id).name(name).input(args)
                .content(JsonUtils.getJsonCodec().toJson(args)).build();
    }

    private SessionEvent request(int seq, ToolUseBlock call) {
        return event(seq, "tool/requested", Map.of("messageId", "batch-" + seq, "call", call, "toolCallId", call.getId()));
    }

    private SessionEvent result(int seq, ToolUseBlock call, ToolResultBlock result) {
        var msg = Msg.builder().role(MsgRole.TOOL).content(result.withIdAndName(call.getId(), call.getName())).build();
        return event(seq, "tool/result", Map.of("message", msg));
    }

    private SessionEvent event(int seq, String type, Map<String, Object> data) {
        return new SessionEvent(1, "e" + seq, seq, 1, type, "run", TURN, true, JsonUtils.getJsonCodec().toJson(data));
    }
}
