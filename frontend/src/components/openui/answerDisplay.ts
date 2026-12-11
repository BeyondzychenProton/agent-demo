import type { ViewItem } from "@/readmodel/threadStore";
import { isCompletedAnswer } from "../../types/chat.ts";

/** Selected text has its own completeness; a completed variant is never a source preview. */
export interface AnswerDisplay {
  text: string; versionKey: string; source: "original" | "variant";
  completeness: "full" | "preview"; phase: "streaming" | "completed" | "incomplete";
}
export function originalDisplay(entry: ViewItem): AnswerDisplay {
  const item = entry.item;
  return { text: item.kind === "message" ? item.text : "", versionKey: "original", source: "original",
    completeness: entry.details.text ? "preview" : "full",
    phase: item.kind === "message" && item.partial ? "streaming" : isCompletedAnswer(item) ? "completed" : "incomplete" };
}
export function resultEligible(entry: ViewItem, display = originalDisplay(entry), inProcess = false): boolean {
  return !inProcess && isCompletedAnswer(entry.item) && display.completeness === "full" && display.phase === "completed";
}
export function renderEligible(entry: ViewItem, display: AnswerDisplay, inProcess = false): boolean {
  if (inProcess || display.completeness !== "full") return false;
  if (resultEligible(entry, display)) return true;
  return display.source === "original" && display.phase === "streaming" && entry.item.kind === "message"
    && entry.item.purpose === "unconfirmed";
}
/** HTML 仅激活正式回答原文；OpenUI 的流式/变体资格保持独立。 */
export function htmlRenderEligible(entry: ViewItem, display: AnswerDisplay, inProcess = false): boolean {
  return display.source === "original" && resultEligible(entry, display, inProcess);
}
