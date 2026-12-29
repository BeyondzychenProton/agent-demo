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

function isProcessMember(entry: ViewItem): boolean {
  const item = entry.item;
  if (item.kind === "tool-card") return true;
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
    kind: "pending", key: `pending:${item.turnId || tail.entry.itemId}`,
    title: running ? THINKING_TITLE : localPhase === "sending" ? "正在发送" : "正在准备回复",
    acceptedAt: command?.acceptedAt,
  });
  return rows;
}

function processDurationMs(members: readonly ViewItem[]): number | undefined {
  let start = Number.POSITIVE_INFINITY;
  let end = Number.NEGATIVE_INFINITY;
  for (const entry of members) {
    const item = entry.item;
    if (item.kind !== "tool-card") continue;
    if (item.startedAt) {
      const ms = Date.parse(item.startedAt);
      if (Number.isFinite(ms)) start = Math.min(start, ms);
    }
    if (item.endedAt) {
      const ms = Date.parse(item.endedAt);
      if (Number.isFinite(ms)) end = Math.max(end, ms);
    }
  }
  if (!Number.isFinite(start) || !Number.isFinite(end) || end < start) return undefined;
  return Math.max(1000, end - start);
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
    if (!isProcessMember(entry)) {
      rows.push({ kind: "item", entry });
      index += 1;
      continue;
    }
    const turnId = entry.item.turnId;
    const members: ViewItem[] = [];
    while (index < items.length) {
      const next = items[index]!;
      if (!isProcessMember(next) || next.item.turnId !== turnId) break;
      members.push(next);
      index += 1;
    }
    // 首段正文常早于运行结束到达。仍在执行的工具保留自己的进度。
    const closed = !members.some(isLiveMember) && (
      !activeRun || !members.some(member => member.item.runId === activeRun) || hasVisibleAnswer(items[index])
    );
    const summary = processActivityFromItems(members);
    const failed = members.some(
      (member) => member.item.kind === "tool-card" ? member.item.status === "failed" : member.item.completion === "incomplete",
    );
    const stopped = members.some(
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
      title: closed ? processTitle(summary) : liveProcessTitle(summary),
      durationMs: closed ? processDurationMs(members) : undefined,
      failed,
      stopped,
    });
  }
  return rows;
}
