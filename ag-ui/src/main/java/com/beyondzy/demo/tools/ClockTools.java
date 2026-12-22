package com.beyondzy.demo.tools;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.util.JsonUtils;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * 读取当前时间。空时区按 Asia/Shanghai。非法时区返回错误文本，不把异常抛出聊天。
 *
 * <p>只读且可并发。脚本和技能文件都不由本工具执行。
 */
public final class ClockTools {
    private static final String DEFAULT_ZONE = "Asia/Shanghai";

    @Tool(
            name = "get_current_time",
            description = "读取当前日期、时间和星期。返回 JSON，包含 datetime（带偏移的 ISO-8601 时间）、timezone 和 dayOfWeek（中文星期）。"
                    + "回答星期几时直接使用 dayOfWeek。timezone 留空时使用 Asia/Shanghai，不要传给 get_current_user。",
            readOnly = true,
            concurrencySafe = true)
    public Mono<ToolResultBlock> getCurrentTime(
            @ToolParam(name = "timezone", description = "IANA 时区，例如 Asia/Shanghai 或 UTC。留空则使用 Asia/Shanghai。")
            String timezone) {
        return Mono.fromCallable(() -> ToolResultBlock.text(format(timezone, Instant.now())));
    }

    static String format(String timezone, Instant instant) {
        String requested = timezone == null ? "" : timezone.trim();
        String zoneId = requested.isEmpty() ? DEFAULT_ZONE : requested;
        try {
            // 日期和星期取自同一个当地时间，避免跨午夜或跨时区时不一致。
            ZonedDateTime local = instant.atZone(ZoneId.of(zoneId));
            return JsonUtils.getJsonCodec().toJson(Map.of(
                    "datetime", local.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    "timezone", zoneId,
                    "dayOfWeek", local.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.SIMPLIFIED_CHINESE)));
        } catch (DateTimeException error) {
            return "无效时区: " + zoneId;
        }
    }
}
