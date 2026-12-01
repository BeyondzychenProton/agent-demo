package com.beyondzy.demo.service.permission;

import java.util.List;
import java.util.Map;

/** 权限业务输入，HTTP 请求在入口转换；版本和变更原因仍由业务事务校验。 */
public final class PermissionCommands {
    private PermissionCommands() {}

    public record SaveUser(String expectedRevision, String role, String status,
                           Map<String, String> overrides, String reason) {}

    public record SaveDepartment(String expectedRevision, String skillId,
                                 List<String> departmentIds, String reason) {}
}
