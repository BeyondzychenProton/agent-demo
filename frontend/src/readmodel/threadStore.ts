import { currentUiDeclaration } from "@/components/openui/capabilities";
import { publishThreadTitle, type ThreadTitleUpdate } from "./threadTitles";
import { useMemo, useSyncExternalStore } from "react";
import type { ChatItem } from "@/types/chat";
import { localSubmissionReceipt, type SubmissionSpec } from "@/components/openui/submissionReceipt";

export interface ViewItem {
  itemId: string;
  orderKey: number;
  contentVersion: number;
  item: ChatItem;
  details: Record<string, { bytes: number; encoding: string }>;
  localPhase?: Submission["phase"];
}
export interface ProjectionStatus {
  syncState: string; activeRun: string | null; execSeq: number; inboxSeq: number;
  revision: number; pendingCount: number;
  busy?: boolean;
  commands?: { commandId: string; turnId: string; runId: string | null; status: string; reason?: string; acceptedAt?: number }[];
}
export interface Submission {
  workReference?: string;
  attachmentIds?: readonly string[];
  uiSubmission?: SubmissionSpec;
  uiVersion?: string; uiChannel?: string; htmlUiVersion?: string;
  selectedSkill?: { name: string; contentHash: string };
  requestId: string; text: string; phase: "sending" | "accepted" | "uncertain" | "completed" | "rejected";
  commandId?: string; turnId?: string; error?: string; lastMessageTime?: number;
}
interface Page {
  items: ViewItem[]; snapshotToken: string; nextCursor: string | null;
  hasMore: boolean; eventCursor: string; projectionUpdatedAt: number;
}
interface Response { unregistered?: boolean; page: Page; status: ProjectionStatus }
export interface ThreadState {
  reconnect?: number;
  rewriting?: boolean;
  items: ViewItem[]; status?: ProjectionStatus; loading: boolean; error?: string;
  hasMore: boolean; fetching: boolean; hasNewer?: boolean;
  historyError?: "older" | "newer";
  submission?: Submission;
}

export function submissionBlocked(state: ThreadState) {
  return !!state.rewriting || state.loading || !state.status || state.status.syncState !== "ready" || !!state.status.busy
    || !!state.status.activeRun || (state.status.pendingCount > 0)
    || !!(state.submission && !["completed", "rejected"].includes(state.submission.phase));
}

/** 待发送气泡与权威历史分开；收到同一 turn 的用户消息后移除本地副本。 */
export function displayItems(state: ThreadState): ViewItem[] {
  const submission = state.submission;
  if (!submission || state.items.some(entry => entry.item.kind === "message" && entry.item.role === "user"
      && !!submission.turnId && entry.item.turnId === submission.turnId)) return state.items;
  return [...state.items, {
    itemId: "local:" + submission.requestId, orderKey: Number.MAX_SAFE_INTEGER, contentVersion: 0, details: {},
    localPhase: submission.phase,
    item: { kind: "message", messageId: "local:" + submission.requestId, turnId: submission.turnId ?? "",
      runId: "", role: "user", text: submission.text, partial: false, uiSubmission: localSubmissionReceipt(submission.text, submission.uiSubmission) },
  }];
}

/** 历史页与实时更新共用稳定键；较旧页面不能覆盖已经收到的新版本。 */
export function mergeItems(current: ViewItem[], incoming: ViewItem[]): ViewItem[] {
  const map = new Map(current.map(item => [item.itemId, item]));
  for (const item of incoming) {
    if ((map.get(item.itemId)?.contentVersion ?? -1) <= item.contentVersion) map.set(item.itemId, item);
  }
  return [...map.values()].sort((a, b) => a.orderKey - b.orderKey);
}

type AcceptedListener = (threadId: string, preview: string, time?: number) => void;
const acceptedListeners = new Set<AcceptedListener>();
export function onThreadAccepted(listener: AcceptedListener) {
  acceptedListeners.add(listener);
  return () => { acceptedListeners.delete(listener); };
}

const WINDOW_LIMIT = 300;
class ThreadStore {
  state: ThreadState = { items: [], loading: true, hasMore: false, fetching: false };
  private listeners = new Set<() => void>();
  private source?: EventSource;
  private abort?: AbortController;
  private next?: string | null;
  private pending: ViewItem[] = [];
  private timer?: ReturnType<typeof setTimeout>;
  private stopTimer?: ReturnType<typeof setTimeout>;
  private epoch = 0;
  private cursor?: string;
  private readingHistory = false;
  private paging?: AbortController;
  // 翻页期间仍接收 SSE，合并时由 contentVersion 决定最终版本。
  private pageUpdates: ViewItem[] = [];
  get active() { return this.listeners.size > 0; }
  private disposed = false;
  get current() { return !this.disposed && stores.get(this.thread) === this; }
  dispose() { this.disposed = true; this.stop(); }
  readonly thread: string;
  constructor(thread: string) {
    this.thread = thread;
    if (typeof sessionStorage !== "undefined") {
      try {
        const previousKey = "session-chat.submission." + thread;
        let saved = sessionStorage.getItem(submissionKey(thread));
        // 旧键没有 owner，只有登录门禁确认是原账号且无附件时才迁入。
        if (!saved && owner && sessionStorage.getItem("session-chat.openui-user") === owner) {
          const legacy = sessionStorage.getItem(previousKey);
          if (legacy && !("attachmentIds" in JSON.parse(legacy))) {
            saved = legacy;
            sessionStorage.setItem(submissionKey(thread), legacy);
            sessionStorage.removeItem(previousKey);
          }
        }
        if (saved) {
          const submission = JSON.parse(saved) as Submission;
          if (typeof submission.requestId === "string" && typeof submission.text === "string")
            this.state.submission = { ...submission, phase: submission.phase === "sending" ? "uncertain" : submission.phase };
        }
      } catch { /* 本地暂存不可读时仍可通过服务端历史恢复，不把它当作执行事实。 */ }
    }
  }
  snapshot = () => this.state;
  private publish(patch: Partial<ThreadState>) {
    if (this.disposed) return;
    const previous = this.state.submission;
    if (patch.status && this.state.status && patch.status.revision < this.state.status.revision)
      patch = { ...patch, status: this.state.status };
    this.state = { ...this.state, ...patch };
    const submission = this.state.submission;
    if (submission) {
      // 框架使用 requestId 作为持久 commandId；刷新中断回执时，也能从服务端事实找回接收结果。
      const command = this.state.status?.commands?.find(command => command.commandId === (submission.commandId ?? submission.requestId));
      if (command && ["queued", "running", "finishing"].includes(command.status)) {
        if (!["completed", "rejected"].includes(submission.phase)) {
          this.state = { ...this.state, submission: { ...submission, commandId: command.commandId,
            turnId: command.turnId, phase: "accepted", error: undefined } };
        }
      } else if (command) {
        const confirmed = this.state.items.some(entry => entry.item.kind === "message" && entry.item.role === "user"
          && entry.item.turnId === command.turnId);
        const failed = ["failed", "rejected", "cancelled", "interrupted"].includes(command.status);
        this.state = { ...this.state, submission: confirmed && !failed ? undefined : { ...submission,
          commandId: command.commandId, turnId: command.turnId,
          phase: failed ? "rejected" : "completed", error: failed ? (command.reason ?? "本次处理未完成，请调整消息或重新选择技能后发送") : undefined } };
      }
      // HTTP 回执与断线恢复可能先后确认同一轮。只在首次获得 turnId 时更新目录。
      if (previous?.requestId === submission.requestId && !previous.turnId && stores.get(this.thread) === this
          && (submission.turnId || (command?.turnId && command.status !== "rejected"))) {
        // 表单只取动作摘要，避免把提交值或整段长消息带到侧栏。
        const title = (localSubmissionReceipt(submission.text, submission.uiSubmission)?.action ?? submission.text).trim();
        const preview = title.length > 24 ? title.slice(0, 24).replace(/[\uD800-\uDBFF]$/, "") + "…" : title;
        acceptedListeners.forEach(listener => listener(this.thread, preview, submission.lastMessageTime ?? command?.acceptedAt));
      }
    }
    if (typeof sessionStorage !== "undefined") {
      try {
        const key = submissionKey(this.thread);
        if (this.state.submission) sessionStorage.setItem(key, JSON.stringify(this.state.submission));
        else sessionStorage.removeItem(key);
        if (previous !== this.state.submission) window.dispatchEvent(new Event("chat-submission"));
      } catch { /* 存储配额不足不影响当前页面的提交锁与消息回显。 */ }
    }
    this.listeners.forEach(listener => listener());
  }

  /** 同步取得提交锁，拦截同一帧内的连按；锁直到任务终态，而非 HTTP 回执。 */
  setRewriting = (rewriting: boolean) => this.publish({ rewriting });
  beginSubmission(text: string, selectedSkill?: Submission["selectedSkill"], uiSubmission?: SubmissionSpec, attachments?: readonly string[], workReference?: string): Submission | undefined {
    if (!this.current || submissionBlocked(this.state)) return;
    this.readingHistory = false;
    this.cancelPage();
    const submission: Submission = { requestId: crypto.randomUUID(), text, selectedSkill, uiSubmission, workReference, attachmentIds: attachments?.length ? [...attachments] : undefined, ...currentUiDeclaration(), phase: "sending" };
    this.publish({ submission, fetching: false, historyError: undefined });
    if (this.state.hasNewer) void this.reload();
    return submission;
  }
  retrySubmission(): Submission | undefined {
    const submission = this.state.submission;
    if (!this.current || !submission || submission.phase !== "uncertain") return;
    const retry: Submission = { ...submission, phase: "sending", error: undefined };
    this.publish({ submission: retry }); return retry;
  }
  accepted(requestId: string, commandId: string, turnId: string, lastMessageTime?: number) {
    if (!this.current || this.state.submission?.requestId !== requestId || this.state.submission.phase !== "sending") return;
    this.publish({ submission: { ...this.state.submission, commandId, turnId, lastMessageTime, phase: "accepted" } });
  }
  outcome(requestId: string): "accepted" | "rejected" | "uncertain" | "blocked" {
    if (!this.current) return "blocked";
    const state = this.state.submission;
    if (!state) return "accepted";
    if (state.requestId !== requestId) return "blocked";
    return state.phase === "rejected" || state.phase === "uncertain" ? state.phase : "accepted";
  }
  uncertain(requestId: string, error: string) {
    if (!this.current || this.state.submission?.requestId !== requestId || this.state.submission.phase !== "sending") return;
    this.publish({ submission: { ...this.state.submission, phase: "uncertain", error } });
  }
  rejected(requestId: string, error: string) {
    if (!this.current || this.state.submission?.requestId !== requestId || this.state.submission.phase !== "sending") return;
    this.publish({ submission: { ...this.state.submission, phase: "rejected", error } });
  }
  subscribe = (listener: () => void) => {
    clearTimeout(this.stopTimer); this.listeners.add(listener);
    if (!this.abort) void this.start();
    return () => {
      this.listeners.delete(listener);
      if (!this.listeners.size) this.stopTimer = setTimeout(() => this.stop(), 100);
    };
  };
  private stop() {
    this.cancelPage();
    this.epoch++; this.abort?.abort(); this.abort = undefined; this.source?.close(); this.source = undefined;
    clearTimeout(this.timer); this.timer = undefined; this.pending = [];
  }
  private cancelPage() {
    this.paging?.abort(); this.paging = undefined;
    this.pageUpdates = [];
  }
  setReadingHistory = (reading: boolean) => { this.readingHistory = reading; };
  private flush = () => {
    clearTimeout(this.timer); this.timer = undefined;
    if (!this.pending.length) return;
    const pending = this.pending; this.pending = [];
    if (this.paging) this.pageUpdates = mergeItems(this.pageUpdates, pending).slice(-WINDOW_LIMIT);
    const { items: current, hasMore, hasNewer } = this.state;
    // 只更新连续窗口中的条目。回看时不能将远端最新一条直接拼到旧页末尾。
    const first = current[0]?.orderKey, last = current[current.length - 1]?.orderKey;
    const items = mergeItems(current, pending.filter(item =>
      (!hasMore || first == null || item.orderKey >= first) && (!hasNewer || last == null || item.orderKey <= last)));
    if (items.length <= WINDOW_LIMIT) return this.publish({ items });
    if (this.readingHistory) this.publish({ items: items.slice(0, WINDOW_LIMIT), hasNewer: true });
    else {
      this.next = null;
      this.publish({ items: items.slice(-WINDOW_LIMIT), hasMore: true });
    }
  };
  private async start() {
    const epoch = ++this.epoch;
    const abort = new AbortController(); this.abort = abort;
    this.publish({ loading: true, error: undefined, fetching: false, historyError: undefined });
    try {
      const response = await fetch(`/api/v2/threads/${encodeURIComponent(this.thread)}/view`, { signal: abort.signal, credentials: "include" });
      if (!response.ok) throw new Error("暂时无法读取会话，请重新加载");
      const data = await response.json() as Response;
      if (epoch !== this.epoch) return;
      this.readingHistory = false;
      this.next = data.page.nextCursor; this.cursor = data.page.eventCursor;
      this.publish({ items: data.page.items, status: data.status, loading: false, hasMore: data.page.hasMore, hasNewer: false });
      if (data.unregistered) return;
      const source = new EventSource(`/api/v2/threads/${encodeURIComponent(this.thread)}/events?after=${encodeURIComponent(this.cursor)}`);
      this.source = source;
      source.addEventListener("item", event => {
        if (epoch !== this.epoch) return;
        const value = JSON.parse((event as MessageEvent).data) as { cursor: string; item: ViewItem };
        this.cursor = value.cursor;
        this.pending.push(value.item);
        if (!this.timer) this.timer = setTimeout(this.flush, document.hidden ? 500 : 50);
      });
      source.addEventListener("status", event => {
        if (epoch !== this.epoch) return;
        this.flush();
        const status = JSON.parse((event as MessageEvent).data) as ProjectionStatus;
        this.publish({ status, error: undefined });
      });
      source.addEventListener("thread-title", event => {
        if (epoch !== this.epoch) return;
        const update = JSON.parse((event as MessageEvent).data) as ThreadTitleUpdate;
        if (update.id === this.thread) publishThreadTitle(update);
      });
      source.addEventListener("reset-required", () => { if (epoch === this.epoch) void this.reload(); });
      source.onerror = () => {
        if (epoch === this.epoch) this.publish({ error: "连接暂时中断，正在按水位续接…" });
      };
      source.onopen = () => { if (epoch === this.epoch) this.publish({ error: undefined, reconnect: (this.state.reconnect ?? 0) + 1 }); };
    } catch (error) {
      if (epoch === this.epoch && !abort.signal.aborted)
        this.publish({ loading: false, error: error instanceof Error ? error.message : "读取失败" });
    }
  }
  reload = async () => { this.stop(); await this.start(); };
  /** 审批后的状态核对只归并最新项，不清空旧页和用户正在阅读的滚动位置。 */
  refresh = async () => {
    const epoch = this.epoch;
    try {
      const response = await fetch(`/api/v2/threads/${encodeURIComponent(this.thread)}/view`, { signal: this.abort?.signal, credentials: "include" });
      if (!response.ok) throw new Error("当前状态暂不可读，请稍后重新查询");
      const data = await response.json() as Response;
      if (epoch !== this.epoch) return;
      if (this.active && !this.source && !data.unregistered) return this.reload();
      this.pending.push(...data.page.items); this.flush(); this.publish({ status: data.status, error: undefined });
    } catch (error) {
      if (epoch === this.epoch && !this.abort?.signal.aborted)
        this.publish({ error: error instanceof Error ? error.message : "查询失败" });
    }
  };
  loadMore = async (direction: "older" | "newer" = "older", beforeMerge?: () => void) => {
    const newer = direction === "newer";
    const { items: current, fetching, loading, hasMore, hasNewer } = this.state;
    if (loading || fetching || !current.length || !(newer ? hasNewer : hasMore)) return;
    const query = newer ? "afterOrder=" + current[current.length - 1].orderKey
      : this.next ? "before=" + encodeURIComponent(this.next) : "beforeOrder=" + current[0].orderKey;
    this.readingHistory = true;
    const request = new AbortController();
    this.paging = request;
    this.publish({ fetching: true, historyError: undefined });
    try {
      const url = `/api/v2/threads/${encodeURIComponent(this.thread)}/view?`;
      let response = await fetch(url + query, { signal: request.signal, credentials: "include" });
      // 历史快照过期时按当前位置重新读取，避免将阅读者送回尾部。
      if (response.status === 410 && query.startsWith("before="))
        response = await fetch(url + "beforeOrder=" + current[0].orderKey, { signal: request.signal, credentials: "include" });
      if (!response.ok) throw new Error("历史加载失败");
      const data = await response.json() as Response;
      if (request.signal.aborted) return;
      let items = mergeItems(this.state.items, data.page.items);
      const last = items[items.length - 1].orderKey;
      const newerArrived = newer && this.pageUpdates.some(update => update.orderKey > last);
      items = mergeItems(items, this.pageUpdates.filter(update =>
        update.orderKey >= items[0].orderKey && update.orderKey <= last));
      const trimmed = items.length > WINDOW_LIMIT;
      beforeMerge?.();
      if (newer) {
        if (trimmed) this.next = null;
        this.publish({ items: items.slice(-WINDOW_LIMIT), hasMore: this.state.hasMore || trimmed,
          hasNewer: data.page.hasMore || newerArrived });
      } else {
        this.next = data.page.nextCursor;
        this.publish({ items: items.slice(0, WINDOW_LIMIT), hasMore: data.page.hasMore,
          hasNewer: this.state.hasNewer || trimmed });
      }
    } catch {
      if (!request.signal.aborted) this.publish({ historyError: direction });
    } finally {
      if (this.paging === request) {
        this.paging = undefined; this.pageUpdates = []; this.publish({ fetching: false });
      }
    }
  };
}

const stores = new Map<string, ThreadStore>();
let owner = "";
export function setThreadOwner(user?: number) {
  const next = String(user ?? "");
  if (owner && owner !== next) clearThreadStores();
  owner = next;
}
function submissionKey(thread: string) { return "session-chat.submission." + owner + "." + thread; }
export function pendingThreads(): string[] {
  const ids = new Set<string>();
  const prefix = submissionKey("");
  try {
    for (const key of Object.keys(sessionStorage)) {
      if (!key.startsWith(prefix)) continue;
      const saved = JSON.parse(sessionStorage.getItem(key) ?? "null") as Submission | null;
      if (saved && ["uncertain", "sending"].includes(saved.phase)) ids.add(key.slice(prefix.length));
    }
  } catch { /* 可从内存返回 */ }
  for (const [id, store] of stores) {
    if (["sending", "uncertain"].includes(store.state.submission?.phase ?? "")) ids.add(id);
    else ids.delete(id);
  }
  return [...ids];
}
export function clearThreadStores() {
  stores.forEach(store => store.dispose()); stores.clear();
  try { if (owner || sessionStorage.getItem("session-chat.openui-user")) sessionStorage.removeItem("session-chat.active-thread"); } catch { /* 仅本页 */ }
  owner = "";
  try { for (const key of Object.keys(sessionStorage)) if (key.startsWith("session-chat.submission.")) sessionStorage.removeItem(key); } catch { /* Optional storage. */ }
}
export function getThreadStore(thread: string) {
  let store = stores.get(thread);
  if (!store) { store = new ThreadStore(thread); stores.set(thread, store); }
  stores.delete(thread); stores.set(thread, store);
  for (const [key, cached] of stores) {
    if (stores.size <= 4) break;
    if (key !== thread && !cached.active) { cached.dispose(); stores.delete(key); }
  }
  return store;
}
export function useThreadView(thread: string) {
  const store = getThreadStore(thread);
  const state = useSyncExternalStore(store.subscribe, store.snapshot);
  const items = useMemo(() => displayItems(state), [state.items, state.submission]);
  return { ...state, items, submissionBlocked: submissionBlocked(state),
    reload: store.reload, refresh: store.refresh, loadMore: store.loadMore, setReadingHistory: store.setReadingHistory };
}
