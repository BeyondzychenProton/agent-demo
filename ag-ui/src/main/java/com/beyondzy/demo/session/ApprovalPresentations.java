package com.beyondzy.demo.session;

import com.beyondzy.demo.contract.ApprovalDisplayConfig;
import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.contract.ApprovalPresentation.*;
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
        var fields = new ArrayList<Field>();
        var covered = new HashSet<String>();
        var missing = new ArrayList<String>();
        var presentation=MeetingApprovalSummary.decorate(call,turn,facts,identity,settings,legacy,participantNames,
                fields,covered,missing);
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
        return new ApprovalPresentation(1, legacy ? "legacy-reconstructed" : "snapshot", legacy ? null : Instant.now().toString(),
                call.getId(), turn, Map.copyOf(identity), settings.version(), presentation.name(), presentation.impact(), List.copyOf(ordered),
                !missing.isEmpty(), List.copyOf(missing), presentation.actions(missing));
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
                        || saved.missingDetails() == null || saved.toolIdentity() == null
                        || saved.actions().stream().map(Action::id).distinct().count()!=saved.actions().size()
                        || saved.actions().stream().anyMatch(action -> !switch(action.id()) {
                            case "approve" -> "approve".equals(action.decision());
                            case "modify","abandon" -> "reject".equals(action.decision());
                            default -> false;
                        }))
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

    public static String outcome(ApprovalPresentation presentation,Object result) {
        return MeetingApprovalSummary.outcome(presentation,result);
    }
}
