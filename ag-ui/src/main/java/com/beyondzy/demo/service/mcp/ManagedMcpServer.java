package com.beyondzy.demo.service.mcp;

import com.beyondzy.demo.enums.mcp.McpToolAccessPolicy;
import com.beyondzy.demo.mcp.*;

import java.util.List;
import java.util.Map;

/** 登记启动挂载目录，并在每次执行工具前校验当前账号的访问资格。 */
public final class ManagedMcpServer implements McpServer {
    private final McpServer delegate;
    private final McpManagementService management;
    private final McpRegistry registry;
    private final McpApprovalPolicyService approvalPolicies;
    private final com.beyondzy.demo.service.permission.PermissionToolAccessService permissions;
    private List<McpToolDefinition> startup = List.of();

    public ManagedMcpServer(
            McpServer delegate,
            McpManagementService management,
            McpRegistry registry,
            com.beyondzy.demo.service.permission.PermissionToolAccessService permissions,
            McpApprovalPolicyService approvalPolicies) {
        this.delegate = delegate;
        this.management = management;
        this.registry = registry;
        this.permissions = java.util.Objects.requireNonNull(permissions);
        this.approvalPolicies = java.util.Objects.requireNonNull(approvalPolicies);
    }

    @Override
    public com.beyondzy.demo.enums.mcp.McpApprovalPolicy approvalPolicy(String name) {
        return approvalPolicies.resolve(id(), name);
    }

    @Override
    public String id() {
        return delegate.id();
    }

    @Override public com.beyondzy.demo.contract.ApprovalPresentation.Settings approvalDisplay(String name) {
        return management.approvalDisplay(id(), name);
    }

    @Override public String describeTool(McpToolDefinition tool) { return delegate.describeTool(tool); }
    @Override public String resultNotice(String toolName, boolean success, boolean write) {
        return delegate.resultNotice(toolName, success, write);
    }

    @Override
    public List<McpToolDefinition> listTools() {
        return delegate.listTools();
    }

    @Override
    public List<McpToolDefinition> toolsForMount() {
        startup = management.startup(delegate);
        return startup;
    }

    @Override
    public void mounted(List<McpBoundTool> tools) {
        registry.mounted(id(), startup, tools);
    }

    @Override
    public McpCallResult callTool(String name, Map<String, Object> args, String userId) {
        return callTool(name, args, userId, null);
    }

    @Override
    public McpCallResult callTool(String name, Map<String, Object> args, String userId,
            com.beyondzy.demo.config.skill.SkillTurn.Call call) {
        return callScoped(name, args, userId, call, null);
    }

    @Override
    public McpCallResult callScoped(String name, Map<String, Object> args, String userId,
            com.beyondzy.demo.config.skill.SkillTurn.Call call, McpGrant grant) {
        // 发现时的目录不是授权快照；执行时重新校验，撤销权限后立即阻断调用。
        try {
            if (!(grant == null ? permissions.allowed(id(), name, userId) : grant.allows(id(), name, userId)))
                return McpCallResult.failure(
                        com.beyondzy.demo.enums.mcp.McpCallCode.FORBIDDEN,
                        McpToolAccessPolicy.resolve(id(), name).denialMessage(),
                        null);
        } catch (RuntimeException error) {
            // 校验失败时保持拒绝，避免数据库故障导致工具绕过权限。
            return McpCallResult.failure(
                    com.beyondzy.demo.enums.mcp.McpCallCode.AUTHORIZATION_UNAVAILABLE,
                    "暂时无法校验权限，请稍后重试",
                    null);
        }
        if (grant != null) return delegate.callScoped(name, args, userId, call, grant);
        return call == null ? delegate.callTool(name, args, userId) : delegate.callTool(name, args, userId, call);
    }
}
