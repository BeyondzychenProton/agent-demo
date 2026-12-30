package com.beyondzy.demo.service.mcp;

import com.beyondzy.demo.enums.mcp.McpCallCode;
import com.beyondzy.demo.enums.mcp.McpToolAccessPolicy;
import com.beyondzy.demo.exception.mcp.McpCallException;
import com.beyondzy.demo.mapper.mcp.McpServiceMapper;
import com.beyondzy.demo.mcp.McpInvocationCheck;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class McpInvocationGuard implements McpInvocationCheck {
    private final McpServiceMapper mapper;
    private final McpRegistry registry;
    private final TransactionTemplate read;
    private final com.beyondzy.demo.service.permission.PermissionToolAccessService permissions;

    public McpInvocationGuard(McpServiceMapper mapper, McpRegistry registry, PlatformTransactionManager tx,
            com.beyondzy.demo.service.permission.PermissionToolAccessService permissions) {
        this.mapper=mapper; this.registry=registry;
        this.permissions=java.util.Objects.requireNonNull(permissions);
        read=new TransactionTemplate(tx);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        read.setReadOnly(true);
    }
    @Override public void check(String provider, String tool, String userId) {
        check(provider, tool, userId, null);
    }

    @Override public void check(String provider, String tool, String userId, com.beyondzy.demo.mcp.McpGrant grant) {
        McpServiceMapper.InvocationState state;
        try { state=read.execute(s->mapper.invocationState(provider,tool)); }
        catch (RuntimeException e) { throw new McpCallException(McpCallCode.MCP_STATE_UNAVAILABLE,"暂时无法读取 MCP 管理状态，本次未执行"); }
        if (state==null || !Integer.valueOf(1).equals(state.present))
            throw new McpCallException(McpCallCode.MCP_TOOL_UNAVAILABLE,"该工具不在当前有效目录中，本次未执行");
        if (!Integer.valueOf(1).equals(state.serviceEnabled))
            throw new McpCallException(McpCallCode.MCP_SERVICE_DISABLED,"该 MCP 服务已停用，本次未执行");
        if (!Integer.valueOf(1).equals(state.toolEnabled))
            throw new McpCallException(McpCallCode.MCP_TOOL_DISABLED,"该工具已关闭，本次未执行");
        if (registry.loaded(provider,tool)==null)
            throw new McpCallException(McpCallCode.MCP_TOOL_NOT_LOADED,"当前进程尚未加载该工具，请管理员完成重启");
        // 握手可能耗时；发送业务请求前重新读取当前授权，不复用入口检查结果。
        boolean allowed;
        try {
            allowed = Boolean.TRUE.equals(read.execute(s -> grant == null
                    ? permissions.allowed(provider, tool, userId) : grant.allows(provider, tool, userId)));
        }
        catch (RuntimeException error) {
            throw new McpCallException(McpCallCode.AUTHORIZATION_UNAVAILABLE,"暂时无法校验权限，本次未执行");
        }
        if (!allowed) throw new McpCallException(McpCallCode.FORBIDDEN,
                McpToolAccessPolicy.resolve(provider, tool).denialMessage());
    }
}
