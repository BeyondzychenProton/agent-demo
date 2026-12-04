package com.beyondzy.demo.enums.chat;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;

/** 文本输出状态；completed 本身不代表最终回答。 */
@Schema(description = "文本输出状态；completed 本身不代表最终回答。")
public enum MessageCompletion {
    @Schema(description = "输出中")
    STREAMING("streaming", "输出中"),
    @Schema(description = "完整")
    COMPLETED("completed", "完整"),
    @Schema(description = "不完整")
    INCOMPLETE("incomplete", "不完整");

    private final String code;
    private final String description;
    MessageCompletion(String code, String description) { this.code = code; this.description = description; }
    @JsonValue public String code() { return code; }
    public String description() { return description; }
    @JsonCreator public static MessageCompletion fromCode(String code) {
        for (var value : values()) if (value.code.equals(code)) return value;
        throw new IllegalArgumentException("未知文本输出状态：" + code);
    }
}
