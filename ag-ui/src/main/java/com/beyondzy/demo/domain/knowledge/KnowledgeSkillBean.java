package com.beyondzy.demo.domain.knowledge;

import com.baomidou.mybatisplus.annotation.*;
import com.beyondzy.demo.domain.BaseAuditBean;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ai_knowledge_skill", autoResultMap = true)
public class KnowledgeSkillBean extends BaseAuditBean {
    @TableId(type = IdType.AUTO)
    @Schema(description = "绑定主键")
    private Long id;
    @Schema(description = "平台知识库主键")
    private Long knowledgeBaseId;
    @Schema(description = "稳定的 agentscope_skills.id")
    private Long skillId;
}
