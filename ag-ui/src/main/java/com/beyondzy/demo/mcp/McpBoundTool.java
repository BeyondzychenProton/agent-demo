package com.beyondzy.demo.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.beyondzy.demo.config.skill.SkillTurn;
import com.beyondzy.demo.enums.mcp.McpToolAccessPolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * 挂到会话上的一个 MCP 工具。
 * 当前登录用户和内置检索的轮次证据来自服务端上下文，凭证由具体服务管理。
 * 模型 arguments 里的手机号等字段原样转发，不当作调用者身份。
 */
public final class McpBoundTool extends ToolBase {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String HINT = "登录身份只来自当前账号。工具调用确认遵循平台审批策略。不要编造工具返回结果。";

    private final McpServer server;
    private final String sourceName;
    private final boolean write;
    private final McpToolDefinition definition;
    private final McpGrant.Factory specialist;

    public McpBoundTool forSpecialist(McpGrant.Factory factory) {
        return new McpBoundTool(server, getName(), definition, java.util.Objects.requireNonNull(factory));
    }

    public McpBoundTool(McpServer server, String registeredName, McpToolDefinition definition) {
        this(server, registeredName, definition, null);
    }

    private McpBoundTool(McpServer server, String registeredName, McpToolDefinition definition, McpGrant.Factory specialist) {
        super(ToolBase.builder()
                .name(registeredName)
                .description(describe(server, definition))
                .inputSchema(copySchema(definition.inputSchema()))
                .readOnly(!definition.write())
                .concurrencySafe(!definition.write()));
        if (server == null) throw new IllegalArgumentException("MCP 服务不能为空");
        this.server = server;
        this.specialist = specialist;
        this.sourceName = definition.name();
        this.write = definition.write();
        this.definition = definition;
    }

    public String sourceName() {
        return sourceName;
    }

    public boolean isKnowledgeRetrieval() {
        return McpToolAccessPolicy.resolve(server.id(), sourceName) == McpToolAccessPolicy.BUILT_IN;
    }

    public boolean writes() {
        return write;
    }

    /** 调用时动态确认只读属性和平台策略。 */
    public boolean canCheckMeeting() {
        return !write && "mantianxing".equals(server.id()) && "calendar.verify".equals(sourceName)
                && server.approvalPolicy(sourceName) == com.beyondzy.demo.enums.mcp.McpApprovalPolicy.AUTO;
    }

    public boolean checkMeeting(String meeting, Map<String,Object> approved, McpGrant grant) {
        if (!canCheckMeeting() || !grant.allows(server.id(), sourceName, grant.userId())) return false;
        var args = com.beyondzy.demo.mcp.mantianxing.MeetingVerification.arguments(approvalSchema(),meeting,approved);
        if (args.isEmpty()) return false;
        var result = server.callScoped(sourceName, args, grant.userId(), null, grant);
        var facts = com.beyondzy.demo.mcp.mantianxing.MeetingReceipt.metadata(approvalIdentity(), false, args, result);
        return facts.get(com.beyondzy.demo.mcp.mantianxing.MeetingReceipt.KEY) instanceof Map<?,?> data
                && "VERIFIED".equals(data.get("status")) && meeting.equals(data.get("meeting"));
    }

    public Map<String, String> approvalIdentity() {
        return Map.of("serviceKey", server.id(), "sourceToolKey", sourceName, "registeredName", getName(),
                "definitionHash", McpDefinitions.hash(definition));
    }
    public Map<String, Object> approvalSchema() { return copySchema(definition.inputSchema()); }
    public com.beyondzy.demo.contract.ApprovalPresentation.Settings approvalSettings() { return server.approvalDisplay(sourceName); }

    @Override
    public Mono<PermissionDecision> checkPermissions(
            Map<String, Object> toolInput, PermissionContextState context) {
        return Mono.fromCallable(() -> {
            var policy = java.util.Objects.requireNonNull(server.approvalPolicy(sourceName));
            if (policy == com.beyondzy.demo.enums.mcp.McpApprovalPolicy.AUTO
                    && (specialist == null || (!write && !specialist.requireApproval(server.id(), sourceName))))
                return PermissionDecision.allow(getName());
            // SDK 的 safety 自检优先于 ALLOW/BYPASS 回退，避免管理员的 ASK 被放行。
            return PermissionDecision.builder().behavior(io.agentscope.core.permission.PermissionBehavior.ASK)
                    .message("该工具需要用户确认").decisionReason("safety: MCP administrator approval policy").build();
        }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic())
                .onErrorReturn(PermissionDecision.deny("暂时无法读取工具审批策略，本次未执行"));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        RuntimeContext runtime = param == null ? null : param.getRuntimeContext();
        String userId = runtime == null ? null : runtime.getUserId();
        Map<String, Object> arguments = param == null || param.getInput() == null
                ? Map.of()
                : param.getInput();
        if (specialist != null) {
            if ("mantianxing".equals(server.id()) && "room.reserve".equals(sourceName)
                    && !com.beyondzy.demo.mcp.mantianxing.MeetingVerification.bookingIssues(arguments).isEmpty())
                return Mono.just(ToolResultBlock.error("预约参数不完整或无效，未发送"));
            var grant = specialist.authorize(runtime, param.getToolUseBlock());
            if (grant == null || !grant.allows(server.id(), sourceName, userId))
                return Mono.just(ToolResultBlock.error("当前岗位无权执行该操作"));
            var call = isKnowledgeRetrieval() ? SkillTurn.forCall(runtime, param.getToolUseBlock()) : null;
            var response = server.callScoped(sourceName, arguments, userId, call, grant);
            var result = toResult(response);
            var facts = com.beyondzy.demo.mcp.mantianxing.MeetingReceipt.metadata(
                    approvalIdentity(), write, arguments, response);
            return Mono.just(facts.isEmpty() ? result : ToolResultBlock.of(result.getOutput(), facts).withState(result.getState()));
        }
        McpCallResult result = isKnowledgeRetrieval()
                ? server.callTool(sourceName, arguments, userId,
                        SkillTurn.forCall(runtime, param == null ? null : param.getToolUseBlock()))
                : server.callTool(sourceName, arguments, userId);
        return Mono.just(toResult(result));
    }

    private ToolResultBlock toResult(McpCallResult result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tool", sourceName);
        if (result.success()) {
            payload.put("result", result.body());
            payload.put("notice", notice(true));
            return ToolResultBlock.text(write(payload)).withState(ToolResultState.SUCCESS);
        }
        payload.put("code", result.code());
        payload.put("message", result.message());
        payload.put("result", result.body());
        payload.put("notice", notice(false));
        var error = ToolResultBlock.error(write(payload));
        if (isKnowledgeRetrieval() && result.body() != null && ("SKILL_CONTEXT_REQUIRED".equals(result.code())
                || "SKILL_CONTEXT_INVALID".equals(result.code()))) {
            return ToolResultBlock.of(error.getOutput(), Map.of(SkillTurn.CORRECTION, true))
                    .withState(ToolResultState.ERROR);
        }
        return error;
    }

    private String notice(boolean success) {
        return server.resultNotice(sourceName, success, write);
    }

    private static String describe(McpServer server, McpToolDefinition definition) {
        String source = server.describeTool(definition);
        if (source == null || source.isBlank()) source = definition.name();
        return source + " " + HINT;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> copySchema(Map<String, Object> schema) {
        if (schema == null || schema.isEmpty()) {
            Map<String, Object> open = new LinkedHashMap<>();
            open.put("type", "object");
            open.put("additionalProperties", true);
            return open;
        }
        return JSON.convertValue(JSON.valueToTree(schema), Map.class);
    }

    private static String write(Map<String, Object> payload) {
        try {
            return JSON.writeValueAsString(payload);
        } catch (JsonProcessingException error) {
            return "{\"code\":\"TRANSPORT_FAILURE\",\"notice\":\"调用未成功。结果无法序列化。\"}";
        }
    }
}
