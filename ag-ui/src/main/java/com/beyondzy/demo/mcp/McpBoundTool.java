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

    public McpBoundTool(McpServer server, String registeredName, McpToolDefinition definition) {
        super(ToolBase.builder()
                .name(registeredName)
                .description(describe(server, definition))
                .inputSchema(copySchema(definition.inputSchema()))
                .readOnly(!definition.write())
                .concurrencySafe(!definition.write()));
        if (server == null) throw new IllegalArgumentException("MCP 服务不能为空");
        this.server = server;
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

    public McpOperationPolicy policy() { return java.util.Objects.requireNonNull(server.operationPolicy()); }

    public boolean supportsOperation(String user,Map<String,Object> args) {
        return user!=null && !user.isBlank() && !isKnowledgeRetrieval() && validArguments(args)
                && server.supportsOperation(sourceName,user,args)
                && server.approvalPolicy(sourceName)==com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK;
    }

    private static final com.networknt.schema.SchemaRegistry SCHEMAS=com.networknt.schema.SchemaRegistry
            .withDefaultDialect(com.networknt.schema.SpecificationVersion.DRAFT_2020_12);
    private volatile com.networknt.schema.Schema validator;

    private boolean validArguments(Map<String,Object> args) {
        try {
            var local=validator;
            if (local==null) {
                var schema=definition.inputSchema();
                if (schema==null || !"object".equals(schema.get("type")) || externalReference(schema)) return false;
                local=SCHEMAS.getSchema(JSON.writeValueAsString(schema),com.networknt.schema.InputFormat.JSON);
                validator=local;
            }
            return local.validate(JSON.writeValueAsString(args),com.networknt.schema.InputFormat.JSON).isEmpty();
        } catch (RuntimeException | JsonProcessingException invalid) { return false; }
    }

    // 工具发现不授予读取外部 Schema 的能力。
    private static boolean externalReference(Object value) {
        if (value instanceof Map<?,?> map) {
            for (var e:map.entrySet()) {
                if (java.util.Set.of("$ref","$dynamicRef","$recursiveRef").contains(e.getKey())
                        && !String.valueOf(e.getValue()).startsWith("#")) return true;
                if (externalReference(e.getValue())) return true;
            }
        } else if (value instanceof java.util.List<?> items) return items.stream().anyMatch(McpBoundTool::externalReference);
        return false;
    }

    public McpOperationPolicy.Check requiredCheck(Map<String,Object> args) {
        var check=policy().check(sourceName,args);
        return check!=null && server.approvalPolicy(check.name())==com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK?check:null;
    }

    private boolean preflight(Map<String,Object> args,String user,boolean approvedCheck) {
        try {
            var check=policy().check(sourceName,args);
            if (check==null) return !approvedCheck;
            if (approvedCheck) return server.approvalPolicy(check.name())==com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK;
            if (user==null || server.approvalPolicy(check.name())!=com.beyondzy.demo.enums.mcp.McpApprovalPolicy.AUTO) return false;
            var result=server.callTool(check.name(),check.args(),user);
            return result.success() && policy().accepts(sourceName,args,result.body());
        } catch (RuntimeException error) { return false; }
    }

    /** 独立调用只能消费服务端领取凭证一次。 */
    public McpCallResult execute(com.beyondzy.demo.session.ApprovalOperations.Claim claim) {
        var args=claim.consume(this);
        if (!supportsOperation(claim.user(),args) || !preflight(args,claim.user(),claim.checked()))
            return McpCallResult.failure("BLOCKED","当前权限或执行前复查未通过",null);
        return policy().receipt(sourceName,args,server.callTool(sourceName,args,claim.user()));
    }

    public McpOperationPolicy.Dependency dependency() { return policy().dependency(sourceName); }
    public String bindingKey() { return server.id()+"/"+sourceName; }

    public java.util.Set<String> objectFields() {
        var keys=new java.util.HashSet<>(policy().objectFields(sourceName));
        if (definition.inputSchema().get("properties") instanceof Map<?,?> properties)
            properties.forEach((key,value)->{
                if (value instanceof Map<?,?> field && Boolean.TRUE.equals(field.get("readOnly"))) keys.add(key.toString());
            });
        return keys;
    }

    /** 仅替换已声明的标量或从原数组按序选取。不能注入身份、受保护字段或新对象。 */
    public boolean applyChanges(Map<String,Object> original,Map<?,?> changes,String user) {
        if (!(definition.inputSchema().get("properties") instanceof Map<?,?> properties) || dependency()!=null) return false;
        var updated=new LinkedHashMap<>(original);
        for (var entry:changes.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !(properties.get(key) instanceof Map<?,?> schema)
                    || Boolean.TRUE.equals(schema.get("readOnly")) || Boolean.TRUE.equals(schema.get("writeOnly"))
                    || policy().protectedFields(sourceName).contains(key) || key.equals(policy().generatedKey(sourceName))
                    || java.util.Set.of("userId","tenantId","sessionId","requestId","operationId","actorId").contains(key)
                    || key.endsWith("Id") || key.endsWith("Ids")) return false;
            var value=entry.getValue();
            if (value instanceof java.util.List<?> selected) {
                if (!(original.get(key) instanceof java.util.List<?> before) || selected.isEmpty()) return false;
                int pos=0;
                for (Object item:selected) {
                    while (pos<before.size() && !java.util.Objects.equals(item,before.get(pos))) pos++;
                    if (pos++>=before.size()) return false;
                }
            } else if (value==null || value instanceof Map<?,?> || original.get(key) instanceof java.util.List<?>
                    || original.get(key) instanceof Map<?,?> || value instanceof String text && text.isBlank()) return false;
            updated.put(key,value);
        }
        if (updated.equals(original) || !supportsOperation(user,updated)) return false;
        original.putAll(updated);
        return true;
    }

    public boolean writes() {
        return write;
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
            if (policy == com.beyondzy.demo.enums.mcp.McpApprovalPolicy.AUTO)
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
        // SDK 在人工确认续跑时可跳过 checkPermissions，执行前必须再次读取当前策略。
        try {
            var policy=java.util.Objects.requireNonNull(server.approvalPolicy(sourceName));
            var call=param==null ? null : param.getToolUseBlock();
            if (policy==com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK
                    && (call==null || call.getState()!=io.agentscope.core.message.ToolCallState.ALLOWED))
                return Mono.just(ToolResultBlock.error("审批策略已变化，请重新申请确认，本次未执行"));
        } catch (RuntimeException unavailable) {
            return Mono.just(ToolResultBlock.error("暂时无法读取工具审批策略，本次未执行"));
        }
        var response=runtime==null?null:runtime.get(com.beyondzy.demo.config.chat.BusinessChoiceMiddleware.Response.class);
        if (response!=null && write) {
            if (response.declined()) return Mono.just(ToolResultBlock.error("已拒选，禁止写入"));
            if (!preflight(arguments,userId,false))
                return Mono.just(ToolResultBlock.error("执行前复查未通过，本次未执行。请重新查询再选择。"));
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
