import "./runtime.ts";
import { defineComponent, type ComponentRenderer } from "@openuidev/react-lang";
import { openuiLibrary, openuiPromptOptions } from "@openuidev/react-ui/genui-lib";
import { z } from "zod/v4";

export const OPENUI_VERSION = "chat-ui-v1";
const pointer = z.string().max(500).regex(/^(\/.*)?$/);
export const toolResultSchema = z.object({
  toolCallId: z.string().min(1).max(200),
  path: pointer.optional(),
  columns: z.array(z.object({ label: z.string().max(80), path: pointer })).max(20).optional(),
  view: z.enum(["table", "keyValue", "json"]).optional(),
}).strict();

/** 目录与提示资产共享官方 schema；Skill 无需注册自己的组件。 */
export function createSharedLibrary(result: ComponentRenderer<z.infer<typeof toolResultSchema>>) {
  return openuiLibrary.extend({ components: { add: [defineComponent({
    name: "ToolResult", props: toolResultSchema, component: result,
    description: "只读展示本轮本回答之前的真实工具结果。仅传真实 toolCallId、JSON Pointer path、列 label/path 和 view；不能传 rows 或业务成功状态。路径不存在时降级。",
  })] } });
}

export function sharedPrompt() {
  let prompt = createSharedLibrary(() => null).prompt({
    ...openuiPromptOptions, inlineMode: true, bindings: true, toolCalls: false, editMode: false,
    preamble: "你在支持 chat-ui-v1 的聊天页面。根据用户需求组合通用组件，所有 Skill 共用同一目录。",
    examples: [
      'root = Form("conditions", buttons, [field])\nfield = FormControl("主题", Input("subject", "请填写主题", "text", {required: true}))\nbuttons = Buttons([Button("继续", Action([@ToAssistant("请根据已填写条件继续处理")]))])',
      'root = ToolResult("actual-tool-call-id", "/result/items", [{label: "名称", path: "/name"}], "table")',
    ],
    additionalRules: [
      ...(openuiPromptOptions.additionalRules ?? []).filter(rule => !/query|queries|@Run|realistic\/plausible/i.test(rule)),
      "普通 Markdown 与顶层 openui-lang 代码块可混合。只有交互能帮助用户时才使用 UI，每块输出独立完整 root 程序。修改时输出新的完整程序，不输出历史补丁或跨块引用。",
      "用官方 Form、FormControl、Input、Select 等收集条件；表单顺序是 Form(name, buttons, fields)。不需要为 Skill 创建专属组件。日期时间遵循当前 Skill 的业务约定并标明时区。",
      "本地状态与计算留在当前 UI 块，@Set/@Reset 不发送消息。每个动作最多一次 @ToAssistant，其说明、context 和当前表单字段作为可见用户消息提交；它不授予工具执行或审批权限。",
      "实际业务结果统一使用 ToolResult；所有 path 都是 JSON Pointer，非空路径必须以 / 开头：结果 path 如 /result/items，列 path 如 /name（相对于每一行），禁止裸字段名或 foo.bar。只引用真实工具调用 ID，不把复制或编造的数据当工具事实。普通表格用于计划、示意或本地计算时标明性质。",
      "工具执行完成不代表业务成功。ToolResult 展示原始状态与说明，不推测成功；业务流程、参数与确认遵循当前 Skill 和工具说明。有限方案选择及工具审批继续使用平台原有流程。",
      "每个活动 UI 必须使用三个反引号、准确的 openui-lang 标签和闭合围栏。用户要求可交互界面时，即使是受控测试或演示数据，也应生成活动 UI。只有用户要解释语法/阅读源码而非操作界面时，才使用四反引号 text 静态示例。不得输出 Query、Mutation、@Run、脚本、HTML、JavaScript、浏览器 API 或 eval。",
    ],
  });
  // 固定版本官方提示含历史编辑与表单参数文案；参照 QwenPaw 的宿主适配方式显式纠正。
  const start = prompt.indexOf("## Inline Mode"), end = prompt.indexOf("\n## ", start + 1);
  if (start < 0) throw new Error("上游 Inline Mode 提示已变化，请检查目录资产");
  const inline = "## Inline Mode\n\nWhen the user requests an interactive interface (including a demo or controlled test), render ACTIVE UI using exactly this fence format:\n\n```openui-lang\nroot = TextContent(\"Interactive interface\")\n```\n\nUse the exact language tag openui-lang, never openui, json, text or four-backtick text fences for active interfaces. Ordinary Markdown may surround each fence. Use four-backtick text only when explaining source code instead of providing an interactive interface. Each fence is a complete independent program with its own root and local state. Always output a NEW complete program, never patches or cross-reply references. @Set/@Reset stay local; @ToAssistant sends explicit values as a visible message. No Query, Mutation, @Run or browser tools. ToolResult paths are JSON Pointers: use /result/items and /name, not bare names or dotted paths.\n";
  prompt = prompt.slice(0, start) + inline + (end < 0 ? "" : prompt.slice(end));
  prompt = prompt.split("Always pass a Buttons(...) reference as the third Form argument.").join("Always pass Buttons as the second Form argument: Form(name, buttons, fields).")
    .split("passed to the assistant as hidden data").join("included as JSON in the visible user message");
  return prompt;
}
