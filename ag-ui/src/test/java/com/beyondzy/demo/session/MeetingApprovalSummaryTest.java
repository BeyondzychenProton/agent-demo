package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.util.*;
import org.junit.jupiter.api.Test;

class MeetingApprovalSummaryTest {
    private SessionEvent meetingList(String turn, Map<String, Object> meeting) {
        var output = Map.of("tool", "meeting.list_mine", "result", Map.of("status", "SUCCESS", "meetings", List.of(meeting)));
        var message = Msg.builder().role(MsgRole.TOOL).content(List.of(ToolResultBlock.text(JsonUtils.getJsonCodec().toJson(output)))).build();
        return new SessionEvent(1, "list", 1, 1, "tool/result", "run", turn, true,
                JsonUtils.getJsonCodec().toJson(Map.of("message", message)));
    }

    @Test void 取消摘要按实际预约编号匹配查询结果不混入其他会议() {
        var meeting = Map.<String, Object>of("meetingId", 377, "meetingTheme", "待取消会议", "startTime", "2026-12-08 10:00:00",
                "durationMinutes", 60, "roomName", "蒲公英会议室", "attendeeNames", List.of("测试用户"));
        var call = ToolUseBlock.builder().name("meeting_cancel").input(Map.of("meetingId", 377)).build();
        var payload = (Map<?, ?>) MeetingApprovalSummary.payload(call, "cancel", List.of(meetingList("cancel", meeting)));
        var summary = (Map<?, ?>) payload.get("approvalSummary");
        assertEquals("待取消会议", summary.get("会议主题"));
        assertEquals("2026-12-08 10:00:00（北京时间）", summary.get("开始时间"));
        assertEquals("蒲公英会议室", summary.get("会议室"));
        assertEquals("测试用户（1 人）", summary.get("参会人"));
        assertEquals(false, payload.get("approvalSummaryIncomplete"));
        var other = ToolUseBlock.builder().name("meeting_cancel").input(Map.of("meetingId", 999)).build();
        var unrelated = (Map<?, ?>) MeetingApprovalSummary.payload(other, "cancel", List.of(meetingList("cancel", meeting)));
        assertEquals(true, unrelated.get("approvalSummaryIncomplete"));
        assertFalse(((Map<?, ?>) unrelated.get("approvalSummary")).containsKey("会议主题"));
        assertFalse(call.getInput().containsKey("approvalSummary"));
    }

    @Test void 取消摘要不使用其他轮次的过期查询结果() {
        var call = ToolUseBlock.builder().name("meeting_cancel").input(Map.of("meetingId", 377)).build();
        var payload = (Map<?, ?>) MeetingApprovalSummary.payload(call, "cancel", List.of(meetingList("old", Map.of("meetingId", 377, "meetingTheme", "旧查询"))));
        assertEquals(true, payload.get("approvalSummaryIncomplete"));
    }

    @Test void 取消后的查询不会改写原审批摘要() {
        var target = meetingList("cancel", Map.of("meetingId", 377, "meetingTheme", "原会议", "roomName", "原会议室",
                "startTime", "2026-12-08 10:00:00", "durationMinutes", 60, "attendeeNames", List.of("测试用户")));
        var call = ToolUseBlock.builder().id("cancel").name("meeting_cancel").input(Map.of("meetingId", 377)).build();
        var request = new SessionEvent(1, "request", 2, 2, "interaction/requested", "run", "cancel", true,
                JsonUtils.getJsonCodec().toJson(Map.of("kind", "confirmation", "requestId", "cancel", "call",
                        Map.of("type", "tool_use", "id", "cancel", "name", "meeting_cancel", "input", call.getInput()))));
        var empty = Msg.builder().role(MsgRole.TOOL).content(List.of(ToolResultBlock.text(JsonUtils.getJsonCodec().toJson(
                Map.of("tool", "meeting.list_mine", "result", Map.of("status", "SUCCESS", "meetings", List.of())))))).build();
        var after = new SessionEvent(1, "after", 3, 3, "tool/result", "run", "cancel", true,
                JsonUtils.getJsonCodec().toJson(Map.of("message", empty)));
        var interaction = HitlService.project(List.of(target, request, after), List.of()).get("cancel");
        var payload = (Map<?, ?>) interaction.hitl().payload();
        assertEquals(false, payload.get("approvalSummaryIncomplete"));
        assertEquals("原会议", ((Map<?, ?>) payload.get("approvalSummary")).get("会议主题"));
    }
    @Test void 摘要使用实际参数且不泄露完整手机号不改变执行参数() {
        var args = Map.<String, Object>of("meetingTheme", "验收", "roomId", 12,
                "startTime", "2026-12-08 23:30:00", "durationMinutes", 60,
                "attendeePhones", List.of("13812345678"));
        var call = ToolUseBlock.builder().name("room_reserve").input(args).build();
        var payload = (Map<?, ?>) MeetingApprovalSummary.payload(call, "turn", List.of());
        var summary = (Map<?, ?>) payload.get("approvalSummary");
        assertEquals("验收", summary.get("会议主题"));
        assertEquals("2026-12-09 00:30:00", summary.get("结束时间"));
        assertEquals("姓名待确认（1 人）", summary.get("参会人"));
        assertFalse(summary.get("参会人").toString().contains("138"));
        assertFalse(call.getInput().containsKey("approvalSummary"));
        assertEquals(args, call.getInput());
    }
}
