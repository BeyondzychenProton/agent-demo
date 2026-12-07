package com.beyondzy.demo.domain.skill;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.beyondzy.demo.domain.BaseAuditBean;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 智能体技能绑定配置的修订记录。 */
@Schema(description = "智能体技能绑定配置的修订记录")
@TableName("ai_agent_skill_config")
@Data
@EqualsAndHashCode(callSuper = true)
public class AgentSkillConfigBean extends BaseAuditBean {
    @Schema(description = "主键")
    @TableId(type = IdType.AUTO)
    private Long id;
    @Schema(description = "智能体标识")
    private String agentId;
    @Schema(description = "绑定配置修订号")
    private Long revision;
    @Schema(description = "最近保存人")
    private Long updatedBy;
}
