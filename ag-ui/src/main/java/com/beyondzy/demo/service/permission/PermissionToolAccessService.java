package com.beyondzy.demo.service.permission;

/** MCP 调用入口和发送前共用的访问检查。内置检索核验账号，业务工具核验有效 Skill 授权。 */
public interface PermissionToolAccessService {
    boolean allowed(String provider, String tool, String userId);
}
