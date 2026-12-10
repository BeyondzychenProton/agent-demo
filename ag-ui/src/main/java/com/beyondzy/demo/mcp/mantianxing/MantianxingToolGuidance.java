package com.beyondzy.demo.mcp.mantianxing;

import com.beyondzy.demo.mcp.McpToolDefinition;

/** 满天星会议业务的补充说明，不影响其他 MCP 服务的工具。 */
final class MantianxingToolGuidance {
    private MantianxingToolGuidance() {}

    static String describe(McpToolDefinition tool) {
        String source = tool.description() == null ? tool.name() : tool.description();
        return source + " 办理会议预约、查询或取消时遵循当前可用的 meeting-booking 技能。"
                + "默认通过 get_current_user 查询当前登录发起人，将其加入参会人后按身份去重，并纳入空闲、容量和预约核验；用户明确不参加时才排除，不单独询问是否加入。核验使用最终参会名单，不在写入后额外补人。"
                + "人员有歧义时请用户选择；唯一且匹配的人员并入最终预约摘要，不重复确认，不在回复中扩散完整手机号。"
                + "预约信息齐全后直接发起写工具，由平台最终工具审批完成摘要核对和执行授权，不额外调用 request_user_choice 确认预约。"
                + "取消前须在本轮先调用会议列表查询，按 meetingId 找到目标会议及完整详情，再发起取消工具审批；列表分页时继续查询，查不到目标时不发起取消。"
                + "面向用户的回复和选择项只展示会议主题、会议室、时间、参会人姓名及业务状态；meetingId、预约编号和 requestId 仅供内部调用使用，不在界面文案中输出。姓名缺失时先查询补齐，不用手机号代替姓名。"
                + "写操作的 requestId 在同一次提交和重试中保持不变，不自动换号重试。";
    }

    static String notice(String name, boolean success, boolean write) {
        if (!success) return "调用未成功。不要编造人员、时间或会议室，不要自动换 requestId 重试。";
        if (write) return "这是写入结果。同一笔操作的重试必须沿用原来的 requestId 和参数。";
        if ("identity.resolve".equals(name)) return "有歧义时请用户选择，唯一匹配并入最终摘要。不要在回复里扩散完整手机号。";
        return "这是查询结果。不要编造没有返回的人员、空闲时间或会议室。";
    }
}
