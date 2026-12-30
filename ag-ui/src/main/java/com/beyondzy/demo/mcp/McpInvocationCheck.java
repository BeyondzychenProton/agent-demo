package com.beyondzy.demo.mcp;
/** 每次实际发送业务调用前执行，不缓存审批或数据库判断。 */
@FunctionalInterface
public interface McpInvocationCheck {
    void check(String provider, String tool, String userId);

    default void check(String provider, String tool, String userId, McpGrant grant) {
        check(provider, tool, userId);
        if (grant != null && !grant.allows(provider, tool, userId))
            throw new com.beyondzy.demo.exception.mcp.McpCallException(
                    com.beyondzy.demo.enums.mcp.McpCallCode.FORBIDDEN, "岗位授权失效");
    }
}
