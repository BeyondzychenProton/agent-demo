import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { Copy, ThumbsUp, ThumbsDown, RotateCw, ChevronLeft, ChevronRight } from "lucide-react";
import { apiFetch } from "@/auth/api";
import { getThreadStore, useThreadView, type ViewItem } from "@/readmodel/threadStore";
import { originalDisplay, type AnswerDisplay } from "../openui/answerDisplay";
import { isCompletedAnswer } from "@/types/chat";

interface Feedback { rating: "up" | "down" | null; reason: string; revision: number }
interface Version { id: string; status: string; error?: string }
interface Answer { contentHash: string; canRegenerate: boolean; versions: Version[]; feedback: Record<string, Feedback> }
interface Body { id: string; status: string; text?: string; error?: string }
interface State {
  threadId: string; data: Record<string, Answer>; selected: Record<string, string>; text: Record<string, string>;
  choose: (message: string, version: string) => Promise<void>; refresh: () => Promise<void>;
  setRating: (message: string, version: string, rating: Feedback["rating"], reason: string) => Promise<void>;
  regenerate: (message: string) => Promise<void>; copy: (message: string, version: string) => Promise<void>;
  busy: boolean; error: string; activeRun: string | null;
}
const Context = createContext<State | null>(null);
async function json<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await apiFetch(url, init);
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw Object.assign(new Error(data.error ?? "操作暂未完成，请重试"), { status: response.status });
  return data as T;
}

/** 每个会话一个小型附加状态容器，窗口行卸载不丢失所选版本。 */
export function AnswerActionsProvider({ threadId, messageIds, children }: { threadId: string; messageIds: string[]; children: ReactNode }) {
  const view = useThreadView(threadId);
  const [data, setData] = useState<Record<string, Answer>>({});
  const [selected, setSelected] = useState<Record<string, string>>({});
  const [text, setText] = useState<Record<string, string>>({});
  const busy = view.submissionBlocked;
  const [error, setError] = useState("");
  const [poll, setPoll] = useState(0);
  const generation = useRef(0);
  const metadataRequest = useRef(0);
  const pending = useRef<{ message: string; requestId: string; hash: string; variantId?: string } | undefined>(undefined);
  const ids = messageIds.slice(0, 40).join("\n");
  const base = `/api/threads/${encodeURIComponent(threadId)}/answers`;
  const path = (message: string) => `${base}/${encodeURIComponent(message)}`;
  const body = (message: string, version: string) => json<Body>(`${path(message)}/variants/${encodeURIComponent(version)}`);
  const refresh = async () => {
    const epoch = generation.current;
    const request = ++metadataRequest.current;
    const result = await json<Record<string, Answer>>(`${base}/metadata`, { method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ message_ids: ids ? ids.split("\n") : [] }) });
    if (epoch === generation.current && request === metadataRequest.current) setData(current => ({ ...current, ...result }));
  };
  useEffect(() => {
    generation.current++;
    return () => { generation.current++; };
  }, [threadId]);
  useEffect(() => {
    let active = true;
    if (ids) void refresh().catch(caught => { if (active) setError(caught.message); });
    return () => { active = false; };
  }, [ids, view.status?.activeRun, view.status?.pendingCount, view.submission?.phase, poll]);
  useEffect(() => {
    if (view.submission?.phase === "sending") setSelected({});
  }, [view.submission?.requestId, view.submission?.phase]);

  const choose = async (message: string, version: string) => {
    if (version !== "original") {
      const value = await body(message, version);
      if (value.status !== "COMPLETED") throw new Error(value.error ?? "该版本尚未完成");
      setText(current => ({ ...current, [version]: value.text ?? "" }));
    }
    setSelected(current => ({ ...current, [message]: version }));
  };
  const copy = async (message: string, version: string) => {
    const value = await body(message, version);
    if (value.status !== "COMPLETED") throw new Error("回答尚未完成");
    const { readableMarkdown } = await import("../openui/markdown");
    await navigator.clipboard.writeText(readableMarkdown(value.text ?? ""));
  };
  const setRating = async (message: string, version: string, rating: Feedback["rating"], reason: string) => {
    const current = data[message]?.feedback[version];
    const saved = await json<Feedback>(`${path(message)}/feedback`, { method: "PUT", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ version_key: version, rating, reason, expected_revision: current?.revision ?? 0 }) });
    metadataRequest.current++;
    setData(rows => ({ ...rows, [message]: { ...rows[message]!, feedback: { ...rows[message]?.feedback, [version]: saved } } }));
  };
  const regenerate = async (message: string) => {
    let task = pending.current;
    if (task && task.message !== message) throw new Error("请先核对上一条重写结果");
    if (!task) {
      task = { message, requestId: crypto.randomUUID(), hash: data[message]!.contentHash };
      pending.current = task;
    }
    try {
      const received = await json<Body>(`${path(message)}/variants`, { method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ request_id: task.requestId, source_content_hash: task.hash }) });
      task.variantId = received.id;
    } catch (error) {
      const status = (error as { status?: number }).status;
      if (status && status < 500) pending.current = undefined;
      throw error;
    } finally { setPoll(value => value + 1); }
  };
  // 用同一请求确认结果；窗口切换和刷新可从已持久化任务恢复轮询。
  useEffect(() => {
    let active = true;
    const pendingVersion = Object.entries(data).flatMap(([message, answer]) => answer.versions.map(version => ({ message, ...version })))
      .find(version => ["PENDING", "RUNNING"].includes(version.status));
    const task = pending.current;
    const message = task?.message ?? pendingVersion?.message;
    const variant = task?.variantId ?? pendingVersion?.id;
    const uncertain = !!task && !variant;
    const inProgress = !!message && (!!variant || uncertain);
    getThreadStore(threadId).setRewriting(inProgress);
    if (!inProgress) return;
    let timer: ReturnType<typeof setTimeout>;
    const check = async () => {
      try {
        let value: Body;
        if (variant) value = await body(message!, variant);
        else {
          value = await json<Body>(`${path(message!)}/variants`, { method: "POST", headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ request_id: task!.requestId, source_content_hash: task!.hash }) });
          if (pending.current) pending.current.variantId = value.id;
        }
        if (!active) return;
        if (["COMPLETED", "FAILED"].includes(value.status)) {
          pending.current = undefined; getThreadStore(threadId).setRewriting(false);
          setData(rows => rows[message!] ? ({ ...rows, [message!]: { ...rows[message!]!, versions: rows[message!]!.versions
            .map(version => version.id === value.id ? { ...version, status: value.status, error: value.error } : version) } }) : rows);
          if (value.status === "COMPLETED") {
            setText(rows => ({ ...rows, [value.id]: value.text ?? "" }));
            setSelected(rows => ({ ...rows, [message!]: value.id }));
            setError("");
          } else setError(value.error ?? "重写未完成，请重新生成");
          await refresh(); return;
        }
      } catch (caught) {
        if (active) setError(caught instanceof Error ? caught.message : "正在核对重写结果");
        const status = (caught as { status?: number }).status;
        if (status && status < 500) { pending.current = undefined; getThreadStore(threadId).setRewriting(false); return; }
      }
      if (active) timer = setTimeout(() => void check(), 1500);
    };
    void check();
    return () => { active = false; clearTimeout(timer); };
  }, [data, poll, threadId]);
  return <Context.Provider value={{ threadId, data, selected, text, choose, copy, refresh, setRating, regenerate, busy, error, activeRun: view.status?.activeRun ?? null }}>
    {children}
  </Context.Provider>;
}

export function AssistantAnswer({ entry, children }: { entry: ViewItem; children: (display: AnswerDisplay) => ReactNode }) {
  const state = useContext(Context);
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [reason, setReason] = useState("");
  const item = entry.item;
  if (item.kind !== "message") return null;
  const message = item.messageId;
  const selected = state?.selected[message] ?? "original";
  const answer = state?.data[message];
  const versions = ["original", ...(answer?.versions.filter(v => v.status === "COMPLETED").map(v => v.id) ?? [])];
  const index = Math.max(0, versions.indexOf(selected));
  const rating = answer?.feedback[selected];
  useEffect(() => { setReason(rating?.reason ?? ""); }, [selected, rating?.reason]);
  const run = async (action: () => Promise<void>, success = "") => {
    if (busy) return;
    setBusy(true); setNotice("");
    try { await action(); setNotice(success); }
    catch (error) { setNotice(error instanceof Error ? error.message : "操作失败"); await state?.refresh().catch(() => {}); }
    finally { setBusy(false); }
  };
  return <div>
    {children(selected === "original" ? originalDisplay(entry) : { text: state?.text[selected] ?? "", versionKey: selected, source: "variant", completeness: "full", phase: "completed" })}
    {item.completion === "incomplete" && <p className="chat-action-notice">本次输出未完成。</p>}
    {selected !== "original" && <p className="chat-version-notice">仅重写展示，后续对话以原始回答为准。
      <button type="button" onClick={() => void state?.choose(message, "original")}>查看原回答</button></p>}
    {selected === "original" && Object.entries(entry.details).length > 0 && <p className="chat-action-notice">完整内容可在下方展开。</p>}
    {isCompletedAnswer(item) && state && state.activeRun !== item.runId && <>
      <div className="chat-message-actions" aria-label="回答操作">
        <button type="button" aria-label="复制回答" title="复制" disabled={busy} onClick={() => void run(() => state.copy(message, selected), "已复制")}><Copy size={14}/></button>
        <button type="button" aria-label="赞" title="赞" aria-pressed={rating?.rating === "up"} disabled={busy || !answer}
          onClick={() => void run(() => state.setRating(message, selected, rating?.rating === "up" ? null : "up", ""))}><ThumbsUp size={14}/></button>
        <button type="button" aria-label="踩" title="踩" aria-pressed={rating?.rating === "down"} disabled={busy || !answer}
          onClick={() => void run(() => state.setRating(message, selected, rating?.rating === "down" ? null : "down", ""))}><ThumbsDown size={14}/></button>
        {answer?.canRegenerate && <button type="button" aria-label="重新生成回答" title="重新生成" disabled={busy || state.busy}
          onClick={() => void run(() => state.regenerate(message))}><RotateCw size={14}/></button>}
        {versions.length > 1 && <>
          <button type="button" aria-label="上一个回答版本" disabled={busy || index === 0} onClick={() => void run(() => state.choose(message, versions[index - 1]!))}><ChevronLeft size={14}/></button>
          <span className="chat-version-number">{index + 1}/{versions.length}</span>
          <button type="button" aria-label="下一个回答版本" disabled={busy || index >= versions.length - 1} onClick={() => void run(() => state.choose(message, versions[index + 1]!))}><ChevronRight size={14}/></button>
        </>}
      </div>
      {rating?.rating === "down" && <form className="chat-feedback-reason" onSubmit={event => { event.preventDefault(); void run(() => state.setRating(message, selected, "down", reason), "已保存反馈"); }}>
        <input aria-label="点踩原因（可选）" placeholder="哪里可以改进？（可选）" maxLength={2000} value={reason} onChange={event => setReason(event.target.value)} />
        <button type="submit" disabled={busy}>保存</button>
      </form>}
      {(notice || state.error) && <p className="chat-action-notice" role="status">{notice || state.error}</p>}
    </>}
  </div>;
}
