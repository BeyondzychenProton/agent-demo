package com.beyondzy.demo.domain.knowledge;

import com.baomidou.mybatisplus.annotation.*;
import com.beyondzy.demo.domain.BaseAuditBean;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ai_knowledge_operation", autoResultMap = true)
public class KnowledgeOperationBean extends BaseAuditBean {
    @TableId(type = IdType.AUTO)
    @Schema(description = "操作流水主键")
    private Long id;
    @Schema(description = "平台知识库主键")
    private Long knowledgeBaseId;
    @Schema(description = "操作人平台账号")
    private Long actorId;
    @Schema(description = "操作类型")
    private String operationType;
    @Schema(description = "操作后配置版本")
    private Long revision;
    @Schema(description = "配置前后差异和受影响的 Skill ID，禁止原文和凭据")
    private String changesJson;
}
