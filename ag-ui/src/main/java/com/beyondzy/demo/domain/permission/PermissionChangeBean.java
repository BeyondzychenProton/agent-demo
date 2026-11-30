package com.beyondzy.demo.domain.permission;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.beyondzy.demo.domain.BaseAuditBean;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

/** 与权限写入在同一事务提交的操作记录。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("app_permission_change")
@Schema(description = "权限变更记录")
public class PermissionChangeBean extends BaseAuditBean {
    @TableId(type = IdType.AUTO)
    @Schema(description = "变更记录主键")
    private Long id;

    @Schema(description = "操作者本地主键，系统迁移为空")
    private Long actorId;

    @Schema(description = "操作者姓名快照")
    private String actorName;

    @Schema(description = "USER个人配置或DEPARTMENT部门授权")
    private String changeType;

    @Schema(description = "操作名称")
    private String action;

    @Schema(description = "变更对象")
    private String target;

    @Schema(description = "变更原因")
    private String reason;

    @Schema(description = "变更前的权限配置JSON，不含认证凭证")
    private String beforeJson;

    @Schema(description = "变更后的权限配置JSON，不含认证凭证")
    private String afterJson;
}
