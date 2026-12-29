package com.beyondzy.demo.web.permission.req;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 部门授权完整配置，预览不写库。 */
@Schema(description = "部门授权保存或预览请求")
public record SaveDepartmentPermissionRequest(
        @Schema(description = "读取配置时的版本") String expectedRevision,
        @Schema(description = "已发布Skill主键") String skillId,
        @Schema(description = "授权部门来源ID") List<String> departmentIds,
        @Schema(description = "变更原因（选填）", maxLength = 500) String reason) {
    public com.beyondzy.demo.service.permission.PermissionCommands.SaveDepartment command() {
        return new com.beyondzy.demo.service.permission.PermissionCommands.SaveDepartment(expectedRevision, skillId, departmentIds, reason);
    }
}
