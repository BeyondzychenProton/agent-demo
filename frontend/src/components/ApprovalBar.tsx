import { useEffect, useRef, useState, type KeyboardEvent } from "react";

import { apiFetch } from "@/auth/api";
import { pickOldestPending } from "@/components/chat/pickOldestPending";
import { getThreadStore, useThreadView, type ViewItem } from "@/readmodel/threadStore";
import type { ToolCardViewModel } from "@/types/chat";

async function loadOldestActionable(threadId: string, signal?: AbortSignal): Promise<ViewItem | null> {
  let after = "0";
  for (;;) {
    const response = await apiFetch(
      `/api/v2/threads/${encodeURIComponent(threadId)}/interactions?after=${encodeURIComponent(after)}`,
      { signal },
    );
    if (!response.ok) throw new Error("读取待确认操作失败");
    const data = await response.json() as { items: ViewItem[]; nextCursor?: string | null };
    const picked = pickOldestPending(data.items ?? []);
    if (picked) return picked;
    if (!data.nextCursor || !(data.items?.length)) return null;
    after = data.nextCursor;
  }
}

/**
 * Approval surface styled after deepseek-harness ApprovalCard
 * (warn strip + body + reject/allow action row), keeping existing APIs.
 */
export function ApprovalBar({ threadId }: { threadId: string }) {
  const view = useThreadView(threadId);
  const pendingCount = view.status?.pendingCount ?? 0;
  const [entry, setEntry] = useState<ViewItem | null>(null);
  const [busy, setBusy] = useState(false);
  const [reason, setReason] = useState("");
  const [notice, setNotice] = useState("");
  const [retry, setRetry] = useState<{ decision: "approve" | "reject" | "cancel"; reason: string; option?: string } | null>(null);
  const [error, setError] = useState("");
  const shownId = useRef<string | null>(null);
  const [open, setOpen] = useState(true);
  const [chosen, setChosen] = useState("");
  const dialog = useRef<HTMLDivElement>(null);

  const reload = async (signal?: AbortSignal) => {
    if (!pendingCount) {
      setEntry(null);
      return null;
    }
    const next = await loadOldestActionable(threadId, signal);
    if (signal?.aborted) return null;
    setEntry(next);
    return next;
  };

  useEffect(() => {
    if (!pendingCount) {
      setEntry(null); setBusy(false); setNotice(""); setRetry(null); setReason("");
      shownId.current = null;
      return;
    }
    const abort = new AbortController();
    void reload(abort.signal)
      .then(() => { if (!abort.signal.aborted) setError(""); })
      .catch(caught => { if (!abort.signal.aborted) setError(caught instanceof Error ? caught.message : "读取失败"); });
    return () => abort.abort();
  }, [threadId, pendingCount, view.status?.inboxSeq, view.status?.revision, view.status?.activeRun]);

  useEffect(() => {
    const id = entry?.itemId ?? null;
    if (id !== shownId.current) {
      shownId.current = id; setOpen(true); setChosen("");
      setBusy(false);
      setReason("");
      setNotice("");
      setRetry(null);
    }
  }, [entry?.itemId]);

  useEffect(() => {
    if (!open || !pendingCount) return;
    const previous = document.activeElement;
    dialog.current?.focus();
    return () => { if (previous instanceof HTMLElement && previous.isConnected) previous.focus(); };
  }, [open, pendingCount]);
  if (!pendingCount) return null;
  const card = entry?.item.kind === "tool-card" ? entry.item as ToolCardViewModel : null;

  const payload = card?.hitl?.payload as { interactionType?: string; options?: { id: string; label: string }[]; approvalSummary?: Record<string, string> } | undefined;
  const isChoice = payload?.interactionType === "choice";
  const meeting = !!payload?.approvalSummary;
  const act = async (decision: "approve" | "reject" | "cancel", retrying = false) => {
    if (!card?.hitl?.canRespond || (busy && !retrying)) return;
    const submittedReason = retrying && retry ? retry.reason : meeting && decision === "reject" ? "用户需要修改预约信息，请询问要修改的字段并等待补充，不要重复申请相同预约。" : reason;
    setRetry(null);
    setBusy(true);
    setNotice(decision === "cancel" ? "正在取消" : "正在提交");
    const option = retrying ? retry?.option : decision === "reject" ? "__decline" : chosen;
    const path = decision === "cancel"
      ? `/api/threads/${encodeURIComponent(threadId)}/turns/${encodeURIComponent(card.turnId)}/cancel`
      : `/api/threads/${encodeURIComponent(threadId)}/interactions/${encodeURIComponent(card.hitl.requestId)}/${isChoice ? "choice" : "answer"}`;
    try {
      const response = await fetch(path, {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: decision === "cancel" ? undefined : JSON.stringify(isChoice ? { option_id: option } : { decision, reason: submittedReason }),
        signal: AbortSignal.timeout(15000),
        credentials: "include",
      });
      if (!response.ok) {
        setNotice(response.status === 409 ? "状态已变化，请重新查询当前结果" : "未能确认提交结果，请重新查询");
        if (response.status >= 500) setRetry({ decision, reason: submittedReason, option });
        if (response.status === 400) setBusy(false);
      } else {
        setOpen(false);
        setNotice(decision === "cancel" ? "取消结果已记录" : "答复已接收，正在确认处理进度");
      }
      await getThreadStore(threadId).refresh();
      await reload();
    } catch {
      setNotice("正在确认提交结果，请先查询；如需重试，只能重发同一决定");
      setRetry({ decision, reason: submittedReason, option });
      void getThreadStore(threadId).refresh();
    }
  };

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); setOpen(false); return; }
    if (event.key !== "Tab") return;
    const focusable = dialog.current?.querySelectorAll<HTMLElement>('button:not(:disabled),input:not(:disabled),textarea:not(:disabled),select:not(:disabled)');
    if (!focusable?.length) { event.preventDefault(); return; }
    const first = focusable[0], last = focusable[focusable.length - 1];
    if (event.shiftKey && (document.activeElement === first || document.activeElement === dialog.current)) { event.preventDefault(); last.focus(); }
    else if (!event.shiftKey && (document.activeElement === last || document.activeElement === dialog.current)) { event.preventDefault(); first.focus(); }
  };

  return (
    <div
      role="region"
      aria-label="审批"
      aria-busy={busy}
      className="mb-3"

    >
      <div className="chat-pending-entry"><span>等待你{isChoice ? "选择方案" : "确认操作"}</span>
        <button type="button" onClick={() => setOpen(true)}>{isChoice ? "继续选择" : "查看并确认"}</button></div>
      {open && <div className="chat-dialog-overlay" onMouseDown={event => { if (event.target === event.currentTarget) setOpen(false); }}>
      <div ref={dialog} tabIndex={-1} role="dialog" aria-modal="true" aria-label={isChoice ? "选择方案" : "确认操作"}
        className="dsh-approval-card chat-confirmation" onKeyDown={onKeyDown}>
        <button type="button" aria-label="关闭确认弹窗" className="chat-dialog-close" onClick={() => setOpen(false)}>×</button>
        <div className="dsh-approval-strip">
          <span className="inline-block size-2 rounded-full bg-amber-500" aria-hidden />
          {busy ? "处理中" : "等待确认"}
          {pendingCount > 1 ? <span className="text-amber-800/70">· 还有 {pendingCount - 1} 条</span> : null}
        </div>
        <div className="flex flex-col gap-1.5 px-4 pb-0 pt-3">
          {error ? <p className="text-sm text-amber-700">{error}</p> : null}
          {!error && !card ? <p className="text-sm text-muted-foreground">正在加载待确认操作…</p> : null}
          {card?.hitl ? (
            <>
              <div className="text-[15px] font-medium leading-6 text-foreground">{meeting ? (card.name === "room_reserve" ? "确认会议室预约" : "确认取消预约") : card.hitl.askPrompt}</div>
              {meeting ? <dl className="my-2 grid grid-cols-[5rem_1fr] gap-x-3 gap-y-2 text-sm">{Object.entries(payload!.approvalSummary!).map(([label, value]) =>
                <div key={label} className="contents"><dt className="text-muted-foreground">{label}</dt><dd className="break-words">{value}</dd></div>)}</dl> :
              <p className="text-[13px] leading-5 text-muted-foreground">{isChoice ? "请选择一项，确认后继续。" : card.displayTitle}</p>}
              {isChoice ? <div className="chat-choice-options">{payload?.options?.slice(0, 20).map(option =>
                <label key={option.id}><input type="radio" name="business-choice" value={option.id} checked={chosen === option.id}
                  disabled={busy} onChange={() => setChosen(option.id)} />{option.label}</label>)}</div> :
              <label className="mt-1 block text-xs text-muted-foreground">说明（可选）
                <input
                  aria-label="审批说明"
                  value={reason}
                  maxLength={2000}
                  disabled={busy}
                  onChange={event => setReason(event.target.value)}
                  className="mt-1 w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground outline-none focus:border-primary focus:ring-2 focus:ring-ring/30"
                />
              </label>}
            </>
          ) : null}
        </div>
        {card?.hitl ? (
          <div className="mt-3 flex flex-wrap items-center gap-2 px-4 pb-4">
            <button
              type="button"
              disabled={busy}
              onClick={() => void act("reject")}
              className="rounded-xl border border-border bg-background px-3 py-1.5 text-sm font-medium text-foreground disabled:opacity-50"
            >
              {meeting ? "修改信息" : "拒绝"}
            </button>
            <button
              type="button"
              disabled={busy || (isChoice && !chosen)}
              onClick={() => void act("approve")}
              className="rounded-xl bg-primary px-3 py-1.5 text-sm font-medium text-primary-foreground disabled:opacity-50"
            >
              {isChoice ? "确认选择" : meeting ? (card.name === "room_reserve" ? "确认预约" : "确认取消") : "批准"}
            </button>
            <button
              type="button"
              disabled={busy}
              onClick={() => void act("cancel")}
              className="rounded-xl px-3 py-1.5 text-sm text-muted-foreground underline-offset-2 hover:underline disabled:opacity-50"
            >
              取消任务
            </button>
            <button type="button" onClick={() => void reload()} className="ml-auto text-xs text-muted-foreground underline">
              查询当前结果
            </button>
          </div>
        ) : null}
        {notice ? <p className="px-4 pb-3 text-xs text-muted-foreground" role="status">{notice}</p> : null}
        {retry && card?.hitl?.canRespond ? (
          <button type="button" onClick={() => void act(retry.decision, true)} className="px-4 pb-3 text-xs underline">
            重试同一提交
          </button>
        ) : null}
      </div></div>}
    </div>
  );
}
