package com.beyondzy.demo.enums.chat;

import io.swagger.v3.oas.annotations.media.Schema;

/** HTML产物不可用的封闭原因码。 */
@Schema(description = "HTML产物不可用原因")
public enum HtmlArtifactReason {
    @Schema(description = "能力未启用") disabled("能力未启用"),
    @Schema(description = "输入无效") invalid_input("输入无效"),
    @Schema(description = "产物配额不足") quota_exceeded("产物配额不足"),
    @Schema(description = "产物存储不可用") storage_unavailable("产物存储不可用"),
    @Schema(description = "会话不可用") session_unavailable("会话不可用"),
    @Schema(description = "幂等内容冲突") idempotency_conflict("幂等内容冲突");

    private final String description;
    HtmlArtifactReason(String description) { this.description = description; }
    public String description() { return description; }
}
