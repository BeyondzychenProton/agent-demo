import { useEffect, useRef, useState } from "react";
import { ChevronDown, ChevronUp, CheckCircle2, LoaderCircle, ShieldCheck, X } from "lucide-react";

import { apiFetch } from "@/auth/api";
import { pickOldestPending } from "@/components/chat/pickOldestPending";
import { getThreadStore, useThreadView, type ViewItem } from "@/readmodel/threadStore";
import type { ToolCardViewModel } from "@/types/chat";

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
  const [busy, setBusy] = useState(false);
  const [open, setOpen] = useState(true);
  const [chosen, setChosen] = useState("");
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");
  const [retry, setRetry] = useState<{ decision: "approve" | "reject" | "cancel"; reason: string; option?: string } | null>(null);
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
    setBusy(false); submitting.current = false; setOpen(true); setChosen(""); setNotice(""); setRetry(null);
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
  const payload = card?.hitl?.payload as { interactionType?: string; options?: { id: string; label: string }[]; approvalSummary?: Record<string, string>; approvalSummaryIncomplete?: boolean } | undefined;
  const isChoice = payload?.interactionType === "choice";
  const summary = payload?.approvalSummary;
  const booking = !!summary && card?.name === "room_reserve";
  const cancelling = !!summary && card?.name === "meeting_cancel";
  const missingDetails = cancelling && payload?.approvalSummaryIncomplete === true;
  const finished = !!card && (["completed", "failed", "interrupted"].includes(card.status) || card.hitl?.interactionStatus === "selected");
  const failed = card?.status === "failed";
  const stopped = card?.status === "interrupted";
  const working = !finished && (busy || !!card && !card.hitl?.canRespond);
  const title = finished ? failed ? "操作未完成" : stopped ? "已停止提交" : isChoice ? "已选择" : booking ? "预约成功" : summary ? "预约已取消" : "操作已完成"
    : working ? isChoice ? "正在处理选择" : booking ? "正在提交预约" : "正在处理" : isChoice ? "请选择方案" : booking ? "确认会议室预约" : summary ? "取消会议预约" : "确认执行操作";

  useEffect(() => { if (finished) setOpen(false); }, [finished]);

  if (!pendingCount && !entry) return null;

  const act = async (decision: "approve" | "reject" | "cancel", retrying = false) => {
    if (!card?.hitl?.canRespond || finished || (submitting.current && !retrying)) return;
    if (decision === "approve" && missingDetails) return;
    const reason = retrying && retry ? retry.reason : decision === "cancel" ? "用户取消本次操作，请结束办理，不再申请执行。" : cancelling && decision === "reject"
      ? missingDetails ? "请先在本轮查询我的会议列表，按原预约编号补齐会议主题、时间、会议室和参会人，再重新发起取消工具审批；查询不到目标时停止取消。"
        : "用户需要选择其他会议，请查询我的会议列表并等待用户选择新的目标，不要自动再次申请取消原会议。" : summary && decision === "reject"
      ? "用户需要修改预约信息，请询问要修改的字段并等待补充，不要重复申请相同预约。" : "";
    const option = retrying ? retry?.option : decision === "reject" ? "__decline" : chosen;
    submitting.current = true; setBusy(true); setRetry(null); setNotice("正在提交…");
    const path = `/api/threads/${encodeURIComponent(threadId)}/interactions/${encodeURIComponent(card.hitl.requestId)}/${isChoice ? "choice" : "answer"}`;
    try {
      const response = await fetch(path, { method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify(isChoice ? { option_id: option } : { decision: decision === "cancel" ? "reject" : decision, reason }),
        signal: AbortSignal.timeout(15000), credentials: "include" });
      if (!response.ok) {
        setNotice(response.status === 409 ? "状态已变化，请核对当前结果" : "暂时无法确认提交结果，请核对后再操作");
        if (response.status >= 500) setRetry({ decision, reason, option });
        if (response.status === 400) { submitting.current = false; setBusy(false); }
      } else setNotice("答复已接收，正在等待执行结果…");
      await getThreadStore(threadId).refresh();
      await reload();
    } catch {
      setNotice("提交结果尚未确认，请先核对状态");
      setRetry({ decision, reason, option });
      void getThreadStore(threadId).refresh();
    }
  };

  const disabled = busy || !card?.hitl?.canRespond;
  const compact = { ...summary };
  const start = summary?.["开始时间"]?.match(/^(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2}):\d{2}/);
  const end = summary?.["结束时间"]?.match(/^(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2}):\d{2}/);
  if (start && end) {
    delete compact["开始时间"]; delete compact["结束时间"]; delete compact["时长"];
    compact["时间"] = `${start[1]} ${start[2]}–${start[1] === end[1] ? end[2] : `${end[1]} ${end[2]}`} · ${summary?.["时长"] ?? ""}（北京时间）`;
  }
  const rows = Object.entries(compact).filter(([label, value]) => label !== "备注" || !!value && value !== "无")
    .sort(([a], [b]) => ["会议主题", "会议室", "时间", "参会人", "备注", "预约编号"].indexOf(a) - ["会议主题", "会议室", "时间", "参会人", "备注", "预约编号"].indexOf(b));
  return <section ref={panel} tabIndex={-1} aria-label="审批" aria-busy={working} className="chat-approval" data-operation={cancelling ? "cancel" : "other"} data-state={finished ? "finished" : working ? "working" : "pending"}>
    <header className="chat-approval-header">
      <span className="chat-approval-icon" aria-hidden>{finished ? <CheckCircle2 size={18} /> : working ? <LoaderCircle size={18} className="animate-spin" /> : <ShieldCheck size={18} />}</span>
      <button type="button" className="chat-approval-heading" aria-expanded={open} onClick={() => setOpen(value => !value)}>
        <strong>{title}</strong>{!open && <span>{summary?.["会议主题"] ?? summary?.["预约编号"] ?? card?.hitl?.askPrompt ?? "有操作等待确认"}</span>}
      </button>
      {pendingCount > 1 && <span className="chat-approval-queue">还有 {pendingCount - 1} 项</span>}
      <button type="button" className="chat-approval-icon-button" aria-label={open ? "收起审批卡片" : "展开审批卡片"} onClick={() => setOpen(value => !value)}>{open ? <ChevronDown size={17} /> : <ChevronUp size={17} />}</button>
      {finished && <button type="button" className="chat-approval-icon-button" aria-label="收起审批结果" onClick={() => { setEntry(null); setBusy(false); submitting.current = false; }}><X size={17} /></button>}
    </header>
    {open && <div className="chat-approval-body">
      {error && <p role="alert" className="chat-approval-notice">{error}</p>}
      {error && !card && <button type="button" onClick={() => void reload().catch(() => setError("暂时无法读取，请稍后重试"))}>重新读取</button>}
      {!card && !error && <p className="chat-approval-notice">正在读取操作内容…</p>}
      {cancelling && !finished && <p className="chat-approval-context">{missingDetails ? "尚未获取这场会议的完整详情，请先补齐信息再确认取消。" : "即将取消以下会议，确认后将释放该会议室时段。"}</p>}
      {summary ? <dl className="chat-approval-summary">{rows.map(([label, value]) => <div key={label} className={label === "时间" ? "chat-approval-time" : undefined}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>
        : card?.hitl && <p className="chat-approval-question">{card.hitl.askPrompt}</p>}
      {isChoice && !finished && <div className="chat-choice-options">{payload?.options?.slice(0, 20).map(option => <label key={option.id}>
        <input type="radio" name="business-choice" checked={chosen === option.id} disabled={disabled} onChange={() => setChosen(option.id)} />{option.label}</label>)}</div>}
      {card?.hitl && !finished && <div className="chat-approval-actions">
        <button type="button" className="chat-approval-primary" disabled={disabled || missingDetails || isChoice && !chosen} onClick={() => void act("approve")}>{working ? "处理中…" : isChoice ? "确认选择" : booking ? "确认预约" : cancelling ? "确认取消预约" : "确认执行"}</button>
        {!isChoice && <button type="button" disabled={disabled} onClick={() => void act("reject")}>{cancelling ? missingDetails ? "补齐会议详情" : "选择其他会议" : summary ? "修改信息" : "不执行"}</button>}
        {(isChoice || summary) && <button type="button" disabled={disabled} onClick={() => void act(isChoice ? "reject" : "cancel")} className="chat-approval-cancel">{isChoice ? "都不合适" : cancelling ? "保留预约" : "取消"}</button>}
      </div>}
      {notice && !finished && <p role="status" className="chat-approval-notice">{notice}</p>}
      {stopped && <p className="chat-approval-notice">请在输入框补充修改要求，或开始新的请求。</p>}
      {failed && <p role="alert" className="chat-approval-notice">{card?.error ?? "请查看工具执行结果后再重试。"}</p>}
      {card && <details className="chat-approval-details"><summary>查看执行详情</summary>
        <p>工具：{card.name}</p><pre>{JSON.stringify(card.arguments ?? card.hitl?.payload, null, 2)}</pre>
        <button type="button" onClick={() => void getThreadStore(threadId).refresh().then(() => reload()).catch(() => setError("状态暂时不可读，请稍后重试"))}>核对当前状态</button>
        {retry && card.hitl?.canRespond && <button type="button" onClick={() => void act(retry.decision, true)}>重试同一提交</button>}
      </details>}
    </div>}
  </section>;
}
