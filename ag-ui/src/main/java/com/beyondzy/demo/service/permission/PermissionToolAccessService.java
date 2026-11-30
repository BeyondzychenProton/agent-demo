package com.beyondzy.demo.service.permission;

/** MCP执行前校验最新用户状态、Skill授权与固定版本依赖。 */
public interface PermissionToolAccessService {
    boolean allowed(String provider, String tool, String userId);
}
