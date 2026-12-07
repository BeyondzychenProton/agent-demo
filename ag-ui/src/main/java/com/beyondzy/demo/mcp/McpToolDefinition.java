package com.beyondzy.demo.mcp;

import java.util.Map;

/** tools/list 的工具定义和本地读写分类；调用审批由管理员策略独立决定。 */
public record McpToolDefinition(
        String name,
        String description,
        Map<String, Object> inputSchema,
        boolean write) {}
