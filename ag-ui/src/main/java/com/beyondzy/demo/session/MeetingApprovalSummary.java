package com.beyondzy.demo.session;

import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.util.*;

/** 从冻结的写入参数与同轮查询事实生成审批摘要，不使用模型生成的摘要执行写入。 */
final class MeetingApprovalSummary {
    private MeetingApprovalSummary() {}

    static Object payload(ToolUseBlock call, String turn, List<SessionEvent> facts) {
        if (!Set.of("room_reserve", "meeting_cancel").contains(call.getName())) return call.getInput();
        var result = new LinkedHashMap<String, Object>(call.getInput());
        var rows = new LinkedHashMap<String, String>();
        var objects = new ArrayList<Map<?, ?>>();
        for (var fact : facts) if (Objects.equals(turn, fact.turnId()) && "tool/result".equals(fact.type()))
            collect(fact.data(), objects);
        if (call.getName().equals("meeting_cancel")) rows.put("预约编号", String.valueOf(result.get("meetingId")));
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
                    String name = String.valueOf(phone).replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2");
                    for (var object : objects) if (object.values().contains(phone)) {
                        for (String key : List.of("name", "userName", "realName", "displayName"))
                            if (object.get(key) instanceof String value) { name = value; break; }
                    }
                    names.add(name);
                }
                rows.put("参会人", String.join("、", names) + "（" + list.size() + " 人）");
            }
            rows.put("备注", String.valueOf(result.getOrDefault("remark", "无")));
        }
        result.put("approvalSummary", rows);
        return result;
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
