import "./runtime.ts";
import { defineComponent, type ComponentRenderer } from "@openuidev/react-lang";
// 与宿主 ThemeProvider 使用同一入口，避免独立打包的 genui-lib 创建另一份主题上下文。
import { openuiLibrary, openuiPromptOptions } from "@openuidev/react-ui";
import { z } from "zod/v4";
import { generateSystemPrompt } from "@openuidev/lang-core";
import { resourceComponents } from "./policy.ts";
import { structuredConditionsRule } from "./triggerPolicy.ts";

export const OPENUI_VERSION = "chat-ui-v1";
const pointer = z.string().max(500).regex(/^(\/.*)?$/);
export const toolResultSchema = z.object({
  toolCallId: z.string().min(1).max(200),
  path: pointer.optional(),
  columns: z.array(z.object({ label: z.string().max(80), path: pointer })).max(20).optional(),
  view: z.enum(["table", "keyValue", "json"]).optional(),
}).strict();

/** 目录与提示资产共享官方 schema；Skill 无需注册自己的组件。 */
export function createSharedLibrary(result: ComponentRenderer<z.infer<typeof toolResultSchema>>, withOther = true) {
  // 只在末尾追加参数，已有位置参数不变。历史目录仍使用原始 schema。
  const override = withOther ? ["RadioGroup", "CheckBoxGroup"].map(name => {
    const group = openuiLibrary.components[name];
    return { ...group, props: group.props.extend({ allowOther: z.boolean().optional() }) };
  }) : [];
  return openuiLibrary.extend({ components: { override, add: [defineComponent({
    name: "ToolResult", props: toolResultSchema, component: result,
    description: "只读展示本轮本回答之前的真实工具结果。仅传真实 toolCallId、JSON Pointer path、列 label/path 和 view；不能传 rows 或业务成功状态。路径不存在时降级。",
  })] } });
}

const otherChoiceGuide = `仅当字段允许自填时，可将 RadioGroup 或 CheckBoxGroup 最后一个参数 allowOther 设为 true。省略或 false 保持普通选择。组件自动追加“其他”，不要在 items 中重复提供。选中后必须填写，取消后不提交自填内容。启用时单选提交选项 value 或“其他：填写内容”，多选提交已选 name 和可选“其他：填写内容”组成的数组。按位置传参，例如：
RadioGroup("audience", [RadioItem("团队", "", "team")], "", {required:true}, "", true)
CheckBoxGroup("topics", [CheckBoxItem("趋势", "", "trend")], {}, {}, true)`;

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
      structuredConditionsRule,
      otherChoiceGuide,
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

/** The revisioned catalog uses official extension/removal, keeping schema references closed. */
export function governedLibrary(withOther = true) {
  const base = createSharedLibrary(() => null, withOther);
  const safeRules = z.object({ required: z.boolean().optional(), email: z.boolean().optional(), numeric: z.boolean().optional(),
    min: z.number().optional(), max: z.number().optional(), minLength: z.number().optional(), maxLength: z.number().optional(),
    pattern: z.literal("^[0-9]*[05]$").optional() }).optional();
  const fieldOverrides = Object.values(base.components).filter(def => def.name !== "Input" && def.props.shape?.rules)
    .map(def => ({ ...def, props: z.object({ ...def.props.shape, rules: safeRules }) }));
  const narrowed = base.extend({ components: { override: [
    ...fieldOverrides,
    { ...base.components.EditableTable, description: "本轮有界只读文本展示，不编辑单元格。" },
    { ...base.components.Input, props: z.object({ ...base.components.Input.props.shape,
      type: z.enum(["text", "email", "number"]).optional(),
      rules: z.object({ required: z.boolean().optional(), min: z.number().optional(), max: z.number().optional(),
        minLength: z.number().optional(), maxLength: z.number().optional(), pattern: z.literal("^[0-9]*[05]$").optional() }).optional() }) },
    { ...base.components.ListItem, props: base.components.ListItem.props.omit({ image: true }) },
    { ...base.components.ContextCardItem, props: base.components.ContextCardItem.props.omit({ bgImageSrc: true, bgImageAlt: true }) },
  ] } });
  return narrowed.extend({ components: { remove: [...resourceComponents] } });
}
export function governedPrompt(withOther = false) {
  const spec = governedLibrary(withOther).toSpec();
  let prompt = generateSystemPrompt({ library: { ...spec, componentGroups: spec.componentGroups?.map(group => ({ ...group, notes: [] })) },
    promptOptions: { inlineMode: false, bindings: false, builtinFunctions: false, toolCalls: false, editMode: false,
    preamble: "chat-ui-v1 r1：所有业务Skill共用的受治理Web表达目录。是否使用UI由你按用户意图判断。",
    examples: ['root = Form("conditions", buttons, [field])\nfield = FormControl("主题", Input("subject", "主题", "text", {required: true}))\nbuttons = Buttons([Button("继续", Action([@ToAssistant("按已填条件继续")]))])',
      'root = ToolResult("真实callId", "/result/items", [{label:"名称", path:"/name"}], "table")'],
    additionalRules: [
      "只使用顶层闭合的openui-lang围栏；每块完整root，外围保留可读正文，尽量紧凑使完整回答不超过4096 UTF-8 bytes。普通问答直接Markdown。",
      "仅支持字面量、有界组件组合引用、字面量标量$state；数值表达式仅数字状态与常数的简单算术及Round/Abs/Floor/Ceil。文字可用固定前缀+一个数值表达式。",
      "不支持Each、派生标量别名链、动态集合、成员/索引、脚本、Query/Mutation/Run、任意正则或资源图片。Input仅text/email/number；pattern只允许精确^[0-9]*[05]$，其输入最多10位数字。",
      "Action最多4步：Set仅对本块已声明标量作同类型常量赋值，数字可作$qty+1式固定增减；Reset回默认值；最多一次ToAssistant。表单Form(name, buttons, fields)发送可见消息，不是业务授权或审批。外链未开放。",
      "真实结果仅用ToolResult引用本轮在前的真实业务工具callId和JSON Pointer；禁止引用load_ui_catalog。框架完成不等于业务成功，保留原状态。原choice/HITL、Skill和MCP权限继续有效。",
      "每块最多16000字符、200声明、32层、500组件；表格20列100行，图表最多8series/1000points；不支持的构造直接Markdown降级。不编造替代工具结果。",
    ],
  } });
  const actionStart = prompt.indexOf("\n## Action"), actionEnd = prompt.indexOf("\n## ", actionStart + 1);
  if (actionStart < 0 || actionEnd < 0) throw new Error("官方动作提示结构已变化");
  prompt = prompt.slice(0, actionStart) + "\n## Action\n\nButton accepts Action([@Set($qty, $qty + 1)]) or Action([@ToAssistant(\"可见说明\", {quantity: $qty})]). Reset uses @Reset($qty). No other action steps. Form(name, buttons, fields).\n" + prompt.slice(actionEnd);
  return prompt.replace("(@ToAssistant, @OpenUrl)", "(@ToAssistant, @Set, @Reset)")
    .replace(/Props marked.*two-way binding\.\n/g, "")
    .replace(/\$binding<([^>]+)>/g, "$1");
}

/** Compatible instruction revision; r1 and all existing component semantics remain immutable. */
export function governedPromptR2(withOther = false) {
  return governedPrompt(withOther).replace("chat-ui-v1 r1：", "chat-ui-v1 r2：") + `
## Compact reliable composition

Prefer the smallest useful composition; optional positional arguments must exactly follow Component Signatures. Omit optional decoration when unsure. Form fields are collected automatically by Form: do not invent $keyword/$priority state references. Only explicitly declared $state names may appear in expressions. Never add a business confirmation or approval step beyond the original Skill/tool rules.

A compact local procurement example (plan only; no order):
root = Stack([quantity, total, buttons])
$qty = 5
quantity = TextContent("数量：" + $qty)
total = TextContent("合计：" + ($qty * 20))
buttons = Buttons([Button("+1", Action([@Set($qty, $qty + 1)])), Button("-1", Action([@Set($qty, $qty - 1)])), Button("继续讨论", Action([@ToAssistant("继续讨论采购计划", {quantity: $qty})]))])

For text with numbers use the demonstrated prefix + numeric expression, not string interpolation such as braces inside a quoted string. Keep the complete answer compact and close its fence. No derived scalar alias, no implicit state declarations. Form example already above sends its fields automatically without referencing undeclared state.
`;
}

/** Compatible model guidance correction observed in the fixed synthetic acceptance set. */
export function governedPromptR3(withOther = false) {
  return `Use the exact safe shapes below when UI helps the intent; Markdown is still optional. All existing Skill and business rules remain authoritative.
Text expressions: either a literal string OR exactly "fixed prefix" + one numeric expression. Do not append a suffix string, do not use "+ value + unit", and do not interpolate inside strings. Put units in the prefix or a separate literal TextContent.
Arguments are positional. Never use named assignment such as variant := "primary". Omit optional decoration/style arguments unless their exact position and type are clear. Small compositions with Stack/TextContent/Form/FormControl/Input/Select/Buttons/Button cover common conditions and plans without extra decoration. Form fields are sent automatically; do not create or reference implicit $field variables. State declarations MUST include the $ prefix. Do not invent an extra business confirmation step.

` + governedPromptR2(withOther).replace("chat-ui-v1 r2：", "chat-ui-v1 r3：");
}

/** 仅更新通用表单触发规则；旧修订、组件 schema、业务与审批语义保持原样。 */
export function governedPromptR4(withOther = false) {
  return `## Platform form priority\n\n${structuredConditionsRule}\n目录已加载且需要收集多个条件时，直接输出可操作的Form，使用准确的openui-lang围栏，不仅给出文字清单。目录或受支持的表单不可用时，用可读Markdown回退，继续收集相同缺项，不增加业务操作。\n\n`
    + governedPromptR3(withOther).replace("chat-ui-v1 r3：", "chat-ui-v1 r4：")
      .replace("Use the exact safe shapes below when UI helps the intent; Markdown is still optional.", "Use the exact safe shapes below. Follow platform form priority for multiple missing structured conditions.")
      .replace("是否使用UI由你按用户意图判断。", "多个结构化条件缺失时遵循平台表单优先规则。");
}


/** 修正数值函数的官方调用语法；旧目录保持不可变供已接受轮次恢复。 */
export function governedPromptR5(withOther = false) {
  return governedPromptR4(withOther).replace("chat-ui-v1 r4：", "chat-ui-v1 r5：")
    .replace("及Round/Abs/Floor/Ceil", "及@Round/@Abs/@Floor/@Ceil") + `
## Local numeric helpers

Numeric helpers are function calls and MUST start with @: @Round(expression), @Abs(expression), @Floor(expression), @Ceil(expression). Each accepts exactly one bounded numeric expression in this platform. They are not UI components or variable references. Keep arithmetic in parentheses or inside the function call. Do not add optional styling arguments when unsure.

A complete local budget calculator (simulated values; no business request):
root = Stack([price, quantity, total, buttons])
$price = 12.5
$qty = 8
price = TextContent("单价（元）：" + $price)
quantity = TextContent("数量（件）：" + $qty)
total = TextContent("总价（元）：" + @Round($price * $qty))
buttons = Buttons([Button("数量 +1", Action([@Set($qty, $qty + 1)])), Button("单价 +0.5", Action([@Set($price, $price + 0.5)])), Button("重置", Action([@Reset($price), @Reset($qty)]))])

@Set and @Reset only update this block locally; no @ToAssistant is needed for calculations. If the requested construct cannot be represented by the supported grammar, explain it in readable Markdown rather than inventing syntax.
`;
}

export function governedPromptR6() {
  return governedPromptR5(true).replace("chat-ui-v1 r5：", "chat-ui-v1 r6：")
    + "\n## Optional custom choices\n\n" + otherChoiceGuide + "\n";
}
