package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ThreadTitleValidationTest {
    @Test void extractsPlainTextTitleLikeDeepSeekHarness() {
        assertEquals("会议室预约", ThreadTitleGenerator.parseTitle(" 会议室预约 "));
        assertEquals("会议室空闲查询", ThreadTitleGenerator.parseTitle("\n **会议室空闲查询**\n解释不属于标题"));
        assertEquals("会议室预约", ThreadTitleGenerator.parseTitle("***会议室预约***"));
        assertEquals("Meeting Room Availability Query", ThreadTitleGenerator.parseTitle("Meeting Room Availability Query"));
        for (String invalid : new String[] {"", "   \n", "```json\n{\"title\":\"预约\"}\n```",
                "{\"title\":\"预约\"}", "<think>不应展示的思考</think>", "预约\u001b[0m", "会".repeat(25)})
            assertThrows(RuntimeException.class, () -> ThreadTitleGenerator.parseTitle(invalid), invalid);
    }
}
