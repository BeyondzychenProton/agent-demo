package com.beyondzy.demo.session;

import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.util.*;

/** 从冻结的写入参数与同轮查询事实生成审批摘要，不使用模型生成的摘要执行写入。 */
final class MeetingApprovalSummary {
    private MeetingApprovalSummary() {}

    static Object payload(ToolUseBlock call, String turn, List<SessionEvent> facts) {
        return payload(call, turn, facts, Map.of());
    }

    static Object payload(ToolUseBlock call, String turn, List<SessionEvent> facts, Map<String, String> participantNames) {
        if (!Set.of("room_reserve", "meeting_cancel").contains(call.getName())) return call.getInput();
        var result = new LinkedHashMap<String, Object>(call.getInput());
        var rows = new LinkedHashMap<String, String>();
        var objects = new ArrayList<Map<?, ?>>();
        for (var fact : facts) if (Objects.equals(turn, fact.turnId()) && "tool/result".equals(fact.type()))
            collect(fact.data(), objects);
        if (call.getName().equals("meeting_cancel")) {
            cancellation(rows, result.get("meetingId"), objects);
            result.put("approvalSummaryIncomplete", !rows.keySet().containsAll(List.of("会议主题", "会议室", "开始时间", "结束时间", "参会人")));
        }
        else {
            rows.put("会议主题", String.valueOf(result.get("meetingTheme")));
            String room = "会议室 ID " + result.get("roomId");
            for (var object : objects) if (Objects.equals(String.valueOf(result.get("roomId")), String.valueOf(object.get("chamberId")))) {
                Object name = object.get("chamberName");
                if (name != null) room = name + "（" + object.get("chamberNumber") + "，" + object.get("place") + "）";
            }
            rows.put("会议室", room);
            rows.put("开始时间", String.valueOf(result.get("startTime")) + "（北京时间）");
            try {
                var start = java.time.LocalDateTime.parse(String.valueOf(result.get("startTime")), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
                rows.put("结束时间", start.plusMinutes(Long.parseLong(String.valueOf(result.get("durationMinutes")))).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
            } catch (RuntimeException ignored) { /* 未识别格式时保留原始开始时间和时长。 */ }
            rows.put("时长", result.get("durationMinutes") + " 分钟");
            Object phones = result.get("attendeePhones");
            if (phones instanceof List<?> list) {
                var names = new ArrayList<String>();
                for (Object phone : list) {
                    String name = "姓名待确认";
                    for (var object : objects) if (object.values().contains(phone)) {
                        for (String key : List.of("name", "userName", "realName", "displayName"))
                            if (object.get(key) instanceof String value) { name = value; break; }
                    }
                    name = participantNames.getOrDefault(String.valueOf(phone), name);
                    names.add(name);
                }
                rows.put("参会人", String.join("、", names) + "（" + list.size() + " 人）");
            }
            rows.put("备注", String.valueOf(result.getOrDefault("remark", "无")));
        }
        result.put("approvalSummary", rows);
        return result;
    }

    /** 只取本轮成功查询里与实际取消参数相同的预约，不使用助手文本或其他轮次的旧资料。 */
    private static void cancellation(Map<String, String> rows, Object meetingId, List<Map<?, ?>> objects) {
        Map<?, ?> target = null;
        for (var envelope : objects) {
            if (!"meeting.list_mine".equals(envelope.get("tool")) || !(envelope.get("result") instanceof Map<?, ?> body)
                    || !"SUCCESS".equals(body.get("status")) || !(body.get("meetings") instanceof List<?> meetings)) continue;
            // 后续分页不覆盖前页找到的目标；同页重新查询时以最新事实为准。
            if (!body.containsKey("pageNum") || "1".equals(String.valueOf(body.get("pageNum")))) target = null;
            for (Object value : meetings) if (value instanceof Map<?, ?> meeting && meetingId != null
                    && String.valueOf(meetingId).equals(String.valueOf(meeting.get("meetingId")))) target = meeting;
        }
        if (target != null) {
            putText(rows, "会议主题", target.get("meetingTheme"));
            putText(rows, "会议室", target.get("roomName"));
            if (target.get("startTime") instanceof String start) {
                rows.put("开始时间", start + "（北京时间）");
                try {
                    var format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
                    long minutes = Long.parseLong(String.valueOf(target.get("durationMinutes")));
                    if (minutes > 0) {
                        rows.put("结束时间", java.time.LocalDateTime.parse(start, format).plusMinutes(minutes).format(format));
                        rows.put("时长", minutes + " 分钟");
                    }
                } catch (RuntimeException ignored) { /* 不编造无效时间，详情标记为待补齐。 */ }
            }
            if (target.get("attendeeNames") instanceof List<?> names) {
                var display = names.stream().filter(String.class::isInstance).map(String.class::cast)
                        .filter(name -> !name.isBlank()).map(name -> name.replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2")).toList();
                if (!display.isEmpty()) rows.put("参会人", String.join("、", display) + "（" + display.size() + " 人）");
            }
        }
    }

    private static void putText(Map<String, String> rows, String label, Object value) {
        if (value instanceof String text && !text.isBlank()) rows.put(label, text);
    }

    private static void collect(Object value, List<Map<?, ?>> objects) {
        if (value instanceof Map<?, ?> map) { objects.add(map); map.values().forEach(v -> collect(v, objects)); }
        else if (value instanceof List<?> list) list.forEach(v -> collect(v, objects));
        else if (value instanceof String text && (text.startsWith("{") || text.startsWith("["))) {
            try { collect(JsonUtils.getJsonCodec().fromJson(text, Object.class), objects); }
            catch (RuntimeException ignored) { /* 非 JSON 文本不参与对象关联。 */ }
        }
    }
}
