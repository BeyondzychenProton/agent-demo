import {
  processActivityFromItems,
  type ProcessActivity,
  type RunningProcessActivity,
} from "@/components/chat/processActivity";
import { liveProcessTitle, processTitle, THINKING_TITLE } from "@/components/chat/processTitle";
import { omitWaitingStatus } from "@/components/chat/waitingStatus";
import type { ProjectionStatus, ViewItem } from "@/readmodel/threadStore";

export type TranscriptRow =
  | { readonly kind: "item"; readonly entry: ViewItem }
  | { readonly kind: "pending"; readonly key: string; readonly title: string; readonly acceptedAt?: number }
  | {
      readonly kind: "process";
      readonly key: string;
      readonly turnId: string;
      readonly members: readonly ViewItem[];
      readonly title: string;
      readonly closed: boolean;
      readonly activity: RunningProcessActivity | ProcessActivity | "thinking";
      readonly durationMs: number | undefined;
      readonly failed: boolean;
      readonly stopped: boolean;
    };

function isProcessMember(entry: ViewItem, following?: ViewItem): boolean {
  const item = entry.item;
  // 超时是用户需要看到的结果，复用 ToolCardView 的只读提示。
  if (item.kind === "tool-card") return item.hitl?.interactionStatus !== "expired";
  // 同轮补充会让前一段回答成为 commentary。只在已知用户消息边界展示，
  // 不把工具前言、分页尾部或不完整输出升级为可评价、重写的最终回答。
  const next = following?.item;
  if (item.role === "assistant" && item.purpose === "commentary" && item.completion === "completed"
      && !item.partial && next?.kind === "message" && next.role === "user" && !following?.localPhase
      && item.turnId === next.turnId && item.runId === next.runId) return false;
  if (item.role === "user") return false;
  return item.kind === "message" && (item.role === "reasoning" || item.purpose === "commentary");
}

function isLiveMember(entry: ViewItem): boolean {
  const item = entry.item;
  if (item.kind === "message") return !!item.partial;
  return (
    item.status === "generating_arguments"
    || item.status === "requested"
    || item.status === "running"
    || item.status === "suspended"
  );
}

function hasVisibleAnswer(entry: ViewItem | undefined): boolean {
  const item = entry?.item;
  return item?.kind === "message" && item.role === "assistant" && item.purpose !== "commentary"
    && !!omitWaitingStatus(item.text).trim();
}

/** 只给尚无可展示输出的当前轮次补一行，不写入会话、历史或回答操作。 */
export function transcriptRows(items: readonly ViewItem[], status?: ProjectionStatus, showPending = true): TranscriptRow[] {
  const rows = groupTranscriptRows(items, status?.activeRun);
  const tail = rows[rows.length - 1];
  if (!showPending || !status || status.pendingCount || tail?.kind !== "item") return rows;
  const { item, localPhase } = tail.entry;
  if (item.kind !== "message") return rows;
  if (localPhase && localPhase !== "sending" && localPhase !== "accepted") return rows;

  // 同一轮可能因审批续跑多次，旧命令的终态不能覆盖新命令。
  const command = status.commands?.find(c => c.turnId === item.turnId && (c.status === "running" || c.status === "queued"))
    ?? status.commands?.find(c => c.turnId === item.turnId && c.runId === item.runId);
  if (command && command.status !== "running" && command.status !== "queued") return rows;
  const running = command ? command.status === "running" : !!status.activeRun && item.runId === status.activeRun;
  if (!running && !command && !localPhase) return rows;
  const previous = rows[rows.length - 2];
  if (hasVisibleAnswer(tail.entry) || (item.role === "assistant" && previous?.kind === "process" && !previous.closed)) return rows;
  rows.push({
    kind: "pending", key: `pending:${tail.entry.itemId}`,
    title: running ? THINKING_TITLE : localPhase === "sending" ? "正在发送" : "正在准备回复",
    acceptedAt: command?.acceptedAt,
  });
  return rows;
}

/**
 * Wrap reasoning, tools and intervening assistant narration for a turn into one process row.
 * Closed vs live only changes the header title / fold policy — members stay grouped.
 */
export function groupTranscriptRows(
  items: readonly ViewItem[],
  activeRun: string | null | undefined,
): TranscriptRow[] {
  const rows: TranscriptRow[] = [];
  let index = 0;
  while (index < items.length) {
    const entry = items[index]!;
    if (!isProcessMember(entry, items[index + 1])) {
      rows.push({ kind: "item", entry });
      index += 1;
      continue;
    }
    const turnId = entry.item.turnId;
    const members: ViewItem[] = [];
    while (index < items.length) {
      const next = items[index]!;
      if (!isProcessMember(next, items[index + 1]) || next.item.turnId !== turnId) break;
      members.push(next);
      index += 1;
    }
    // 正文首段只表示开始输出。审批续跑的回答和前面的工具可能属于不同 run。
    const next = items[index];
    const answer = next?.item.kind === "message" && next.item.turnId === turnId
      && next.item.role === "assistant" ? next.item : undefined;
    const durationMs = answer?.turnDurationMs ?? undefined;
    const active = !(next?.item.kind === "message" && next.item.role === "user") && !!activeRun && (answer?.runId === activeRun || members.some(m => m.item.runId === activeRun));
    const closed = !members.some(isLiveMember) && !answer?.partial && (!active || durationMs != null);
    const summary = processActivityFromItems(members);
    const failed = durationMs == null && members.some(
      (member) => member.item.kind === "tool-card" ? member.item.status === "failed" : member.item.completion === "incomplete",
    );
    const stopped = durationMs == null && members.some(
      (member) => member.item.kind === "tool-card" && member.item.status === "interrupted",
    );
    rows.push({
      kind: "process",
      key: `process:${turnId}:${members[0]!.itemId}`,
      turnId,
      members,
      closed,
      activity: closed
        ? (summary.counts[0]?.kind ?? "thinking")
        : (summary.running ?? "thinking"),
      title: closed ? processTitle(summary)
        : !summary.running && answer && hasVisibleAnswer(next) ? "正在生成回答" : liveProcessTitle(summary),
      durationMs: closed ? durationMs : undefined,
      failed,
      stopped,
    });
  }
  return rows;
}
