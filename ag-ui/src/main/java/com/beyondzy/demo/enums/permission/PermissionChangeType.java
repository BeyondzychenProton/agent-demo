package com.beyondzy.demo.enums.permission;

import io.swagger.v3.oas.annotations.media.Schema;

/** 权限管理历史的封闭分类，ALL 仅用于筛选。 */
@Schema(description = "权限管理历史分类")
public enum PermissionChangeType {
    @Schema(description = "全部变更类型")
    ALL("全部变更类型"),
    @Schema(description = "个人权限变更")
    USER("个人权限变更"),
    @Schema(description = "部门授权变更")
    DEPARTMENT("部门授权变更"),
    @Schema(description = "通讯录同步变更")
    DIRECTORY("通讯录同步变更");
    private final String description;

    PermissionChangeType(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
