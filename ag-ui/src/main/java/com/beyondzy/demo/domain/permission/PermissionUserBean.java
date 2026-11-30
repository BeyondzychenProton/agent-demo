package com.beyondzy.demo.domain.permission;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.beyondzy.demo.domain.BaseAuditBean;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

/** 个人Skill配置；角色与停用状态存于app_user。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("app_permission_user")
@Schema(description = "个人Skill授权与排除")
public class PermissionUserBean extends BaseAuditBean {
    @TableId(type = IdType.INPUT)
    @Schema(description = "本地用户主键")
    private Long userId;

    @Schema(description = "Skill ID到GRANT或DENY的JSON映射")
    private String overridesJson;
}
