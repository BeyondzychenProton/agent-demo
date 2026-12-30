package com.beyondzy.demo.mcp;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ToolUseBlock;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** 仅在进程内随本次调用显式传递。不能从模型参数、线程变量或历史消息反序列化授权。 */
public record McpGrant(String userId, String agentId, String provider, String tool,
                       Set<Long> knowledgeBases, BooleanSupplier recheck) {
    public boolean allows(String service, String name, String employee) {
        return userId.equals(employee) && provider.equals(service) && tool.equals(name) && recheck.getAsBoolean();
    }

    public interface Factory {
        McpGrant authorize(RuntimeContext context, ToolUseBlock call);
        boolean requireApproval(String provider, String tool);
    }
}
