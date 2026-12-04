package com.beyondzy.demo.enums.chat;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;

/** 助手消息的用途，由已提交日志确认，与文本是否输出结束独立。 */
@Schema(description = "助手消息的用途，由已提交日志确认，与文本是否输出结束独立。")
public enum MessagePurpose {
    @Schema(description = "用途尚未确认")
    UNCONFIRMED("unconfirmed", "用途尚未确认"),
    @Schema(description = "过程说明")
    COMMENTARY("commentary", "过程说明"),
    @Schema(description = "最终输出")
    FINAL("final", "最终输出");

    // 保留既有小写协议码；final 是 Java 关键字，因此显式映射 Java 常量名。
    private final String code;
    private final String description;
    MessagePurpose(String code, String description) { this.code = code; this.description = description; }
    @JsonValue public String code() { return code; }
    public String description() { return description; }
    @JsonCreator public static MessagePurpose fromCode(String code) {
        for (var value : values()) if (value.code.equals(code)) return value;
        throw new IllegalArgumentException("未知消息用途：" + code);
    }
}
