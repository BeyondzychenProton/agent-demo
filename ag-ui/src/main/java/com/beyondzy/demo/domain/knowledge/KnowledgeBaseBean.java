package com.beyondzy.demo.domain.knowledge;

import com.baomidou.mybatisplus.annotation.*;
import com.beyondzy.demo.domain.BaseAuditBean;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ai_knowledge_base", autoResultMap = true)
public class KnowledgeBaseBean extends BaseAuditBean {
    @TableId(type = IdType.AUTO)
    @Schema(description = "平台知识库主键")
    private Long id;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    @Schema(description = "平台不可变标识")
    private String kbKey;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    @Schema(description = "目录地址规范化摘要，区分服务实例")
    private String sourceKey;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    @Schema(description = "RAGFlow 源租户标识")
    private String tenantId;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    @Schema(description = "RAGFlow 源库标识")
    private String datasetId;
    @Schema(description = "最近成功读取的源库名")
    private String name;
    @Schema(description = "源库描述快照")
    private String description;
    @Schema(description = "源文档数，未知为空")
    private Long documentCount;
    @Schema(description = "源库更新时间")
    private LocalDateTime sourceUpdatedAt;
    @Schema(description = "最近成功读取源元数据时间")
    private LocalDateTime refreshedAt;
    @Schema(description = "AVAILABLE 可用，UNAVAILABLE 确认不可见")
    private String sourceStatus;
    @TableField("is_refresh_failed")
    @Schema(description = "最近一次刷新是否失败")
    private Boolean refreshFailed;
    @Schema(description = "来源快照并发校验版本")
    private Long snapshotVersion;
    @TableField("is_adopted")
    @Schema(description = "是否仍纳管")
    private Boolean adopted;
    @TableField("is_enabled")
    @Schema(description = "本地开关，仍需允许规则才可访问")
    private Boolean enabled;
    @Schema(description = "本地配置版本，刷新来源不递增")
    private Long revision;
    @Schema(description = "首次纳管人")
    private Long createdBy;
    @Schema(description = "最后配置人")
    private Long updatedBy;
}
