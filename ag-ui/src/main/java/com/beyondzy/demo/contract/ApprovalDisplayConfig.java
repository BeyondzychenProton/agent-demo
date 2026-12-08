package com.beyondzy.demo.contract;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 工具共享的可选展示配置，不改变调用参数、权限和审批策略。 */
@Schema(description = "工具审批展示配置")
public record ApprovalDisplayConfig(int schemaVersion, String operationName, String impactText, List<Field> fields) {
    @Schema(description = "按列表顺序展示的参数标签配置")
    public record Field(String path, String label, boolean hideWhenEmpty) {}

    public static ApprovalDisplayConfig defaults() { return new ApprovalDisplayConfig(1, "", "", List.of()); }

    public static ApprovalDisplayConfig parse(Object value) {
        if (value == null) return defaults();
        if (!(value instanceof Map<?, ?> map) || !Set.of("schemaVersion", "operationName", "impactText", "fields").containsAll(map.keySet()))
            throw new IllegalArgumentException("展示配置字段无效");
        if (!(map.get("schemaVersion") instanceof Number n) || n.intValue() != 1 || n.doubleValue() != 1)
            throw new IllegalArgumentException("展示配置版本必须为 1");
        String name = text(map.get("operationName"), 128), impact = text(map.get("impactText"), 1000);
        Object raw = map.get("fields");
        if (!(raw instanceof List<?> list) || list.size() > 100) throw new IllegalArgumentException("展示字段最多 100 项");
        var paths = new java.util.HashSet<String>();
        var fields = new java.util.ArrayList<Field>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> field) || !Set.of("path", "label", "hideWhenEmpty").containsAll(field.keySet()))
                throw new IllegalArgumentException("展示字段配置无效");
            String path = text(field.get("path"), 512), label = text(field.get("label"), 128);
            // 首期只配置顶层输入属性；嵌套值保持完整 JSON 展示，不执行表达式。
            if (!path.matches("/(?:[^/~]|~[01])+") || !paths.add(path) || !(field.get("hideWhenEmpty") instanceof Boolean hide))
                throw new IllegalArgumentException("字段路径须为唯一的顶层 JSON Pointer");
            fields.add(new Field(path, label, hide));
        }
        return new ApprovalDisplayConfig(1, name, impact, List.copyOf(fields));
    }

    public static String pointer(String key) { return "/" + key.replace("~", "~0").replace("/", "~1"); }
    public static String key(String pointer) { return pointer.substring(1).replace("~1", "/").replace("~0", "~"); }
    private static String text(Object value, int max) {
        if (value == null) return "";
        if (!(value instanceof String s) || s.length() > max) throw new IllegalArgumentException("展示文案类型或长度无效");
        return s.strip();
    }
}
