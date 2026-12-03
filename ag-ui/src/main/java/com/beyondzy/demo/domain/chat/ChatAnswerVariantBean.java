package com.beyondzy.demo.domain.chat;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.baomidou.mybatisplus.annotation.*;
import com.beyondzy.demo.domain.BaseAuditBean;
import io.swagger.v3.oas.annotations.media.Schema;

/** 回答附加业务数据，不属于可重建投影。 */
@Schema(description = "回答附加业务数据，不属于可重建投影。")
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("chat_answer_variant")
public class ChatAnswerVariantBean extends BaseAuditBean {
    @TableId(type = IdType.INPUT)
    @Schema(description = "版本或生成请求标识")
    private String id;
    @Schema(description = "当前用户")
    private String userId;
    @Schema(description = "会话标识")
    private String threadId;
    @Schema(description = "原始最终回答标识")
    private String messageId;
    @Schema(description = "原任务标识")
    private String turnId;
    @Schema(description = "幂等请求编号")
    private String requestId;
    @Schema(description = "日志截止水位")
    private Long sourceSeq;
    @Schema(description = "原回答指纹")
    private String sourceHash;
    @Schema(description = "生成模型")
    private String modelName;
    @Schema(description = "PENDING RUNNING COMPLETED FAILED")
    private String status;
    @Schema(description = "生成正文")
    private String body;
    @Schema(description = "失败说明")
    private String error;
}
