package com.beyondzy.demo.session;

import com.beyondzy.demo.contract.ApprovalDisplayConfig;
import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.contract.ApprovalPresentation.*;
import com.beyondzy.demo.enums.mcp.McpProvider;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.time.Instant;
import java.util.*;

/** 通用字段覆盖、固定操作及会议事实补充；不执行工具，也不从当前配置重写历史。 */
public final class ApprovalPresentations {
    private ApprovalPresentations() {}

    public static ApprovalPresentation create(ToolUseBlock call, String turn, List<SessionEvent> facts,
            Map<String, String> identity, Map<String, Object> schema, Settings settings, boolean legacy) {
        return create(call, turn, facts, identity, schema, settings, legacy, Map.of());
    }

    public static ApprovalPresentation create(ToolUseBlock call, String turn, List<SessionEvent> facts,
            Map<String, String> identity, Map<String, Object> schema, Settings settings, boolean legacy,
            Map<String, String> participantNames) {
        var config = settings.config();
        var args = call.getInput() == null ? Map.<String, Object>of() : call.getInput();
        String source = identity.getOrDefault("sourceToolKey", call.getName());
        String name = config.operationName().isBlank() ? source : config.operationName();
        var fields = new ArrayList<Field>();
        var covered = new HashSet<String>();
        var missing = new ArrayList<String>();
        String impact = config.impactText();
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
                    "备注", List.of("/remark"));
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
        Object props = schema.get("properties");
        Map<?, ?> properties = props instanceof Map<?, ?> m ? m : Map.of();
        if (schema.get("required") instanceof List<?> required) for (Object key : required)
            if (key instanceof String s && !args.containsKey(s)) missing.add("缺少必填参数：" + label(properties, s));
        for (var field : config.fields()) {
            String key = ApprovalDisplayConfig.key(field.path());
            if (!args.containsKey(key) || covered.contains(field.path())) continue;
            add(fields, covered, key, args.get(key), field.label().isBlank() ? label(properties, key) : field.label(), field.hideWhenEmpty());
        }
        args.forEach((key, value) -> {
            if (!covered.contains(ApprovalDisplayConfig.pointer(key))) add(fields, covered, key, value, label(properties, key), true);
        });
        var ordered = new ArrayList<Field>();
        var placed = new HashSet<String>();
        for (var configured : config.fields()) for (var row : fields) {
            if (!row.coveredArgumentPaths().contains(configured.path()) || !placed.add(row.key())) continue;
            ordered.add(new Field(row.key(), configured.label().isBlank() ? row.label() : configured.label(),
                    row.displayValue(), row.coveredArgumentPaths(), row.sourceRefs()));
        }
        for (var row : fields) if (placed.add(row.key())) ordered.add(row);
        if (ordered.size() > 100) {
            int remaining = ordered.size() - 100;
            ordered = new ArrayList<>(ordered.subList(0, 100));
            ordered.add(new Field("remaining", "其他参数", "另有 " + remaining + " 项参数未在摘要中展示", List.of(), List.of()));
        }
        String modifyReason = cancel ? missing.isEmpty()
                ? "用户需要选择其他会议，请查询我的会议列表并等待用户选择新的目标，不要自动再次申请取消原会议。"
                : "请先在本轮查询我的会议列表，按原预约编号补齐会议主题、时间、会议室和参会人，再重新发起取消工具审批；查询不到目标时停止取消。"
                : "用户要求修改本次操作，请回到聊天询问修改内容，等待补充后再提交新审批，不要重复申请相同操作。";
        var actions = List.of(new Action("approve", booking ? "确认预约" : cancel ? "确认取消预约" : "确认执行", "approve", ""),
                new Action("modify", cancel ? missing.isEmpty() ? "选择其他会议" : "补齐会议详情" : missing.isEmpty() ? "修改信息" : "补齐信息", "reject", modifyReason),
                new Action("abandon", cancel ? "保留预约" : "放弃本次操作", "reject", "用户放弃本次操作，请结束办理，不再申请执行。"));
        return new ApprovalPresentation(1, legacy ? "legacy-reconstructed" : "snapshot", legacy ? null : Instant.now().toString(),
                call.getId(), turn, Map.copyOf(identity), settings.version(), name, impact, List.copyOf(ordered),
                !missing.isEmpty(), List.copyOf(missing), actions);
    }

    public static ApprovalPresentation read(ToolUseBlock call, String turn, List<SessionEvent> facts) {
        Object raw = call.getMetadata().get(ApprovalPresentation.METADATA_KEY);
        if (raw != null || call.getMetadata().containsKey(ApprovalPresentation.METADATA_VERSION_KEY)) {
            try {
                if (!(call.getMetadata().get(ApprovalPresentation.METADATA_VERSION_KEY) instanceof Number version)
                        || version.intValue() != 1) throw new IllegalArgumentException("审批快照版本标识无效");
                var saved = JsonUtils.getJsonCodec().convertValue(raw, ApprovalPresentation.class);
                if (saved.schemaVersion() != 1 || !Objects.equals(call.getId(), saved.toolCallId())
                        || !Objects.equals(turn, saved.turnId()) || saved.fields() == null || saved.actions() == null
                        || saved.missingDetails() == null || saved.toolIdentity() == null)
                    throw new IllegalArgumentException("审批展示快照与原调用不一致");
                return saved;
            } catch (RuntimeException invalid) {
                var fallback = create(call, turn, List.of(), Map.of("registeredName", call.getName()), Map.of(), Settings.defaults(), false);
                return new ApprovalPresentation(1, "snapshot", null, call.getId(), turn, fallback.toolIdentity(), 0,
                        fallback.operationName(), "", fallback.fields(), true, List.of("审批展示快照不可读，请重新申请操作"), fallback.actions());
            }
        }
        return create(call, turn, facts, Map.of("registeredName", call.getName()), Map.of(), Settings.defaults(), true);
    }

    private static void add(List<Field> rows, Set<String> covered, String key, Object value, String label, boolean hide) {
        String path = ApprovalDisplayConfig.pointer(key);
        covered.add(path);
        if (hide && empty(value)) return;
        String text = value instanceof String s ? s : JsonUtils.getJsonCodec().toJson(value);
        if (text.length() > 2000) text = text.substring(0, 2000) + "…（内容较长，摘要已截断）";
        rows.add(new Field(path, label, text, List.of(path), List.of(new Source("argument", null, path))));
    }
    private static boolean empty(Object v) {
        return v == null || v instanceof String s && s.isBlank() || v instanceof Collection<?> c && c.isEmpty()
                || v instanceof Map<?, ?> m && m.isEmpty();
    }
    private static String label(Map<?, ?> properties, String key) {
        return properties.get(key) instanceof Map<?, ?> p && p.get("title") instanceof String s && !s.isBlank() ? s : key;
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
    public static String outcome(ApprovalPresentation presentation, Object result) {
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
