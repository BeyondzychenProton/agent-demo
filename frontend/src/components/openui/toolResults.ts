import type { ViewItem } from "@/readmodel/threadStore";

import { resultEligible } from "./answerDisplay.ts";

export interface ToolResultSource { sourceItemId: string; toolCallId: string; turnId: string; name: string; status: string; result: unknown }
export function localToolResult(items: ViewItem[], answer: ViewItem, callId: string, eligible = resultEligible(answer)): ToolResultSource | undefined {
  if (!eligible || !answer.item.turnId) return;
  const source = items.find(row => row.item.kind === "tool-card" && row.item.toolCallId === callId
    && row.item.turnId === answer.item.turnId && row.orderKey < answer.orderKey);
  if (!source || source.item.kind !== "tool-card" || source.details.result
    || source.item.name === "load_ui_catalog" || !["completed", "failed"].includes(source.item.status) || source.item.result == null) return;
  let result: unknown = source.item.result;
  if (typeof result === "string") { try { result = JSON.parse(result); } catch { /* 普通文本也是原始结果。 */ } }
  return { sourceItemId: source.itemId, toolCallId: callId, turnId: source.item.turnId!, name: source.item.name, status: source.item.status, result };
}

/** 只读 JSON Pointer；不执行表达式，不沿原型链或把工具数据当成 UI 节点。 */
export function atPointer(value: unknown, pointer = ""): unknown {
  if (!pointer) return value;
  if (!pointer.startsWith("/") || pointer.length > 500) return;
  const keys = pointer.slice(1).split("/");
  if (keys.length > 20) return;
  for (const part of keys) {
    if (/~(?![01])/u.test(part)) return;
    const key = part.split("~1").join("/").split("~0").join("~");
    if (["__proto__", "prototype", "constructor"].includes(key) || value == null || typeof value !== "object"
      || !Object.prototype.hasOwnProperty.call(value, key)) return;
    value = (value as Record<string, unknown>)[key];
  }
  return value;
}
export function resultCell(value: unknown): string {
  if (value == null) return "—";
  return (typeof value === "object" ? JSON.stringify(value) : String(value)).slice(0, 2000);
}
export function resultStatus(result: unknown): string {
  const wrapped = atPointer(result, "/tool");
  const body = typeof wrapped === "string" ? atPointer(result, "/result") : result;
  return ["status", "resolutionStatus", "verified", "message"].flatMap(key => {
    const value = atPointer(body, `/${key}`);
    return ["string", "number", "boolean"].includes(typeof value) ? [`${key}: ${resultCell(value)}`] : [];
  }).join(" · ");
}
