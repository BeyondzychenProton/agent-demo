import "./runtime.ts";
import { createLibrary, defineComponent, type ComponentRenderer } from "@openuidev/react-lang";
import { z } from "zod/v4";

export const formSchema = z.object({ defaults: z.object({
  subject: z.string().max(35).optional(), participants: z.string().max(500).optional(),
  startTime: z.string().optional(), endTime: z.string().optional(), durationMinutes: z.string().optional(),
  floor: z.enum(["", "16", "17", "18"]).optional(), note: z.string().max(500).optional(), includeOrganizer: z.boolean().optional(),
}).optional() });
export const resultSchema = z.object({ toolCallId: z.string().min(1).max(200) });
export function createMeetingLibrary(form: ComponentRenderer<z.infer<typeof formSchema>>, result: ComponentRenderer<z.infer<typeof resultSchema>>) {
  return createLibrary({ components: [
    defineComponent({ name: "MeetingForm", props: formSchema, description: "收集会议条件，defaults 仅填用户已提供的信息。时间采用北京时间，不执行工具。", component: form }),
    defineComponent({ name: "MeetingResult", props: resultSchema, description: "仅通过真实 toolCallId 展示当前轮次的会议查询、预约或核验结果；不要自己填写结果数据。", component: result }),
  ] });
}
export function meetingPrompt() {
  const prompt = createMeetingLibrary(() => null, () => null).prompt({
    inlineMode: true, bindings: false, builtinFunctions: false, toolCalls: false, editMode: false,
    preamble: "你在支持 meeting-v1 的聊天页面。普通 Markdown 与顶层 openui-lang 代码块可混合输出。",
    examples: ['root = MeetingForm({subject: "项目讨论", participants: "用户已明确的姓名"})', 'root = MeetingResult("真实的工具调用ID")'],
    additionalRules: [
      "会议安排缺少条件时使用 MeetingForm；默认值只来自用户明确提供的信息，不猜测日期、人员和会议室。每个代码块只输出一个完整 root 程序。",
      "每个 UI 块前保留完整可读的中文说明与已验证摘要。代码示例使用四反引号 text 围栏包住，避免变成活动表单。",
      "MeetingForm 的提交是一条可见用户消息，只要求继续查询，不代表已预订。普通信息收集可用表单；人员、时段和房间确认继续调用 request_user_choice。",
      "所有日期时间统一按北京时间 Asia/Shanghai UTC+8；格式 yyyy-MM-dd HH:mm:ss，不添加 Z 或按浏览器时区转换。",
      "展示查询结果时使用 MeetingResult，并引用刚完成的真实工具调用 ID；不自行填容量、设施、房间 ID 或业务状态。设备参数不是有效筛选器。",
      "MCP/工具调用完成不等于业务成功，检查业务 status。INVALID_ARGUMENT 是失败，不是没有房间。CREATED 是已创建，VERIFIED 且 verified=true 才是已核验。",
      "不输出 Query、Mutation、脚本、HTML、JavaScript、补丁或跨块引用。不能通过 UI 绕过工具权限、原业务选择或平台审批。",
      "UI 本地草稿不会自动提交给你；只有显式提交后的可见用户消息是新输入。不要把 UI 表单当作工具执行授权。",
    ],
  });
  const previous = "When the user asks for changes, output ONLY the changed/new statements in a fenced block";
  if (prompt.split(previous).length !== 2) throw new Error("OpenUI 上游提示词已变化，须核对完整块约定");
  return prompt.replace(previous, "When the user asks for changes, output a NEW complete program with root in each fenced block. Never output patches or reference an earlier reply.");
}
