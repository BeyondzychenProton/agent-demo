package com.beyondzy.demo.mcp;

import java.util.List;
import java.util.Map;

/**
 * 一个可挂载的 MCP 服务。
 *
 * <p>运行时只依赖这个接口：发现工具、用当前登录用户调用工具。
 * 鉴权方式、身份字段留在各自的实现里。新增一家 MCP 时实现本接口并在装配处注册。
 */
public interface McpServer {

    /** 适配器必须显式支持在真实发送前复查岗位授权。 */
    default McpCallResult callScoped(String name, Map<String, Object> args, String userId,
            com.beyondzy.demo.config.skill.SkillTurn.Call call, McpGrant grant) {
        return McpCallResult.failure(com.beyondzy.demo.enums.mcp.McpCallCode.FORBIDDEN, "工具不支持岗位调用", null);
    }

    /** 稳定标识，用于区分多家服务上的同名工具。 */
    String id();

    /** 启动时发现工具。失败抛出运行时异常，由装配方决定是否跳过这一家。 */
    List<McpToolDefinition> listTools();

    /** 服务特有的工具说明由适配器提供，通用挂载层不认识业务流程。 */
    default String describeTool(McpToolDefinition tool) { return tool.description(); }

    default String resultNotice(String toolName, boolean success, boolean write) {
        return success ? "请依据工具实际返回的结果回复。" : "调用未成功，不要编造成功结果。";
    }

    /** 启动挂载可登记同一份发现快照，普通目录查询仍使用 listTools。 */
    default List<McpToolDefinition> toolsForMount() { return listTools(); }

    default void mounted(List<McpBoundTool> tools) {}

    /** 可选本地展示配置；每次生成新审批时读取，不缓存进 Skill。 */
    default com.beyondzy.demo.contract.ApprovalPresentation.Settings approvalDisplay(String toolName) {
        return com.beyondzy.demo.contract.ApprovalPresentation.Settings.defaults();
    }

    /** 未受管的新服务默认要求确认；受管服务在每次权限检查时读取管理员策略。 */
    default com.beyondzy.demo.enums.mcp.McpApprovalPolicy approvalPolicy(String toolName) {
        return com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK;
    }

    /**
     * 以当前登录用户调用工具。
     * userId 可能为空；实现自行决定如何换成自己的身份，不能从 arguments 里推断调用者。
     */
    McpCallResult callTool(String toolName, Map<String, Object> arguments, String userId);

    /** 服务端轮次证据独立传递，绝不并入模型参数或外部请求。 */
    default McpCallResult callTool(String name, Map<String, Object> args, String userId,
            com.beyondzy.demo.config.skill.SkillTurn.Call call) {
        return callTool(name, args, userId);
    }
}
