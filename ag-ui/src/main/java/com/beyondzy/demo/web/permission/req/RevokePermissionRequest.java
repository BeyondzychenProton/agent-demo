package com.beyondzy.demo.web.permission.req;

import io.swagger.v3.oas.annotations.media.Schema;

/** 撤销部门规则时携带版本和变更原因。 */
@Schema(description = "撤销部门授权请求")
public record RevokePermissionRequest(
        @Schema(description = "配置版本") String expectedRevision,
        @Schema(description = "变更原因") String reason) {}
