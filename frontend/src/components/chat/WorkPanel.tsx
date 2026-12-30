import { useCallback, useContext, useEffect, useRef, useState } from "react";
import { ChevronRight, ClipboardList, RefreshCw, X } from "lucide-react";
import { apiFetch } from "@/auth/api";
import { submissionBlocked, useThreadView } from "@/readmodel/threadStore";
import { submitMessage } from "@/readmodel/submitMessage";
import { UiCapabilitiesContext } from "@/components/openui/capabilities";
import type { ApprovalPresentation } from "@/types/chat";
import "./work-panel.css";

type Todo = {
  requestId: string; question: string; options?: { id: string; label: string; requiresInput?: boolean }[];
  presentation?: ApprovalPresentation; canRespond: boolean; canCancel: boolean; warning?: string;
};
type Entry = {
  id: string; workId: string; turnId: string; agentId: string; role: string;
  goal: string; status: string; result?: string; todos: Todo[]; receipt?: string; reference?: string;
  usage?: { modelCalls: number; reportedCalls: number; inputTokens?: number | null; outputTokens?: number | null; activeMillis?: number | null };
  evidence: { tool: string; toolCallId: string; seq: number; state: string }[];
};
type Task = { taskId: string; title: string; status: string; entries: Entry[] };
type Board = { tasks: Task[]; unavailable: number };
type Decision = { action: "approve" | "reject" | "choose" | "cancel"; optionId?: string; otherText?: string; reason?: string };
const states: Record<string,string> = {
  confirmed: "回执已确认",
  queued: "排队中", running: "进行中", waiting: "等待处理", verify: "结果待核实", needs_input: "待补充",
  returned: "已交回", partial: "部分交回", cancelled: "已取消", stopped: "已停止", failed: "执行失败", declined: "操作已拒绝",
};
const receipts: Record<string,string> = { CREATED: "预约已创建，待核验", VERIFIED: "预约已核验", CANCELLED: "预约已取消" };

export type WorkReference = { reference: string; label: string; receiptOnly?: boolean };
type PanelProps = { threadId: string; onQuote: (quote: WorkReference) => void };
export function WorkPanel({ threadId, onQuote }: PanelProps) {
  const enabled = useContext(UiCapabilitiesContext).specialists === true;
  return enabled ? <BoardPanel key={threadId} threadId={threadId} onQuote={onQuote} /> : null;
}

function BoardPanel({ threadId, onQuote }: PanelProps) {
  const thread = useThreadView(threadId);
  const url = "/api/sessions/" + encodeURIComponent(threadId) + "/work";
  const [board, setBoard] = useState<Board>({ tasks: [], unavailable: 0 });
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  const [failed, setFailed] = useState(false);
  const [open, setOpen] = useState(false);
  const dialog = useRef<HTMLDialogElement>(null);
  const submitting = useRef(false);
  const version = useRef(0);
  const entries = board.tasks.flatMap(t => t.entries);
  const count = entries.reduce((n, e) => n + e.todos.length, 0);
  const running = entries.some(e => ["queued","running"].includes(e.status) || e.todos.some(t => !t.canCancel));
  const verify = entries.filter(e => e.status === "verify").length;
  const refresh = useCallback(async (manual = false) => {
    if (submitting.current) return;
    const seq = ++version.current;
    try {
      const response = await apiFetch(url, { cache: "no-store", signal: AbortSignal.timeout(12000) });
      if (!response.ok && response.status !== 404) throw new Error();
      const next: Board = response.status === 404 ? { tasks: [], unavailable: 0 } : await response.json();
      if (seq !== version.current) return;
      setBoard(next);
      setFailed(false);
      if (manual) { setUncertain(false); setNotice(""); }
    } catch {
      if (seq === version.current) {
        setFailed(true);
        setBoard({ tasks: [], unavailable: 0 });
      }
    }
  }, [url]);
  // 主会话的 SSE 只用来提示重新读取。岗位暂停及恢复仍由各自的日志决定。
  const active = !!thread.status?.activeRun || !!thread.status?.busy;
  useEffect(() => {
    const check = () => { if (!document.hidden) void refresh(); };
    check();
    const timer = window.setInterval(check, open || running || active ? 3000 : 30000);
    document.addEventListener("visibilitychange", check);
    return () => { window.clearInterval(timer); document.removeEventListener("visibilitychange", check); version.current++; };
  }, [refresh, open, running, active, thread.status?.inboxSeq]);

  const answer = async (entry: Entry, todo: Todo, decision: Decision) => {
    if (submitting.current || uncertain || failed) return;
    submitting.current = true; version.current++; setBusy(true); setNotice("正在提交…");
    try {
      const { agentId, workId, turnId } = entry;
      const response = await apiFetch(url + "/decision", { method: "POST",
        headers: { "Content-Type": "application/json" }, signal: AbortSignal.timeout(15000),
        body: JSON.stringify({ agentId, workId, turnId, requestId: todo.requestId, ...decision }) });
      if (response.status !== 202) throw new Error();
      setNotice(decision.action === "cancel" ? "取消请求已接收" : "答复已接收，请以岗位进度和业务回执为准");
    } catch {
      setUncertain(true);
      setNotice("答复结果待核实。请核对原请求，系统不会自动重发。");
    } finally {
      submitting.current = false;
      await refresh();
      setBusy(false);
    }
  };

  if (!failed && !board.tasks.length && !board.unavailable && !uncertain) return null;
  const summary = failed ? "读取失败" : uncertain ? "答复待核实" : count ? count + " 项待办" : verify ? verify + " 项待核实"
    : running ? "进行中" : board.tasks.length ? states[board.tasks[0].status] : "部分岗位不可用";
  return <div className="work-panel">
    <button type="button" className="work-trigger" onClick={() => { dialog.current?.showModal(); setOpen(true); }}>
      <ClipboardList size={16} aria-hidden />协作任务
      <span className="work-summary" aria-live="polite">{summary}</span>
      <span className="work-caption">{board.tasks[0]?.title}</span><ChevronRight size={15} aria-hidden />
    </button>
    <dialog ref={dialog} className="work-dialog" aria-label="协作任务" onClose={() => setOpen(false)}>
      <div className="work-top">
        <strong>协作任务</strong>
        <button type="button" disabled={busy} onClick={() => void refresh(true)}><RefreshCw size={14} />核对进度</button>
        <button type="button" aria-label="关闭协作任务" onClick={() => dialog.current?.close()}><X size={17} /></button>
      </div>
      <div className="work-content">
        {notice && <p role="status">{notice}</p>}
        {failed && <p role="alert">暂时无法读取岗位进度，请稍后核对。</p>}
        {board.unavailable > 0 && <p>部分岗位当前不可用，已隐藏相关内容。</p>}
        {board.tasks.map(task => <section key={task.taskId}>
          <div className="work-line"><h3>{task.title}</h3><span>{states[task.status]}</span></div>
          {task.entries.map(entry => <article key={entry.id}>
            <div className="work-line"><b>{entry.role}</b><span>{states[entry.status]}</span></div>
            <p className="work-goal">{entry.goal}</p>
            {entry.receipt && receipts[entry.receipt] && <p className="work-receipt">会议系统回执 · {receipts[entry.receipt]}</p>}
            {entry.status === "verify" && <p className="work-warning">请核对原业务记录，避免重复提交。岗位回复不代表业务已生效。</p>}
            {entry.result && <p className="work-result">{entry.result}</p>}
            {entry.reference && <button type="button" className="work-quote" disabled={busy || uncertain || failed}
              onClick={() => onQuote({reference: entry.reference!, receiptOnly: !!entry.receipt, label: entry.receipt
                ? "历史回执 · " + receipts[entry.receipt] : entry.role + " · " + task.title})}>
              {entry.receipt ? "仅引用回执状态到新对话" : "引用到新对话"}</button>}
            {entry.usage && entry.usage.modelCalls > 0 && <details>
              <summary>岗位用量 · 模型调用 {entry.usage.modelCalls} 次</summary>
              {entry.usage.inputTokens != null && entry.usage.outputTokens != null
                ? <div>输入 {entry.usage.inputTokens.toLocaleString()} · 输出 {entry.usage.outputTokens.toLocaleString()} Token</div>
                : <div>用量未完整返回，已收到 {entry.usage.reportedCalls}/{entry.usage.modelCalls} 次</div>}
              {entry.usage.activeMillis != null && <div>运行 {(entry.usage.activeMillis / 1000).toFixed(2)} 秒，不含排队和人工等待</div>}
            </details>}
            {!!entry.evidence.length && <details><summary>调用记录 · {entry.evidence.length}</summary>
              {entry.evidence.map(item => <div key={item.seq + item.toolCallId}>#{item.seq} {item.tool} · {item.state}</div>)}
            </details>}
            {entry.todos.map(todo => <Request key={entry.turnId + todo.requestId} todo={todo}
              disabled={busy || uncertain || failed} send={decision => void answer(entry,todo,decision)} />)}
          </article>)}
          <button type="button" className="work-review" disabled={busy || submissionBlocked(thread) || uncertain}
            onClick={() => void submitMessage(threadId,
              "请汇总协作任务（" + task.taskId + "）的交付、依据和未解决事项。仅查询，不发起新操作。",
              { onStarted: () => dialog.current?.close() })}>请主助手汇总</button>
        </section>)}
      </div>
    </dialog>
  </div>;
}

function Request({ todo, disabled, send }: { todo: Todo; disabled: boolean; send: (decision: Decision) => void }) {
  const [optionId, setOption] = useState("");
  const [other, setOther] = useState("");
  const [reason, setReason] = useState("");
  const [cancel, setCancel] = useState(false);
  const p = todo.presentation;
  const custom = todo.options?.find(item => item.id === optionId)?.requiresInput;
  return <div className="work-request">
    <strong>{p?.operationName || todo.question}</strong>
    {todo.warning && <p className="work-warning">{todo.warning}</p>}
    {p && <>
      {p.impactText && <p>{p.impactText}</p>}
      <dl>{p.fields.map(field => <div key={field.key}><dt>{field.label}</dt><dd>{field.displayValue}</dd></div>)}</dl>
      {p.missingDetails.map((note,i) => <p className="work-warning" key={i}>{note}</p>)}
      <textarea disabled={disabled || !todo.canRespond} aria-label="拒绝原因或修改要求" maxLength={1500}
        value={reason} onChange={e => setReason(e.target.value)} rows={1} placeholder="拒绝原因或修改要求（可选）" />
      <div className="work-actions">
        <button type="button" className="work-primary" disabled={disabled || !todo.canRespond || p.approvalBlocked || !!reason.trim()}
          onClick={() => send({action:"approve"})}>{p.actions.find(a => a.id==="approve")?.label || "批准本次操作"}</button>
        <button type="button" disabled={disabled || !todo.canRespond}
          onClick={() => send({action:"reject",reason:reason.trim()})}>{reason.trim() ? "拒绝并反馈" : "拒绝操作"}</button>
      </div>
    </>}
    {todo.options && <>
      <select aria-label="选择方案" disabled={disabled || !todo.canRespond} value={optionId}
        onChange={e => { setOption(e.target.value); setOther(""); }}>
        <option value="">请选择</option>
        {todo.options.map(item => <option key={item.id} value={item.id}>{item.label}</option>)}
        <option value="__decline">不采用这些方案</option>
      </select>
      {custom && <textarea aria-label="自填方案" maxLength={1000} value={other} onChange={e => setOther(e.target.value)} />}
      <button type="button" className="work-primary" disabled={disabled || !todo.canRespond || !optionId || (custom && !other.trim())}
        onClick={() => send({action:"choose",optionId,otherText:custom ? other.trim() : undefined})}>提交选择</button>
    </>}
    {todo.canCancel && (cancel ? <div className="work-actions">
      <button type="button" disabled={disabled} onClick={() => send({action:"cancel"})}>确认取消本轮全部待答请求</button>
      <button type="button" onClick={() => setCancel(false)}>返回</button>
    </div> : <button type="button" disabled={disabled} onClick={() => setCancel(true)}>取消本轮待答</button>)}
  </div>;
}
