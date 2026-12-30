import { useCallback, useEffect, useRef, useState } from "react";
import { Check, ChevronDown, ChevronUp, CheckCircle2, LoaderCircle, Pencil, ShieldCheck, X } from "lucide-react";

import { apiFetch } from "@/auth/api";
import { canStopWait, pickOldestPending } from "@/components/chat/pickOldestPending";
import { getThreadStore, useThreadView, type ViewItem } from "@/readmodel/threadStore";
import { approvalPresentation } from "@/components/chat/approvalPresentation";
import type { ToolCardViewModel } from "@/types/chat";

type ChoiceAnswer = { option_id: string; other_text?: string };
type ChoiceOption = { id: string; label: string; requiresInput?: boolean };

/** 自填行一直可编辑，只有实际输入时才替换已选方案。 */
function ChoiceOptions({ options, chosen, otherText, disabled, onSelect }: {
  options: ChoiceOption[];
  chosen: string;
  otherText: string;
  disabled: boolean;
  onSelect: (id: string, text: string) => void;
}) {
  let number = 0;
  return <div className="chat-choice-options" role="group" aria-label="可选方案">
    {options.map(option => {
      const checked = chosen === option.id;
      if (option.requiresInput) {
        const label = option.label.trim().replace(/^选择?(?=其[他它])/, "");
        return <label key={option.id} className="chat-choice-option chat-choice-custom" data-selected={checked && !!otherText.trim()}>
          <span className="chat-choice-marker" aria-hidden><Pencil size={12} /></span>
          <textarea aria-label={option.label} rows={1} maxLength={1000} disabled={disabled}
            placeholder={label + "，请直接输入…"} value={checked ? otherText : ""}
            onChange={event => onSelect(option.id, event.target.value)} />
        </label>;
      }
      return <label key={option.id} className="chat-choice-option" data-selected={checked}>
        <input className="sr-only" type="radio" name="business-choice" checked={checked} disabled={disabled}
          onChange={() => onSelect(option.id, "")} />
        <span className="chat-choice-marker" aria-hidden>{++number}</span>
        <span>{option.label}</span>
        {checked && <Check className="chat-choice-check" size={16} aria-hidden />}
      </label>;
    })}
  </div>;
}

async function loadOldestActionable(threadId: string, signal?: AbortSignal): Promise<ViewItem | null> {
  let after = "0";
  for (;;) {
    const response = await apiFetch(`/api/v2/threads/${encodeURIComponent(threadId)}/interactions?after=${encodeURIComponent(after)}`, { signal });
    if (!response.ok) throw new Error("读取待确认操作失败");
    const data = await response.json() as { items: ViewItem[]; nextCursor?: string | null };
    const picked = pickOldestPending(data.items ?? []);
    if (picked) return picked;
    if (!data.nextCursor || !data.items?.length) return null;
    after = data.nextCursor;
  }
}

export function ApprovalBar({ threadId }: { threadId: string }) {
  return <ApprovalPanel key={threadId} threadId={threadId} />;
}

/** 与输入框一起固定在底部；答复回执只表示已接收，执行结果仍跟随服务端工具卡片。 */
function ApprovalPanel({ threadId }: { threadId: string }) {
  const view = useThreadView(threadId);
  const pendingCount = view.status?.pendingCount ?? 0;
  const [entry, setEntry] = useState<ViewItem | null>(null);
  const [acceptedId, setAcceptedId] = useState<string | null>(null);
  const [dismissedId, setDismissedId] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [open, setOpen] = useState(true);
  const [chosen, setChosen] = useState("");
  const [otherText, setOtherText] = useState("");
  const [editing, setEditing] = useState(false);
  const [modification, setModification] = useState("");
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");
  const [retry, setRetry] = useState<{ decision: "approve" | "reject"; reason: string; choice?: ChoiceAnswer; action?: "approve" | "modify" | "abandon" } | null>(null);
  const shownId = useRef<string | null>(null);
  const submitting = useRef(false);
  const panel = useRef<HTMLElement>(null);

  const reload = async (signal?: AbortSignal) => {
    const next = await loadOldestActionable(threadId, signal);
    if (signal?.aborted) return;
    // 已接收的请求保留在原位置，直到工具结果到达，避免闪回“等待确认”。
    if (next) setEntry(next);
    setError("");
  };

  useEffect(() => {
    if (!pendingCount) return;
    const abort = new AbortController();
    void reload(abort.signal).catch(caught => {
      if (!abort.signal.aborted) setError(caught instanceof Error ? caught.message : "读取失败");
    });
    return () => abort.abort();
  }, [threadId, pendingCount, view.status?.inboxSeq, view.status?.revision, view.status?.activeRun]);

  useEffect(() => {
    if (!entry || shownId.current === entry.itemId) return;
    shownId.current = entry.itemId;
    setBusy(false); submitting.current = false; setOpen(true); setChosen(""); setOtherText(""); setNotice(""); setRetry(null); setEditing(false); setModification("");
  }, [entry?.itemId]);

  useEffect(() => {
    const focus = (event: Event) => {
      const detail = (event as CustomEvent).detail;
      if (detail?.threadId !== threadId) return;
      setOpen(true);
      panel.current?.scrollIntoView({ block: "nearest", behavior: "smooth" });
      panel.current?.focus({ preventScroll: true });
    };
    window.addEventListener("chat-approval-focus", focus);
    return () => window.removeEventListener("chat-approval-focus", focus);
  }, [threadId]);

  const current = view.items.find(item => item.itemId === entry?.itemId);
  const card = (current?.item.kind === "tool-card" && current.contentVersion >= (entry?.contentVersion ?? 0) ? current.item : entry?.item.kind === "tool-card" ? entry.item : null) as ToolCardViewModel | null;
  const payload = card?.hitl?.payload as { interactionType?: string; options?: ChoiceOption[] } | undefined;
  const isChoice = payload?.interactionType === "choice";
  const options = isChoice ? payload.options?.slice(0, 20) : undefined;
  const selected = options?.find(option => option.id === chosen);
  const choiceReady = !!selected && (!selected.requiresInput || !!otherText.trim());
  const presentation = approvalPresentation(card?.hitl ?? undefined);
  const missingDetails = presentation?.approvalBlocked === true;
  const finished = !!card && (["completed", "failed", "interrupted"].includes(card.status) || card.hitl?.interactionStatus === "selected");
  const failed = card?.status === "failed";
  const stopped = card?.status === "interrupted";
  const rejected = card?.hitl?.decision === "rejected";
  const resolvedAction = rejected ? presentation?.actions.find(action => (action.reason === card?.hitl?.reason || action.id === "modify" && card?.hitl?.reason?.startsWith(action.reason + "\n\n用户修改要求：")))?.id : undefined;
  const working = !finished && (busy || !!card && !card.hitl?.canRespond);
  const title = finished ? failed ? "操作未完成" : rejected ? "本次操作未执行" : stopped ? "已停止提交" : isChoice ? "已选择" : card?.hitl?.outcomeLabel ?? "调用已结束，结果见记录"
    : working ? isChoice ? "正在处理选择" : "正在处理" : isChoice ? "请选择方案" : presentation?.operationName ?? "确认执行操作";

  useEffect(() => { if (finished) setOpen(false); }, [finished]);

  const itemId = entry?.itemId;
  const dismissResult = useCallback(() => {
    if (itemId) setDismissedId(itemId);
  }, [itemId]);

  // 回执只启动隐藏计时，后续工具结果不重置计时，也不影响下一张卡片。
  const hidden = dismissedId === itemId;
  const autoDismiss = !hidden && (acceptedId === itemId || finished);
  useEffect(() => {
    if (!autoDismiss) return;
    const timer = window.setTimeout(dismissResult, 5000);
    return () => window.clearTimeout(timer);
  }, [autoDismiss, dismissResult]);

  if (hidden || (!pendingCount && !entry)) return null;

  const act = async (decision: "approve" | "reject", action?: "approve" | "modify" | "abandon", retrying = false) => {
    if (!card?.hitl?.canRespond || finished || (submitting.current && !retrying)) return;
    if (decision === "approve" && missingDetails) return;
    const selectedAction = retrying ? retry?.action : action;
    const reason = retrying ? retry?.reason ?? "" : selectedAction === "modify" ? modification.trim() : "";
    if (selectedAction === "modify" && (!reason || reason.length > 1500)) return;
    if (isChoice && decision === "approve" && !retrying && !choiceReady) return;
    const choice = retrying ? retry?.choice : decision === "reject" ? { option_id: "__decline" }
      : { option_id: chosen, ...(selected?.requiresInput ? { other_text: otherText.trim() } : {}) };
    submitting.current = true; setBusy(true); setRetry(null); setNotice("");
    const path = `/api/threads/${encodeURIComponent(threadId)}/interactions/${encodeURIComponent(card.hitl.requestId)}/${isChoice ? "choice" : "answer"}`;
    try {
      const response = await fetch(path, { method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify(isChoice ? choice : { decision, ...(selectedAction ? { action: selectedAction, ...(selectedAction === "modify" ? { reason } : {}) } : { reason }) }),
        signal: AbortSignal.timeout(15000), credentials: "include" });
      if (!response.ok) {
        setNotice(response.status === 409 ? "状态已变化，请核对当前结果" : "暂时无法确认提交结果，请核对后再操作");
        if (response.status >= 500) setRetry({ decision, reason, choice, action: selectedAction });
        if (response.status === 400) { submitting.current = false; setBusy(false); }
      } else {
        if (itemId && shownId.current === itemId) setAcceptedId(itemId);
        setNotice("");
      }
      await getThreadStore(threadId).refresh();
      await reload();
    } catch {
      setNotice("提交结果尚未确认，请先核对状态");
      setRetry({ decision, reason, choice, action: selectedAction });
      void getThreadStore(threadId).refresh();
    }
  };

  const stopWait = async () => {
    if (!card || submitting.current || !canStopWait(card, pendingCount)) return;
    submitting.current = true;
    setBusy(true);
    try {
      const url = `/api/threads/${encodeURIComponent(threadId)}/turns/${encodeURIComponent(card.turnId)}/cancel`;
      const response = await apiFetch(url, { method: "POST", signal: AbortSignal.timeout(15000) });
      if (!response.ok || (await response.json()).status !== "cancelled") throw new Error();
      if (shownId.current === itemId) setAcceptedId(itemId ?? null);
    } catch {
      if (shownId.current === itemId) setNotice("停止结果尚未确认，请核对当前状态");
    } finally {
      void getThreadStore(threadId).refresh().then(() => reload()).catch(() => setError("暂时无法读取，请稍后重试"));
    }
  };

  const disabled = busy || !card?.hitl?.canRespond;
  const rows = presentation?.fields ?? [];
  const showChoice = isChoice && !finished;
  const prompt = card?.hitl?.askPrompt ?? "";
  // 短问题直接作标题，剩余说明原样展示。长段落留在可滚动的正文内。
  const questionTitle = showChoice && !working ? prompt.trim().match(/^.{1,48}?(?:[？?]|\r?\n|$)/)?.[0].trim() : undefined;
  const questionBody = questionTitle ? prompt.trim().slice(questionTitle.length).trim() : prompt;
  return <section ref={panel} tabIndex={-1} aria-label="审批" aria-busy={working} className={showChoice ? "chat-approval chat-choice" : "chat-approval"} data-state={finished ? "finished" : working ? "working" : "pending"}>
    <header className="chat-approval-header">
      {(!showChoice || working) && <span className="chat-approval-icon" aria-hidden>{finished ? <CheckCircle2 size={18} /> : working ? <LoaderCircle size={18} className="animate-spin" /> : <ShieldCheck size={18} />}</span>}
      <button type="button" className="chat-approval-heading" aria-expanded={open} onClick={() => setOpen(value => !value)}>
        <strong>{questionTitle ?? title}</strong>{!open && !questionTitle && <span>{presentation?.fields[0]?.displayValue ?? card?.hitl?.askPrompt ?? "有操作等待确认"}</span>}
      </button>
      {pendingCount > 1 && <span className="chat-approval-queue">还有 {pendingCount - 1} 项</span>}
      <button type="button" className="chat-approval-icon-button" aria-label={open ? "收起审批卡片" : "展开审批卡片"} onClick={() => setOpen(value => !value)}>{open ? <ChevronDown size={17} /> : <ChevronUp size={17} />}</button>
      {finished && <button type="button" className="chat-approval-icon-button" aria-label="收起审批结果" onClick={dismissResult}><X size={17} /></button>}
    </header>
    {open && <div className="chat-approval-body">
      {error && <p role="alert" className="chat-approval-notice">{error}</p>}
      {error && !card && <button type="button" onClick={() => void reload().catch(() => setError("暂时无法读取，请稍后重试"))}>重新读取</button>}
      {!card && !error && <p className="chat-approval-notice">正在读取操作内容…</p>}
      {presentation?.impactText && <p className="chat-approval-context">{presentation.impactText}</p>}
      {missingDetails && <p role="alert" className="chat-approval-notice">{presentation?.missingDetails.join("；")}</p>}
      {rows.length ? <dl className="chat-approval-summary">{rows.map(row => <div key={row.key}><dt>{row.label}</dt><dd>{row.displayValue}</dd></div>)}</dl>
        : questionBody && <p className="chat-approval-question">{questionBody}</p>}
      {showChoice && <ChoiceOptions options={options ?? []} chosen={chosen} otherText={otherText} disabled={disabled}
        onSelect={(id, text) => { setChosen(id); setOtherText(text); }} />}
      {card?.hitl && !finished && !editing && <div className="chat-approval-actions">
        {isChoice ? <>
          <button type="button" disabled={disabled} onClick={() => void act("reject")}>都不合适</button>
          <button type="button" className="chat-approval-primary" disabled={disabled || !choiceReady} onClick={() => void act("approve")}>{working ? "处理中…" : "确认选择"}</button>
        </> : presentation?.actions.map(action => <button type="button" key={action.id}
          className={action.id === "approve" ? "chat-approval-primary" : action.id === "abandon" ? "chat-approval-cancel" : undefined}
          disabled={disabled || action.id === "approve" && missingDetails} onClick={() => { if (action.id === "modify") { setEditing(true); setNotice(""); } else void act(action.decision, action.id); }}>
          {working && action.id === "approve" ? "处理中…" : action.label}
        </button>)}
        {canStopWait(card, pendingCount) && <button type="button" disabled={disabled}
          onClick={() => void stopWait()}>停止本轮等待，保留协作任务</button>}
      </div>}
      {editing && !finished && <form className="chat-approval-edit" onSubmit={event => { event.preventDefault(); void act("reject", "modify"); }}>
        <label htmlFor="approval-modification">修改要求</label>
        <textarea id="approval-modification" aria-label="修改要求" autoFocus rows={3} maxLength={1500}
          placeholder="例如：改到明天下午三点，时长一小时，再加入一位参会人。"
          value={modification} disabled={disabled} onChange={event => setModification(event.target.value)} />
        <div className="chat-approval-actions">
          <button type="button" disabled={disabled} onClick={() => setEditing(false)}>返回审批</button>
          <button type="submit" className="chat-approval-primary" disabled={disabled || !modification.trim()}>{working ? "提交中…" : "提交修改"}</button>
        </div>
      </form>}
      {notice && !finished && <p role="status" className="chat-approval-notice">{notice}</p>}
      {stopped && <p className="chat-approval-notice">{resolvedAction === "modify" ? "请在输入框补充修改要求，修改后会重新申请审批。" : rejected ? "本次操作已放弃。" : "任务已停止，请核对当前执行记录。"}</p>}
      {failed && <p role="alert" className="chat-approval-notice">{card?.error ?? "请查看工具执行结果后再重试。"}</p>}
      {card && notice && !finished && <div className="chat-approval-recovery">
        <button type="button" onClick={() => void getThreadStore(threadId).refresh().then(() => reload()).catch(() => setError("状态暂时不可读，请稍后重试"))}>核对当前状态</button>
        {retry && card.hitl?.canRespond && <button type="button" onClick={() => void act(retry.decision, retry.action, true)}>重试同一提交</button>}
      </div>}
    </div>}
  </section>;
}
