package com.beyondzy.demo.domain.chat;

import com.baomidou.mybatisplus.annotation.*;
import com.beyondzy.demo.domain.BaseAuditBean;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 独立保存已发布内容，原会话新增消息不会改变快照。 */
@Data @EqualsAndHashCode(callSuper = true) @TableName("chat_share")
@Schema(description = "独立保存已发布内容，原会话新增消息不会改变快照。")
public class ChatShareBean extends BaseAuditBean {
    @TableId(type = IdType.INPUT) @Schema(description = "分享主键") private String id;
    @Schema(description = "创建者") private String userId;
    @Schema(description = "来源会话") private String threadId;
    @Schema(description = "随机访问凭证") private String shareKey;
    @Schema(description = "已发布内容快照") private String snapshotJson;
    @Schema(description = "ACTIVE有效、REVOKED停止") private String status;
    @Schema(description = "并发修订号") private Long revision;
    @Schema(description = "幂等发布编号") private String requestId;
}
