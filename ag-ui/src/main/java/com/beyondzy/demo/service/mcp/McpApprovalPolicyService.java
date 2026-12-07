package com.beyondzy.demo.service.mcp;

import com.beyondzy.demo.enums.mcp.McpApprovalPolicy;

/** 权限检查时读取主库的最新策略，不缓存跨调用的决定。 */
public interface McpApprovalPolicyService {
    McpApprovalPolicy resolve(String provider, String tool);
}
