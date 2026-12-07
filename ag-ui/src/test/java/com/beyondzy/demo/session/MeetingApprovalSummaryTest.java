package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.core.message.ToolUseBlock;
import java.util.*;
import org.junit.jupiter.api.Test;

class MeetingApprovalSummaryTest {
    @Test void 摘要使用实际参数且不泄露完整手机号不改变执行参数() {
        var args = Map.<String, Object>of("meetingTheme", "验收", "roomId", 12,
                "startTime", "2026-12-08 23:30:00", "durationMinutes", 60,
                "attendeePhones", List.of("13812345678"));
        var call = ToolUseBlock.builder().name("room_reserve").input(args).build();
        var payload = (Map<?, ?>) MeetingApprovalSummary.payload(call, "turn", List.of());
        var summary = (Map<?, ?>) payload.get("approvalSummary");
        assertEquals("验收", summary.get("会议主题"));
        assertEquals("2026-12-09 00:30:00", summary.get("结束时间"));
        assertTrue(summary.get("参会人").toString().contains("138****5678"));
        assertFalse(call.getInput().containsKey("approvalSummary"));
        assertEquals(args, call.getInput());
    }
}
