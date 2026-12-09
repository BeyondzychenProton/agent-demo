/** 平台统一的表达选择规则；不依赖业务关键词，也不替代 Skill 的流程和约束。 */
export const structuredConditionsRule = "当完成用户任务还需要补齐两个及以上适合表单收集的结构化条件（如日期、数量、选项、文本）时，优先使用OpenUI表单一次收集，无需用户点名OpenUI。仅收集缺失或待确认的条件，保留或预填已明确的信息，不重复追问；字段约束和后续步骤遵循当前Skill与工具说明。用户明确要求纯文字时尊重其选择；普通问答、仅缺一个简单条件或原有choice/HITL交互继续使用原流程。";

export function openUiBootstrap() {
  return `${structuredConditionsRule}需要表单且本轮尚无可用目录时，先调用平台只读load_ui_catalog获取固定规范，再输出活动表单，不仅列出文字追问。准确使用顶层闭合openui-lang围栏，外围保留可读正文和必要缺项说明。目录不可用、加载失败或无法生成受支持的表单时，直接用Markdown按相同业务约束收集缺项，不循环重试、不编造组件。旧目录仅为历史资料；本轮按上述规则判断。目录加载不是业务操作，不可用ToolResult引用；表单提交只回传用户填写值，不代表业务授权或成功，真实业务结果、Skill/MCP权限、原choice与HITL规则保持。\n`;
}
