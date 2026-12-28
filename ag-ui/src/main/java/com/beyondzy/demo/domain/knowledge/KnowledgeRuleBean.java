package com.beyondzy.demo.domain.knowledge;

import com.baomidou.mybatisplus.annotation.*;
import com.beyondzy.demo.domain.BaseAuditBean;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ai_knowledge_rule", autoResultMap = true)
public class KnowledgeRuleBean extends BaseAuditBean {
    @TableId(type = IdType.AUTO)
    @Schema(description = "授权规则主键")
    private Long id;
    @Schema(description = "平台知识库主键")
    private Long knowledgeBaseId;
    @Schema(description = "ALLOW 允许，EXCLUDE 排除")
    private String effect;
    @Schema(description = "ALL 全员，DEPARTMENT 部门，USER 人员，ROLE 角色")
    private String subjectType;
    @Schema(description = "全员固定空串，其余为部门来源 ID、平台用户 ID 或角色编码")
    private String subjectId;
    @TableField("is_include_children")
    @Schema(description = "部门是否含下级，排除部门固定包含")
    private Boolean includeChildren;
}
