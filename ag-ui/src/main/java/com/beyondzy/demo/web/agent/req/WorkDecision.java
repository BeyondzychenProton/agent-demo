package com.beyondzy.demo.web.agent.req;

import io.swagger.v3.oas.annotations.media.Schema;

/** 只接收对既有待办的答复。原始工具、参数和身份均来自服务端。 */
@Schema(description = "协作待办答复")
public record WorkDecision(
        @Schema(description = "专业岗位标识") String agentId,
        @Schema(description = "岗位工作会话标识") String workId,
        @Schema(description = "岗位执行轮次标识") String turnId,
        @Schema(description = "原待办请求标识") String requestId,
        @Schema(description = "答复动作", allowableValues = {"choose", "approve", "reject", "cancel"}) String action,
        @Schema(description = "员工选择的选项标识") String optionId,
        @Schema(description = "员工补充的选项内容") String otherText,
        @Schema(description = "审批理由") String reason) {}
