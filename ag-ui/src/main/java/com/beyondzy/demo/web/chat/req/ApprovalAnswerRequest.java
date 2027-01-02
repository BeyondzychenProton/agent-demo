package com.beyondzy.demo.web.chat.req;


import io.swagger.v3.oas.annotations.media.Schema;

/** 审批答复。工具名和参数由服务端从原始请求恢复。 */
@Schema(description = "审批答复。")
public record ApprovalAnswerRequest(@Schema(description = "审批决定") String decision, @Schema(description = "答复说明") String reason,
        @Schema(description = "可选审批动作") String action, String decisionId, Long expectedVersion, Boolean reviewed) {
    public ApprovalAnswerRequest(String decision,String reason,String action) { this(decision,reason,action,null,null,null); }
    public ApprovalAnswerRequest(String decision, String reason) { this(decision, reason, null); }
}
