package com.beyondzy.demo.enums.chat;

import io.swagger.v3.oas.annotations.media.Schema;

/** UI生成指导的接受模式。 */
@Schema(description = "UI生成指导的接受模式")
public enum OpenUiGenerationMode {
    @Schema(description = "接受完整目录指导") INLINE("inline", "接受完整目录指导"),
    @Schema(description = "接受按需目录指导") ON_DEMAND("on-demand", "接受按需目录指导"),
    @Schema(description = "不接受UI指导") DISABLED("disabled", "不接受UI指导");
    private final String code;
    private final String description;
    OpenUiGenerationMode(String code, String description) { this.code = code; this.description = description; }
    public String code() { return code; }
    public String description() { return description; }
    public static OpenUiGenerationMode fromCode(String code) {
        for (var value : values()) if (value.code.equals(code)) return value;
        throw new IllegalArgumentException("不支持的UI生成模式");
    }
}
