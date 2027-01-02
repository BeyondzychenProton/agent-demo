package com.beyondzy.demo.session;

import com.beyondzy.demo.contract.ApprovalDisplayConfig;
import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.contract.ApprovalPresentation.*;
import com.beyondzy.demo.enums.mcp.McpProvider;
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
            rows.put("备注", String.valueOf(result.getOrDefault("meetingNote", result.getOrDefault("remark", "无"))));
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

    record Display(String name,String impact,boolean booking,boolean cancel) {
        List<Action> actions(List<String> missing) {
            String modifyReason = cancel ? missing.isEmpty()
                    ? "用户需要选择其他会议，请查询我的会议列表并等待用户选择新的目标，不要自动再次申请取消原会议。"
                    : "请先在本轮查询我的会议列表，按原预约编号补齐会议主题、时间、会议室和参会人，再重新发起取消工具审批；查询不到目标时停止取消。"
                    : "用户要求修改本次操作，请回到聊天询问修改内容，等待补充后再提交新审批，不要重复申请相同操作。";
            return List.of(new Action("approve", booking ? "确认预约" : cancel ? "确认取消预约" : "确认执行", "approve", ""),
                    new Action("modify", cancel ? missing.isEmpty() ? "选择其他会议" : "补齐会议详情" : missing.isEmpty() ? "修改信息" : "补齐信息", "reject", modifyReason),
                    new Action("abandon", cancel ? "保留预约" : "放弃本次操作", "reject", "用户放弃本次操作，请结束办理，不再申请执行。"));
        }
    }

    static Display decorate(ToolUseBlock call,String turn,List<SessionEvent> facts,Map<String,String> identity,Settings settings,
                            boolean legacy,Map<String,String> participantNames,List<Field> fields,Set<String> covered,List<String> missing) {
        var config=settings.config();
        var args=call.getInput()==null?Map.<String,Object>of():call.getInput();
        String source=identity.getOrDefault("sourceToolKey",call.getName());
        String name=config.operationName().isBlank()?source:config.operationName();
        String impact=config.impactText();
        boolean meeting = legacy || McpProvider.MANTIANXING.code().equals(identity.get("serviceKey"));
        String canonical = source.replace('.', '_');
        boolean booking = meeting && canonical.equals("room_reserve");
        boolean cancel = meeting && canonical.equals("meeting_cancel");
        if (booking || cancel) {
            covered.addAll(List.of("/requestId", "/meetingId"));
            var businessCall = ToolUseBlock.builder().id(call.getId()).name(canonical).input(args).build();
            var payload = (Map<?, ?>) MeetingApprovalSummary.payload(businessCall, turn, facts, participantNames);
            var summary = new LinkedHashMap<String, String>();
            if (payload.get("approvalSummary") instanceof Map<?, ?> values)
                values.forEach((k, v) -> summary.put(String.valueOf(k), String.valueOf(v)));
            String start = summary.remove("开始时间"), end = summary.remove("结束时间"), duration = summary.remove("时长");
            if (start != null) summary.put("时间", timeLine(start, end, duration));
            Map<String, List<String>> paths = Map.of("会议主题", List.of("/meetingTheme"), "会议室", List.of("/roomId"),
                    "时间", List.of("/startTime", "/durationMinutes"), "参会人", List.of("/attendeePhones"),
                    "备注", List.of(args.containsKey("meetingNote")?"/meetingNote":"/remark"));
            var querySources = facts.stream().filter(f -> Objects.equals(turn, f.turnId()) && "tool/result".equals(f.type()))
                    .map(f -> new Source("query", f.seq(), "")).toList();
            for (String label : List.of("会议主题", "会议室", "时间", "参会人", "备注")) {
                String value = summary.get(label);
                if (value == null || label.equals("备注") && (value.isBlank() || value.equals("无") || value.equals("null"))) continue;
                var used = paths.getOrDefault(label, List.of()).stream().filter(p -> args.containsKey(ApprovalDisplayConfig.key(p))).toList();
                covered.addAll(used);
                var refs = new ArrayList<Source>();
                used.forEach(p -> refs.add(new Source("argument", null, p)));
                refs.addAll(querySources);
                fields.add(new Field("business:" + label, label, value, used, List.copyOf(refs)));
            }
            if (config.operationName().isBlank()) name = booking ? "会议室预约" : "取消会议预约";
            if (cancel) {
                if (Boolean.TRUE.equals(payload.get("approvalSummaryIncomplete"))) missing.add("尚未获取这场会议的完整详情，请先补齐信息再确认取消。");
                if (impact.isBlank()) impact = "即将取消以下会议，确认后将释放该会议室时段。";
            }
        }
        return new Display(name,impact,booking,cancel);
    }

    private static String timeLine(String start, String end, String duration) {
        String begin = start.replace("（北京时间）", ""), finish = end;
        try {
            var input = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
            var a = java.time.LocalDateTime.parse(begin, input);
            var b = java.time.LocalDateTime.parse(end, input);
            begin = a.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            finish = b.format(java.time.format.DateTimeFormatter.ofPattern(a.toLocalDate().equals(b.toLocalDate()) ? "HH:mm" : "yyyy-MM-dd HH:mm"));
        } catch (RuntimeException ignored) { /* 非标准时间保持原值，不猜测时区或结束时间。 */ }
        return begin + (finish == null ? "" : "–" + finish) + (duration == null ? "" : " · " + duration) + "（北京时间）";
    }

    /** 只解释已知会议协议；通用 completed 不等于业务成功。 */
    static String outcome(ApprovalPresentation presentation, Object result) {
        if (presentation == null) return null;
        if (!"legacy-reconstructed".equals(presentation.origin()) && !McpProvider.MANTIANXING.code().equals(presentation.toolIdentity().get("serviceKey"))) return null;
        String tool = presentation.toolIdentity().getOrDefault("sourceToolKey", presentation.toolIdentity().getOrDefault("registeredName", "")).replace('.', '_');
        if (!Set.of("room_reserve", "meeting_cancel").contains(tool)) return null;
        if (result instanceof String text && (text.startsWith("{") || text.startsWith("["))) {
            try { return outcome(presentation, JsonUtils.getJsonCodec().fromJson(text, Object.class)); }
            catch (RuntimeException ignored) { return null; }
        }
        if (result instanceof Map<?, ?> map) {
            if ("CREATED".equals(map.get("status"))) return "预约已创建，待核验";
            if ("CANCELLED".equals(map.get("status"))) return "预约已取消";
            if ("VERIFIED".equals(map.get("status")) && Boolean.TRUE.equals(map.get("verified"))) return "预约已核验";
            for (Object value : map.values()) { String found = outcome(presentation, value); if (found != null) return found; }
        }
        if (result instanceof List<?> list) for (Object value : list) { String found = outcome(presentation, value); if (found != null) return found; }
        return null;
    }
}
