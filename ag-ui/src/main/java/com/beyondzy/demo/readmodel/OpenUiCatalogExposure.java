package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.config.chat.OpenUiPolicy;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.util.*;

/** 在Web响应副本中摘要化保留名称的内部目录，保留原日志与事件配对。 */
public final class OpenUiCatalogExposure {
    private record Call(String turn, String id) {}
    private final Set<Call> calls = new HashSet<>();
    public static boolean internal(String name) { return OpenUiPolicy.TOOL_NAME.equals(name); }
    public static Map<String, Object> summary(Object result) {
        var value = new LinkedHashMap<String, Object>(); value.put("notice", "界面规范记录，仅供平台表达与恢复");
        Object data = result;
        if (data instanceof String text) try { data = JsonUtils.getJsonCodec().fromJson(text, Map.class); } catch (RuntimeException ignored) { data = null; }
        if (data instanceof Map<?, ?> map) for (String key : List.of("status", "uiVersion", "catalogRevision", "sha256", "reasonCode")) {
            if (map.get(key) instanceof String text && text.length() <= 100 && text.matches("[A-Za-z0-9_.:-]+")) value.put(key, text);
        }
        return Map.copyOf(value);
    }
    /** Seed from the authoritative call records when an SSE subscription starts after a tool call. */
    public OpenUiCatalogExposure seed(ChatHistory.Snapshot snapshot) { copy(snapshot); return this; }
    public Object copy(Object value) {
        Object tree = JsonUtils.getJsonCodec().fromJson(JsonUtils.getJsonCodec().toJson(value), Object.class);
        collect(tree, ""); return clean(tree, "", false);
    }
    public SessionEvent event(SessionEvent event) {
        Object tree = JsonUtils.getJsonCodec().fromJson(JsonUtils.getJsonCodec().toJson(event.data()), Object.class);
        collect(tree, Objects.toString(event.turnId(), ""));
        @SuppressWarnings("unchecked") var data = (Map<String, Object>) clean(tree, Objects.toString(event.turnId(), ""), false);
        return new SessionEvent(event.schemaVersion(), event.eventId(), event.seq(), event.occurredAt(), event.type(), event.executionRunId(), event.turnId(), event.required(), JsonUtils.getJsonCodec().toJson(data));
    }
    private void collect(Object tree, String turn) {
        if (tree instanceof List<?> list) { list.forEach(v -> collect(v, turn)); return; }
        if (!(tree instanceof Map<?, ?> map)) return;
        String actual = Objects.toString(map.get("turnId"), turn);
        if (("tool_use".equals(map.get("type")) || "tool_result".equals(map.get("type"))) && internal(Objects.toString(map.get("name"), "")))
            calls.add(new Call(actual, Objects.toString(map.get("id"), "")));
        if (map.get("call") instanceof Map<?, ?> call && internal(Objects.toString(call.get("name"), "")))
            calls.add(new Call(actual, Objects.toString(call.get("id"), "")));
        // Do not discover identities inside untrusted tool output or model metadata.
        for (String key : List.of("items", "messages", "message", "content", "call")) if (map.containsKey(key)) collect(map.get(key), actual);
        for (String key : List.of("result", "chunk")) if (map.get(key) instanceof Map<?, ?> result && "tool_result".equals(result.get("type"))) collect(result, actual);
    }
    private Object clean(Object tree, String turn, boolean internalParent) {
        if (tree instanceof List<?> list) return list.stream().map(v -> clean(v, turn, internalParent)).toList();
        if (!(tree instanceof Map<?, ?> map)) return tree;
        String actual = Objects.toString(map.get("turnId"), turn);
        String id = Objects.toString(map.get("toolCallId"), Objects.toString(map.get("id"), ""));
        boolean selected = internalParent || calls.contains(new Call(actual, id));
        if (map.get("call") instanceof Map<?, ?> call) selected |= internal(Objects.toString(call.get("name"), ""));
        var result = new LinkedHashMap<String, Object>();
        for (var entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey()); Object value = entry.getValue();
            if (selected && "output".equals(key)) value = List.of(Map.of("type", "text", "text", ReadModelStore.json(summary(null))));
            else if (selected && "progress".equals(key)) value = List.of();
            else value = clean(value, actual, selected && Set.of("result", "chunk").contains(key));
            result.put(key, value);
        }
        return result;
    }
}
