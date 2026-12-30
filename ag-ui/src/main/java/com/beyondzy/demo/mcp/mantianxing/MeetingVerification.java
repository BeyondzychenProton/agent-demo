package com.beyondzy.demo.mcp.mantianxing;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;

/** 只从同一笔获批预约构建只读核验参数。无可靠映射时不猜测参会人和时间。 */
public final class MeetingVerification {
    private static final DateTimeFormatter BEIJING = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> RANGE = Set.of("meetingId","phones","startTime","endTime");

    private MeetingVerification() {}

    private static boolean type(Map<?,?> fields, String name, String expected) {
        return fields.get(name) instanceof Map<?,?> field && expected.equals(field.get("type"));
    }

    private static boolean positive(Object value) {
        return value instanceof Number n && n.toString().matches("[1-9][0-9]*");
    }

    private static String endTime(Map<String,Object> args) {
        if (!(args.get("startTime") instanceof String start) || start.length() != 19
                || !positive(args.get("durationMinutes"))) return null;
        try {
            var begin = LocalDateTime.parse(start,BEIJING);
            if (begin.getYear() < 1) return null;
            var end = begin.plusMinutes(Long.parseLong(args.get("durationMinutes").toString()));
            return end.getYear() > 9999 ? null : end.format(BEIJING);
        } catch (NumberFormatException | DateTimeException | ArithmeticException invalid) {
            return null;
        }
    }

    private static boolean participants(Object value) {
        return value instanceof List<?> phones && !phones.isEmpty()
                && phones.stream().allMatch(p -> p instanceof String s && s.matches("[+]?[0-9]{7,20}"))
                && new HashSet<>(phones).size() == phones.size();
    }

    /** 同一份判断用于岗位审批、恢复和最终发送。错误不带原始参数。 */
    public static List<String> bookingIssues(Map<String,Object> args) {
        if (args == null) return List.of("缺少原预约参数");
        var issues = new ArrayList<String>();
        if (!positive(args.get("roomId"))) issues.add("请确认会议室");
        if (!(args.get("meetingTheme") instanceof String theme) || theme.isBlank()) issues.add("请补充会议主题");
        if (!(args.get("requestId") instanceof String key) || key.isBlank()) issues.add("缺少有效的预约请求标识");
        if (!participants(args.get("attendeePhones"))) issues.add("请核对参会人，名单不能为空、重复或含无效号码");
        if (endTime(args) == null) issues.add("请核对北京时间和会议时长，时长须为正整数分钟");
        return List.copyOf(issues);
    }

    public static Map<String,Object> arguments(Map<String,Object> schema, String meeting, Map<String,Object> approved) {
        if (!(schema.get("properties") instanceof Map<?,?> fields)
                || !(schema.getOrDefault("required",List.of()) instanceof List<?> required)
                || !(type(fields,"meetingId","integer") || type(fields,"meetingId","string"))) return Map.of();
        try {
            Object id = type(fields,"meetingId","integer") ? Long.valueOf(meeting) : meeting;
            if (required.isEmpty() || required.equals(List.of("meetingId"))) return Map.of("meetingId",id);
            if (required.size()!=RANGE.size() || !new HashSet<>(required).equals(RANGE)
                    || !type(fields,"startTime","string") || !type(fields,"endTime","string")
                    || !type(fields,"phones","array") || !type((Map<?,?>)fields.get("phones"),"items","string")
                    || !participants(approved.get("attendeePhones"))) return Map.of();
            String end = endTime(approved);
            if (end == null) return Map.of();
            return Map.of("meetingId",id,"phones",List.copyOf((List<?>)approved.get("attendeePhones")),
                    "startTime",approved.get("startTime"),"endTime",end);
        } catch (NumberFormatException invalid) {
            return Map.of();
        }
    }
}
