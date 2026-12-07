package com.beyondzy.demo.enums.mcp;

import io.swagger.v3.oas.annotations.media.Schema;

/** 管理员配置的工具调用确认策略，与工具读写属性独立。 */
@Schema(description = "调用审批策略：ASK 需要审批，AUTO 无需审批")
public enum McpApprovalPolicy {
    @Schema(description = "需要审批")
    ASK("需要审批"),
    @Schema(description = "无需审批")
    AUTO("无需审批");

    private final String description;

    McpApprovalPolicy(String description) { this.description = description; }

    public String description() { return description; }
}
