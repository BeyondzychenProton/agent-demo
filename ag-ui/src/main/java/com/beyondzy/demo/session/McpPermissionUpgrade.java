package com.beyondzy.demo.session;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.Set;

/** 首次恢复旧会话时移除应用生成的 MCP 静态规则，保留审批请求及其他会话状态。 */
final class McpPermissionUpgrade {
    private static final Set<String> LEGACY_SOURCES = Set.of("会议查询", "会议写入需用户确认");

    private McpPermissionUpgrade() {}

    static void normalize(HarnessAgent agent, RuntimeContext context) {
        var current = agent.getDelegate().inspectAgentState(context).state().getPermissionContext();
        if (!hasLegacyRules(current)) return;
        // 官方接口取得持久写租约后重新读最新 checkpoint；活动执行或不确定工具结果会拒绝更新。
        agent.getDelegate().updateAgentState(context, "mcp_dynamic_approval_upgrade", state ->
                state.setPermissionContext(withoutLegacyRules(state.getPermissionContext())));
    }

    private static boolean legacy(PermissionRule rule) {
        return rule.ruleContent() == null && LEGACY_SOURCES.contains(rule.source());
    }

    private static boolean hasLegacyRules(PermissionContextState context) {
        return java.util.stream.Stream.of(context.getAllowRules(), context.getAskRules())
                .flatMap(m -> m.values().stream()).flatMap(java.util.Collection::stream)
                .anyMatch(McpPermissionUpgrade::legacy);
    }

    static PermissionContextState withoutLegacyRules(PermissionContextState context) {
        var builder = PermissionContextState.builder().mode(context.getMode());
        context.getWorkingDirectories().forEach(builder::addWorkingDirectory);
        context.getDenyRules().forEach((name, rules) -> rules.forEach(r -> builder.addDenyRule(name, r)));
        context.getAllowRules().forEach((name, rules) -> rules.stream().filter(r -> !legacy(r))
                .forEach(r -> builder.addAllowRule(name, r)));
        context.getAskRules().forEach((name, rules) -> rules.stream().filter(r -> !legacy(r))
                .forEach(r -> builder.addAskRule(name, r)));
        return builder.build();
    }
}
