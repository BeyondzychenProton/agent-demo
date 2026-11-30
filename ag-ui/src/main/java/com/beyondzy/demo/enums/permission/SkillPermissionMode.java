package com.beyondzy.demo.enums.permission;

import io.swagger.v3.oas.annotations.media.Schema;

/** 个人配置优先于部门授权，未设置时跟随部门。 */
@Schema(description = "个人Skill权限模式")
public enum SkillPermissionMode {
    @Schema(description = "跟随部门授权")
    INHERIT("跟随部门授权"),
    @Schema(description = "个人授予使用权限")
    GRANT("个人授予使用权限"),
    @Schema(description = "个人排除使用权限")
    DENY("个人排除使用权限");

    private final String description;

    SkillPermissionMode(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
