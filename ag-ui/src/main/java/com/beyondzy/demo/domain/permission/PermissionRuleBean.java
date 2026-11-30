package com.beyondzy.demo.domain.permission;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.beyondzy.demo.domain.BaseAuditBean;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

/** 一个Skill向多个部门授予的使用权限。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("app_permission_rule")
@Schema(description = "部门Skill授权规则")
public class PermissionRuleBean extends BaseAuditBean {
    @TableId(type = IdType.AUTO)
    @Schema(description = "规则主键")
    private Long id;

    @Schema(description = "已发布Skill主键")
    private Long skillId;

    @Schema(description = "部门来源ID字符串数组JSON")
    private String departmentIdsJson;

    @Schema(description = "变更原因")
    private String reason;
}
