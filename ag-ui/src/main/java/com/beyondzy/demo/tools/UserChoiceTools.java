package com.beyondzy.demo.tools;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.util.List;
import java.util.Map;

/** 有限业务选项交给用户选择；工具体由原生外部执行机制挂起。 */
public final class UserChoiceTools {
    public static final String NAME = "request_user_choice";

    @Tool(name = NAME, description = "需要用户在有限业务方案中选择或确认时调用。缺少时长等普通信息直接聊天询问。选项不代表授予写工具权限。",
            externalTool = true, readOnly = true)
    public ToolResultBlock choose(
            @ToolParam(name = "question", description = "向用户说明需要作出的决定") String question,
            @ToolParam(name = "options", description = "1到20个选项，每项包含唯一id和可读label，id不能以__开头。若提供其他自填选项，使用id other，用户填写的内容在结果的otherText字段中") List<Map<String, String>> options) {
        throw new IllegalStateException("用户选择只能由页面答复");
    }
}
