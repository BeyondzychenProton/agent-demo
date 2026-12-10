import type { ViewItem } from "@/readmodel/threadStore";

import { resultEligible } from "./answerDisplay.ts";

export const OPENUI_VERSION = "meeting-v1";
export interface MeetingFields {
  subject: string; participants: string; startTime: string; endTime: string;
  durationMinutes: string; floor: string; note: string; includeOrganizer: boolean;
}
export const emptyMeeting: MeetingFields = {
  subject: "", participants: "", startTime: "", endTime: "", durationMinutes: "30", floor: "", note: "", includeOrganizer: true,
};

/** 业务时间始终按北京时间解析，不依赖浏览器所在时区。 */
export function beijingTime(value: string): number {
  const match = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?$/.exec(value);
  if (!match) return NaN;
  const [, y, m, d, h, min, sec = "0"] = match;
  const utc = Date.UTC(+y!, +m! - 1, +d!, +h!, +min!, +sec);
  const date = new Date(utc);
  if (date.getUTCFullYear() !== +y! || date.getUTCMonth() !== +m! - 1 || date.getUTCDate() !== +d!
      || date.getUTCHours() !== +h! || date.getUTCMinutes() !== +min! || date.getUTCSeconds() !== +sec) return NaN;
  return utc - 8 * 3600_000;
}
export function meetingMessage(fields: MeetingFields, now = Date.now()): string {
  const subject = fields.subject.trim(), participants = fields.participants.trim();
  if (!subject || subject.length > 35) throw new Error("请输入 1 到 35 字的会议主题");
  if (!participants || participants.length > 500) throw new Error("请填写参会人姓名，最多 500 字");
  if (/\b1[3-9]\d{9}\b/.test(participants)) throw new Error("请填写姓名，手机号由人员查询与确认流程处理");
  const start = beijingTime(fields.startTime), end = beijingTime(fields.endTime), duration = Number(fields.durationMinutes);
  if (!Number.isFinite(start) || !Number.isFinite(end)) throw new Error("请填写有效的北京时间起止日期和时分");
  if (start <= now || end <= start) throw new Error("搜索开始时间须在未来，结束时间须晚于开始时间");
  if (!Number.isSafeInteger(duration) || duration < 15 || duration % 5 || duration * 60_000 > end - start)
    throw new Error("会议时长至少 15 分钟、按 5 分钟递增，且不超过搜索范围");
  if (!["", "16", "17", "18"].includes(fields.floor)) throw new Error("楼层仅支持 16、17、18");
  if (fields.note.length > 500) throw new Error("会议备注最多 500 字");
  const time = (value: string) => value.replace("T", " ").slice(0, 19) + (value.length === 16 ? ":00" : "");
  return ["请按以下已填写条件继续安排会议，先查询并确认人员及可用时间，不直接创建会议。",
    `会议主题：${subject}`, `参会人：${participants}`, `发起人参会：${fields.includeOrganizer ? "是，请查询并确认发起人身份后加入" : "用户明确不参加，不加入发起人"}`,
    `搜索范围（北京时间 Asia/Shanghai，UTC+8）：${time(fields.startTime)} 至 ${time(fields.endTime)}`,
    `会议时长：${duration} 分钟`, `楼层：${fields.floor || "不限"}`, ...(fields.note.trim() ? [`备注：${fields.note.trim()}`] : []),
    "人员、时段和房间仍通过原选择流程确认；查询结果不代表锁定或预约，创建会议继续遵守原工具审批。"].join("\n");
}

function object(value: unknown): Record<string, unknown> | undefined {
  return value !== null && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : undefined;
}
export interface MeetingResultData { title: string; state: "ok" | "error" | "unknown"; columns: string[]; rows: string[][]; message?: string }
/** 只接受本回答之前、同一轮次的权威工具结果；模型仅能引用 ID。 */
export function meetingResult(entries: ViewItem[], answer: ViewItem, toolCallId: string, eligible = resultEligible(answer)): MeetingResultData | undefined {
  if (!eligible) return;
  const source = entries.find(entry => entry.item.kind === "tool-card" && entry.item.toolCallId === toolCallId
    && entry.item.turnId === answer.item.turnId && entry.orderKey < answer.orderKey);
  if (!source || source.item.kind !== "tool-card" || source.item.status !== "completed" || source.details.result || source.item.name === "load_ui_catalog") return;
  let raw = source.item.result;
  if (typeof raw === "string") { try { raw = JSON.parse(raw); } catch { return; } }
  const wrapper = object(raw), body = object(wrapper?.result), tool = wrapper?.tool;
  if (!body || typeof tool !== "string") return;
  const expected = tool.replace(/\./g, "_");
  if (source.item.name !== tool && source.item.name !== expected && source.item.name !== `mantianxing_${expected}`) return;
  const value = (v: unknown) => typeof v === "string" || typeof v === "number" ? String(v) : "—";
  if (!["room.search", "calendar.find_slots", "room.reserve", "calendar.verify"].includes(tool)) return;
  const ok = tool === "room.reserve" ? body.status === "CREATED"
    : tool === "calendar.verify" ? body.status === "VERIFIED" && body.verified === true : body.status === "SUCCESS";
  if (!ok) return { title: "会议查询或操作未确认成功", state: "error", columns: [], rows: [],
    message: `${value(body.status)}：${value(body.message)}` };
  if (tool === "room.search") {
    if (!Array.isArray(body.rooms)) return;
    return { title: "可用会议室（未锁定）", state: "ok", columns: ["会议室", "编号", "位置", "容量", "设施"],
      rows: body.rooms.slice(0, 100).map(row => { const r = object(row) ?? {}; return [r.chamberName, r.chamberNumber, r.place, r.maxPeople, r.facility].map(value); }),
      message: !body.rooms.length ? "本次查询未返回会议室，请调整条件。" : "设施仅供参考，预约时将重新检查占用和容量。" };
  }
  if (tool === "calendar.find_slots") {
    if (!Array.isArray(body.slots)) return;
    return { title: "共同空闲时段（北京时间）", state: "ok", columns: ["开始时间", "结束时间"],
      rows: body.slots.slice(0, 100).map(row => { const r = object(row) ?? {}; return [r.startTime, r.endTime].map(value); }),
      message: !body.slots.length ? "本次查询未返回共同空闲时段。" : "请选择时段后继续查询会议室。" };
  }
  return { title: tool === "room.reserve" ? "会议已创建，待核验" : "会议已核验", state: "ok", columns: [], rows: [], message: tool === "room.reserve" ? "预约已创建，正在等待核验。" : "参会人和时间与预约一致。" };
}
