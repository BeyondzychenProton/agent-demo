package com.beyondzy.demo.contract;

import io.swagger.v3.oas.annotations.media.Schema;

/** 回答可引用的原始工具结果，身份与归属由宿主核对。 */
@Schema(description = "回答引用的原始工具结果")
public record ToolResultSource(
        @Schema(description = "原工具卡片条目标识") String sourceItemId,
        @Schema(description = "真实工具调用标识") String toolCallId,
        @Schema(description = "来源轮次") String turnId,
        @Schema(description = "注册工具名") String name,
        @Schema(description = "工具执行状态，不表示业务成功") String status,
        @Schema(description = "原始工具返回") Object result) {}
