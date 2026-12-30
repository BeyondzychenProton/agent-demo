import type { ViewItem } from "@/readmodel/threadStore";
import type { ToolCardViewModel } from "@/types/chat";

// cancel 是整轮操作，只有当前轮唯一待答是框架等待时才能单独结束它。
export function canStopWait(card: ToolCardViewModel | null, count: number) {
  return count === 1 && card?.name === "wait_async_results" && !!card.turnId
    && card.status === "suspended" && card.hitl?.canRespond === true
    && card.hitl.interactionStatus === "pending" && !card.hitl.decision && !card.hitl.commandId;
}

export function pickOldestPending(items: ViewItem[]): ViewItem | null {
  for (const entry of items) {
    if (entry.item.kind !== "tool-card") continue;
    const card = entry.item as ToolCardViewModel;
    if (card.status === "suspended" && card.hitl?.canRespond) return entry;
  }
  return null;
}
