package com.beyondzy.demo.tools;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.util.List;
import java.util.Map;

/** 新卡直接结束本轮。保留原 externalTool 定义，仅供旧协议和历史恢复。 */
public final class UserChoiceTools {
    public static final String NAME = "request_user_choice";

    public static final String CARD = "show_business_choice";
    public static final String PREFIX = "【业务选择】";

    @Tool(name = CARD, description = "单独调用，展示选择或补充信息并结束本轮。不能与其他工具一起使用。只允许普通非敏感业务信息。",
            readOnly = true, returnDirect = true)
    public ToolResultBlock show(
            @ToolParam(name = "question", description = "问题及已确认的必要条件，如时段和人数，不含隐私或凭据") String question,
            @ToolParam(name = "options", description = "1至20项，唯一id和label，other表示自填。只需补充信息时仅提供other") List<Map<String,String>> options) {
        if (!valid(question,options)) return ToolResultBlock.error("请单独调用选择工具并检查问题和选项");
        return ToolResultBlock.text(PREFIX + question);
    }

    public static boolean valid(String question, List<?> options) {
        if (question==null || question.isBlank() || question.length()>1000 || options==null
                || options.isEmpty() || options.size()>20) return false;
        var ids=new java.util.HashSet<String>();
        for (var value : options) {
            if (!(value instanceof Map<?,?> m) || m.size()!=2 || !(m.get("id") instanceof String id)
                    || id.isBlank() || id.length()>200 || id.startsWith("__") || !ids.add(id)
                    || !(m.get("label") instanceof String label) || label.isBlank() || label.length()>1000) return false;
        }
        return true;
    }

    @Tool(name = NAME, description = "需要用户在有限业务方案中选择或确认时调用。缺少时长等普通信息直接聊天询问。选项不代表授予写工具权限。",
            externalTool = true, readOnly = true)
    public ToolResultBlock choose(
            @ToolParam(name = "question", description = "向用户说明需要作出的决定") String question,
            @ToolParam(name = "options", description = "1到20个选项，每项包含唯一id和可读label，id不能以__开头。若提供其他自填选项，使用id other，用户填写的内容在结果的otherText字段中") List<Map<String, String>> options) {
        throw new IllegalStateException("用户选择只能由页面答复");
    }
}
