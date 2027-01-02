package com.beyondzy.demo.contract;

import io.agentscope.core.util.JsonUtils;
import io.swagger.v3.oas.annotations.media.Schema;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** 表单提交的有界展示摘要；原始正文仍是模型输入和完整核对依据。 */
public record UiSubmissionReceipt(int format, String action, int totalFields, List<Field> fields) {
    /** 回看通过原卡鉴权，摘要不复制模型定义的标签或用户值。 */
    public static UiSubmissionReceipt card(int size) {
        return new UiSubmissionReceipt(1,size==0?"已提交操作":"已提交表单（"+size+" 项）",Math.max(1,size),List.of());
    }
    public static final String METADATA_KEY = "chat_ui_submission";
    public record Field(String label, String value) {}
    public record Choice(@Schema(description = "选项原始值") String value, @Schema(description = "选项展示文字") String label) {}
    public record SpecField(@Schema(description = "表单字段名") String key, @Schema(description = "字段标签") String label,
                            @Schema(description = "选项展示映射") List<Choice> choices) {}
    public record Spec(@Schema(description = "展示格式版本") int format, @Schema(description = "当前表单字段说明") List<SpecField> fields) {}

    /** 仅使用原正文中的提交值生成摘要，客户端不能传入业务执行状态或替代值。 */
    public static UiSubmissionReceipt create(Spec spec, String text) {
        if (spec == null) return null;
        if (spec.format() != 1 || spec.fields() == null || spec.fields().size() > 16
                || bytes(JsonUtils.getJsonCodec().toJson(spec)) > 8192) throw new IllegalArgumentException("表单展示说明超出支持范围");
        var descriptors = new LinkedHashMap<String, SpecField>();
        for (var field : spec.fields()) {
            if (field == null || field.key() == null || !field.key().matches("[A-Za-z][A-Za-z0-9_-]{0,63}")
                    || field.label() == null || field.label().codePointCount(0, field.label().length()) > 65
                    || descriptors.putIfAbsent(field.key(), field) != null
                    || field.choices() != null && field.choices().size() > 32) throw new IllegalArgumentException("表单展示字段无效");
            if (field.choices() != null) for (var choice : field.choices()) {
                if (choice == null || choice.value() == null || choice.label() == null || choice.value().length() > 161 || choice.label().length() > 161)
                    throw new IllegalArgumentException("表单展示选项无效");
            }
        }
        int split = text.lastIndexOf("\n\n{");
        if (split < 1) return null;
        Map<?, ?> data;
        try { data = JsonUtils.getJsonCodec().fromJson(text.substring(split + 2), Map.class); }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("表单提交正文无效"); }
        if (data == null || data.keySet().stream().anyMatch(key -> !Set.of("form", "context").contains(key)))
            throw new IllegalArgumentException("表单提交正文无效");
        var fields = new ArrayList<Field>(); int total = 0;
        for (var group : data.entrySet()) {
            Map<?, ?> values = group.getValue() instanceof Map<?, ?> map ? map : Collections.singletonMap("", group.getValue());
            for (var entry : values.entrySet()) {
                if (++total > 200) throw new IllegalArgumentException("表单提交字段过多");
                if (fields.size() >= 16) continue;
                var descriptor = "form".equals(group.getKey()) ? descriptors.get(String.valueOf(entry.getKey())) : null;
                String label = descriptor == null || descriptor.label().isBlank() ? ("form".equals(group.getKey()) ? "条件" : "附带条件") + total : descriptor.label();
                fields.add(new Field(label, clip(valueText(entry.getValue(), descriptor == null ? null : descriptor.choices(), 0), 160)));
            }
        }
        if (total == 0) return null;
        var receipt = new UiSubmissionReceipt(1, clip(text.substring(0, split), 160), total, List.copyOf(fields));
        while (bytes(JsonUtils.getJsonCodec().toJson(receipt)) > 4096 && !fields.isEmpty()) {
            fields.removeLast(); receipt = new UiSubmissionReceipt(1, receipt.action(), total, List.copyOf(fields));
        }
        return receipt;
    }

    private static String valueText(Object value, List<Choice> choices, int depth) {
        if (value == null || "".equals(value)) return "未填写";
        if (depth > 8) return "已提交内容";
        if (value instanceof Boolean flag) return flag ? "是" : "否";
        if (value instanceof List<?> values) return values.isEmpty() ? "未选择" : String.join("、", values.stream().map(v -> valueText(v, choices, depth + 1)).toList());
        if (value instanceof Map<?, ?> map) {
            if (map.containsKey("from") || map.containsKey("to")) return valueText(map.get("from"), null, depth + 1) + " → " + valueText(map.get("to"), null, depth + 1);
            return "已提交 " + map.size() + " 项内容";
        }
        String raw = String.valueOf(value);
        if (choices != null) for (var choice : choices) if (raw.equals(choice.value())) return choice.label();
        return raw;
    }

    /** 历史缺少标记时保持普通消息；损坏的旧展示数据不阻断读模型恢复。 */
    public static UiSubmissionReceipt read(Map<String, Object> metadata) {
        try {
            Object value = metadata.get(METADATA_KEY);
            if (value == null) return null;
            var receipt = JsonUtils.getJsonCodec().convertValue(value, UiSubmissionReceipt.class);
            if (receipt.format() != 1 || receipt.action() == null || receipt.action().length() > 321 || receipt.fields() == null
                    || receipt.fields().size() > 16 || receipt.totalFields() < 1 || receipt.totalFields() > 200
                    || receipt.fields().size() > receipt.totalFields() || bytes(JsonUtils.getJsonCodec().toJson(receipt)) > 4096) return null;
            for (var field : receipt.fields()) if (field == null || field.label() == null || field.value() == null || field.label().length() > 129 || field.value().length() > 321) return null;
            return receipt;
        } catch (RuntimeException invalid) { return null; }
    }
    private static int bytes(String text) { return text.getBytes(StandardCharsets.UTF_8).length; }
    private static String clip(String text, int max) {
        return text.codePointCount(0, text.length()) > max ? text.substring(0, text.offsetByCodePoints(0, max)) + "…" : text;
    }
}
