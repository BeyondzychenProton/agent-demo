package com.beyondzy.demo.web.permission.req;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/** 保存完整个人配置，版本防止覆盖他人修改。 */
@Schema(description = "个人权限保存请求")
public record SaveUserPermissionRequest(
        @Schema(description = "读取配置时的版本") String expectedRevision,
        @Schema(description = "平台角色：0普通员工 1平台管理员") String role,
        @Schema(description = "平台账号状态：0启用 1停用") String status,
        @Schema(description = "Skill ID到INHERIT、GRANT或DENY的完整映射") Map<String, String> overrides,
        @Schema(description = "变更原因（选填）", maxLength = 500) String reason) {
    public com.beyondzy.demo.service.permission.PermissionCommands.SaveUser command() {
        return new com.beyondzy.demo.service.permission.PermissionCommands.SaveUser(expectedRevision, role, status, overrides, reason);
    }
}
