package com.beyondzy.demo.tools;

import com.beyondzy.demo.config.chat.OpenUiPolicy;
import com.beyondzy.demo.config.chat.OpenUiTurnMiddleware.CatalogState;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.util.JsonUtils;
import java.util.Map;
import reactor.core.publisher.Mono;

/** 无参静态平台目录；不连接业务系统、不注册MCP或业务审批。 */
public final class OpenUiCatalogTool extends ToolBase {
    public OpenUiCatalogTool() {
        super(ToolBase.builder().name(OpenUiPolicy.TOOL_NAME)
                .description("当Web UI有助于本轮用户意图时，可只读获取固定组件与安全规范；普通问答无需调用。不是业务结果，不授予工具权限。参数必须为空。")
                .inputSchema(Map.of("type", "object", "properties", Map.of(), "additionalProperties", false))
                .readOnly(true).concurrencySafe(true));
    }
    @Override public Mono<PermissionDecision> checkPermissions(Map<String, Object> input, PermissionContextState context) {
        return Mono.just(PermissionDecision.allow(OpenUiPolicy.TOOL_NAME));
    }
    @Override public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromSupplier(() -> {
            var context = param == null ? null : param.getRuntimeContext();
            var state = context == null ? null : context.get(CatalogState.class);
            Map<String, Object> result = state == null || !param.getInput().isEmpty()
                    || !state.matches(context.getUserId(), context.getSessionId())
                    ? Map.of("status", "unavailable", "reasonCode", "not_enabled", "fallback", "markdown") : state.load(param.getToolUseBlock() == null ? null : param.getToolUseBlock().getId());
            return ToolResultBlock.text(JsonUtils.getJsonCodec().toJson(result)).withState(ToolResultState.SUCCESS);
        });
    }
}
