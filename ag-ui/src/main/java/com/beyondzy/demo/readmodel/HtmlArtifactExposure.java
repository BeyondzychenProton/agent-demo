package com.beyondzy.demo.readmodel;

import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.util.*;

/** 文件及 HTML 工具的展示出口边界；只操作副本，原始日志和恢复检查点保持不变。 */
public final class HtmlArtifactExposure {
    public static final String TOOL_NAME = "save_html_artifact";
    private record Call(String turn, String id) {}
    private final Map<Call, String> names = new HashMap<>();
    private String currentId = "";
    private String currentTurn = "";
    private String currentModel = "";
    public static boolean internal(String name) {
        return TOOL_NAME.equals(name) || office(name);
    }
    static boolean office(String name) {
        return name != null && com.beyondzy.demo.config.chat.FileTurnMiddleware.TOOLS.contains(name);
    }
    public static boolean unknown(String name) { return name == null || name.isBlank() || "unknown".equals(name) || name.startsWith("__"); }
    public static Map<String, Object> summary() { return Map.of("notice", "可视化产物仅通过授权接口读取"); }

    /** 只公开固定格式的收据元数据，标题和摘要仍由授权读取接口交付。 */
    public static Map<String, Object> summary(Object value) {
        if (value instanceof String text) {
            try { value = ReadModelStore.decode(text, Map.class); } catch (RuntimeException ignored) { return summary(); }
        }
        if (!(value instanceof Map<?, ?> map) || !"saved".equals(map.get("status"))
                || !(map.get("artifactId") instanceof String id) || !id.matches("[0-9a-f]{32}")
                || !(map.get("sha256") instanceof String hash) || !hash.matches("[0-9a-f]{64}")
                || !(map.get("bytes") instanceof Number bytes) || bytes.longValue() < 1 || bytes.longValue() > 262144) return summary();
        return Map.of("status", "saved", "artifactId", id, "sha256", hash, "bytes", bytes.longValue());
    }

    private static Map<String, Object> outputSummary(Object output) {
        if (output instanceof List<?> list && list.size() == 1 && list.getFirst() instanceof Map<?, ?> block)
            return summary(block.get("text"));
        return summary();
    }

    public HtmlArtifactExposure seed(Object snapshot) { copy(snapshot); return this; }

    public Object copy(Object value) {
        Object tree = JsonUtils.getJsonCodec().fromJson(ReadModelStore.json(value), Object.class);
        collect(tree, "");
        return clean(tree, "", false);
    }

    public SessionEvent event(SessionEvent event) {
        Object tree = JsonUtils.getJsonCodec().fromJson(ReadModelStore.json(event.data()), Object.class);
        String turn = Objects.toString(event.turnId(), "");
        String model = Objects.toString(event.data().get("modelCallId"), "");
        if (!turn.equals(currentTurn) || (!model.isBlank() && !model.equals(currentModel))) currentId = "";
        currentTurn = turn;
        if (!model.isBlank()) currentModel = model;
        if ("tool/dispatch".equals(event.type())) {
            String id = Objects.toString(event.data().get("toolCallId"), "");
            String name = Objects.toString(event.data().get("name"), "");
            if (!id.isBlank() && !unknown(name)) names.put(new Call(turn, id), name);
        }
        collect(tree, turn);
        return new SessionEvent(event.schemaVersion(), event.eventId(), event.seq(), event.occurredAt(),
                event.type(), event.executionRunId(), event.turnId(), event.required(), ReadModelStore.json(clean(tree, turn, false)));
    }

    private void collect(Object value, String turn) {
        if (value instanceof List<?> list) { list.forEach(v -> collect(v, turn)); return; }
        if (!(value instanceof Map<?, ?> map)) return;
        String actual = Objects.toString(map.get("turnId"), turn);
        if (Set.of("tool_use", "tool_result", "tool-card").contains(Objects.toString(map.get("type"), Objects.toString(map.get("kind"), "")))) {
            String name = Objects.toString(map.get("name"), "");
            String id = Objects.toString(map.get("toolCallId"), Objects.toString(map.get("id"), ""));
            if (!id.isBlank() && !name.isBlank() && !name.startsWith("__")) names.put(new Call(actual, id), name);
        }
        // 只从协议结构发现身份，业务工具结果里的同名字符串不构成工具身份。
        for (String key : List.of("items", "view", "messages", "message", "content", "call", "chunk", "result", "item", "pendingInteractions", "pending", "data")) {
            Object nested = map.get(key);
            if ((key.equals("result") || key.equals("chunk")) && nested instanceof Map<?, ?> result
                    && !result.containsKey("type") && !result.containsKey("content")) continue;
            collect(nested, actual);
        }
    }

    private Object clean(Object value, String turn, boolean forced) {
        if (value instanceof List<?> list) return list.stream().map(v -> clean(v, turn, forced)).toList();
        if (!(value instanceof Map<?, ?> map)) return value;
        String actual = Objects.toString(map.get("turnId"), turn);
        String id = Objects.toString(map.get("toolCallId"), Objects.toString(map.get("id"), ""));
        String type = Objects.toString(map.get("type"), Objects.toString(map.get("kind"), ""));
        if ("tool_use".equals(type)) {
            if (id.isBlank()) id = currentId; else currentId = id;
        }
        boolean use = "tool_use".equals(type);
        boolean fileTool = office(Objects.toString(map.get("name"), "")) || office(names.get(new Call(actual, id)));
        boolean selected = forced || internal(Objects.toString(map.get("name"), "")) || internal(names.get(new Call(actual, id)));
        if (map.get("call") instanceof Map<?, ?> call) {
            String name = Objects.toString(call.get("name"), "");
            fileTool |= office(name);
            selected |= internal(name) || ("tool".equals(type) && unknown(name));
        }
        if ("tool-card".equals(type) && unknown(Objects.toString(map.get("name"), ""))) selected = true;
        boolean unknownUse = use && !names.containsKey(new Call(actual, id));
        var result = new LinkedHashMap<String, Object>();
        for (var entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey()); Object field = entry.getValue();
            if ("chat_files_v1".equals(key)) continue;
            if ("metadata".equals(key) && field instanceof Map<?, ?> metadata && metadata.containsKey("chat_files_v1")) {
                var safe = new LinkedHashMap<>(metadata);
                safe.remove("chat_files_v1");
                field = safe;
            }
            if ((selected || unknownUse) && Set.of("input", "arguments", "payload", "metadata").contains(key)) field = Map.of();
            else if ((selected || unknownUse) && key.equals("content") && (use || field instanceof String)) field = "{}";
            else if (selected && Set.of("text", "textContent", "exception", "failure").contains(key)) field = null;
            else if (selected && key.equals("output")) field = List.of(Map.of("type", "text", "text", ReadModelStore.json(fileTool ? officeNotice() : outputSummary(field))));
            else if (selected && Set.of("error", "progress", "reason").contains(key)) field = null;
            else if (fileTool && Set.of("result", "chunk").contains(key) && !isBlock(field)) field = officeNotice();
            else if (selected && key.equals("result") && !isBlock(field)) field = summary(field);
            else if (selected && key.equals("hitl")) field = null;
            else if (key.equals("result") && !isBlock(field)) { /* 普通业务结果保持原样。 */ }
            else if (Set.of("items", "view", "messages", "message", "content", "call", "chunk", "result", "item", "pendingInteractions", "pending", "data").contains(key)) field = clean(field, actual, selected && Set.of("result", "chunk", "content").contains(key));
            result.put(key, field);
        }
        return result;
    }

    static Map<String, Object> officeNotice() { return Map.of("notice", "文件操作详情已隐藏"); }

    private static boolean isBlock(Object value) { return value instanceof Map<?, ?> map && map.containsKey("type"); }
}
