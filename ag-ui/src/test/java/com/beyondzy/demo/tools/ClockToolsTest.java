package com.beyondzy.demo.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** 当前时间工具：空时区用上海偏移，非法时区返回错误文本。 */
class ClockToolsTest {

    @Test
    void blankZoneUsesShanghaiOffset() throws Exception {
        for (String zone : new String[]{null, "", "   "}) {
            JsonNode result = JSON.readTree(text(zone));
            assertEquals("Asia/Shanghai", result.required("timezone").asText());
            assertTrue(result.required("datetime").asText().endsWith("+08:00"));
            assertTrue(result.required("dayOfWeek").asText().matches("星期[一二三四五六日]"));
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void utcUsesZeroOffset() throws Exception {
        String text = JSON.readTree(text("UTC")).required("datetime").asText();
        assertTrue(text.endsWith("Z") || text.endsWith("+00:00"), text);
    }

    @Test
    void shanghaiTuesdayAfternoon() throws Exception {
        JsonNode result = JSON.readTree(ClockTools.format(null, Instant.parse("2026-12-22T06:40:00Z")));
        assertEquals("2026-12-22T14:40:00+08:00", result.required("datetime").asText());
        assertEquals("星期二", result.required("dayOfWeek").asText());
    }

    @Test
    void weekdayFollowsLocalMidnight() throws Exception {
        Instant instant = Instant.parse("2026-12-21T16:00:00Z");
        assertEquals("星期二", JSON.readTree(ClockTools.format("Asia/Shanghai", instant)).required("dayOfWeek").asText());
        assertEquals("星期一", JSON.readTree(ClockTools.format("UTC", instant)).required("dayOfWeek").asText());
    }

    @Test
    void invalidZoneReturnsErrorText() {
        String text = text("Not/AZone");
        assertTrue(text.contains("Not/AZone"), text);
        assertFalse(text.contains("+08:00"), text);
    }

    private static String text(String zone) {
        ToolResultBlock result = new ClockTools().getCurrentTime(zone).block();
        return ((TextBlock) result.getOutput().get(0)).getText();
    }
}
