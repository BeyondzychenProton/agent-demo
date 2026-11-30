package com.beyondzy.demo.domain.skill;

import com.baomidou.mybatisplus.annotation.*;
import com.beyondzy.demo.domain.BaseAuditBean;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

/** 只追加的管理操作快照，不记录业务工具调用。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_skill_operation")
@Schema(description = "技能管理变更记录")
public class SkillOperationBean extends BaseAuditBean {
    @TableId(type = IdType.AUTO)
    @Schema(description = "记录主键")
    private Long id;

    @Schema(description = "技能标识")
    private String skillName;

    @Schema(description = "关联版本")
    private Long versionId;

    @Schema(description = "管理动作代码")
    private String action;

    @Schema(description = "操作人标识")
    private Long actorId;

    @Schema(description = "操作当时的姓名")
    private String actorName;

    @Schema(description = "变更前配置快照")
    private String beforeJson;

    @Schema(description = "变更后配置快照")
    private String afterJson;
}
