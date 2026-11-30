package com.beyondzy.demo.domain.skill;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.beyondzy.demo.domain.BaseAuditBean;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 归档保留技能身份、历史版本和引用。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_skill_lifecycle")
@Schema(description = "技能归档状态")
public class SkillLifecycleBean extends BaseAuditBean {
    public static final String ACTIVE = "0";
    public static final String ARCHIVED = "1";

    @TableId
    @Schema(description = "稳定技能标识")
    private String skillName;

    @Schema(description = "0 正常，1 已归档")
    private String archivedFlag;

    @Schema(description = "归档操作人")
    private Long archivedBy;

    @Schema(description = "最近归档时间")
    private LocalDateTime archivedAt;

    @Schema(description = "归档与恢复的并发版本")
    private Long revision;
}
