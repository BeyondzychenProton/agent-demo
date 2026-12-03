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
@TableName("chat_answer_feedback")
public class ChatAnswerFeedbackBean extends BaseAuditBean {
    @TableId(type = IdType.INPUT)
    @Schema(description = "反馈标识")
    private String id;
    @Schema(description = "当前用户")
    private String userId;
    @Schema(description = "会话标识")
    private String threadId;
    @Schema(description = "原回答标识")
    private String messageId;
    @Schema(description = "original或重写版本ID")
    private String versionKey;
    @Schema(description = "up/down/空")
    private String rating;
    @Schema(description = "点踩原因")
    private String reason;
    @Schema(description = "并发修订号")
    private Long revision;
}
