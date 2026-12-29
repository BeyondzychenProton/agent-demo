import { artifactRows, useArtifacts } from "@/readmodel/chatFiles";
import { UserMessageActions } from "./chat/UserMessageActions";
import { UiCapabilitiesContext } from "./openui/capabilities";
import { clearResultReads } from "./openui/resultReads";
import { clearArtifactReads } from "./htmlui/artifactReads";
import { originalDisplay, renderEligible, type AnswerDisplay } from "./openui/answerDisplay";
import { createContext, useContext, lazy, Suspense, memo, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useVirtualizer } from "@tanstack/react-virtual";
import { CopilotChatAssistantMessage } from "@copilotkit/react-core/v2";
import { AnswerActionsProvider, AssistantAnswer } from "@/components/chat/AnswerActions";
import { SoftMessageBubble } from "@/components/chat/SoftMessageBubble";
import { transcriptRows, type TranscriptRow } from "@/components/chat/groupTranscriptRows";
import { messageChrome } from "@/components/chat/messageChrome";
import { omitWaitingStatus, visibleUserText } from "@/components/chat/waitingStatus";
import { PendingReply, ProcessGroup } from "@/components/chat/ProcessGroup";
import { isNearBottom, stickScrollToBottom } from "@/components/chat/scrollFollow";
import { ToolCardView } from "@/components/ToolCardView";
import { useThreadView, type ViewItem } from "@/readmodel/threadStore";
import { isCompletedAnswer } from "@/types/chat";
import { SubmissionReceipt } from "./chat/SubmissionReceipt";
import { validSubmissionReceipt } from "./openui/submissionReceipt";
const OpenUIReply = lazy(() => import("@/components/openui/OpenUIReply").then(module => ({ default: module.OpenUIReply })));

const ProcessDisclosures = createContext(new Map<string, { turnOpen: boolean; groupOpen: boolean }>());

/** 两个展示面消费同一个状态仓库；只挂载视口附近的动态高度消息行。 */
export function WindowedTranscript({ pcFiles = false, threadId, diagnostic = false, emptyState }: {
  pcFiles?: boolean; threadId: string; diagnostic?: boolean; emptyState?: ReactNode;
}) {
  const view = useThreadView(threadId);
  useEffect(() => () => { clearResultReads(threadId); clearArtifactReads(threadId); }, [threadId]);
  const showWelcome = emptyState && !view.items.length && !view.error && !view.submission && !view.loading;
  const scroll = useRef<HTMLDivElement>(null);
  const following = useRef(true);
  const lastScrollTop = useRef(0);
  const anchor = useRef<{ id: string; offset: number } | null>(null);
  const rows = useMemo(
    () => transcriptRows(view.items, view.status, !view.loading && !view.error),
    [view.items, view.status, view.loading, view.error],
  );
  const downloads = useContext(UiCapabilitiesContext).files?.downloadEnabled === true && pcFiles;
  const artifacts = useArtifacts(threadId, downloads,
    [view.reconnect, view.status?.activeRun, view.status?.busy, view.submission?.phase,
      view.status?.commands?.map(c => c.commandId + c.status).join(",")].join("|"));
  const links = useMemo(() => artifactRows(rows, artifacts.files), [rows, artifacts.files]);
  const virtual = useVirtualizer({
    count: rows.length, getScrollElement: () => scroll.current, estimateSize: () => 140,
    overscan: 4, getItemKey: index => rowKey(rows[index]!),
    // 前插和回收会同时改变多行尺寸，将测量移出 ResizeObserver 的同步布局循环。
    useAnimationFrameWithResizeObserver: true,
  });
  // 跟随末尾时由下方逻辑统一定位。虚拟列表对上方行高的补偿会产生一次反向滚动，
  // 不应把它误判成用户主动上翻。阅读历史时仍保留默认的锚点补偿。
  virtual.shouldAdjustScrollPositionOnItemSizeChange = following.current ? () => false : undefined;
  const totalHeight = virtual.getTotalSize();
  const disclosures = useRef(new Map<string, { turnOpen: boolean; groupOpen: boolean }>());
  const visibleMessages = virtual.getVirtualItems().flatMap(row => {
    const value = rows[row.index];
    return value?.kind === "item" && isCompletedAnswer(value.entry.item) ? [value.entry.item.messageId] : [];
  });
  const tail = view.items.length ? view.items[view.items.length - 1] : undefined;
  const tailVersion = tail?.contentVersion ?? 0;
  useEffect(() => {
    if (view.submission) {
      // 用户主动发送消息时回到尾部；读取旧历史时的新助手消息仍保持原来的不打断策略。
      following.current = true; anchor.current = null;
    }
  }, [view.submission?.requestId]);
  useLayoutEffect(() => {
    following.current = true; anchor.current = null; lastScrollTop.current = 0;
  }, [threadId]);
  const load = useCallback((direction: "older" | "newer") => {
    void view.loadMore(direction, () => {
      // 请求在途期间用户仍可继续滑动。插入前才采样当前可见行，不能恢复到发请求时的位置。
      const top = scroll.current?.scrollTop ?? 0;
      const first = virtual.getVirtualItems().find(item => item.end > top);
      if (first) anchor.current = { id: String(first.key), offset: top - first.start };
      following.current = false;
    });
  }, [virtual, view.loadMore]);
  useLayoutEffect(() => {
    const saved = anchor.current;
    if (saved && !view.fetching) {
      const index = rows.findIndex(row => rowKey(row) === saved.id);
      anchor.current = null;
      if (index >= 0 && scroll.current) {
        const offset = virtual.getOffsetForIndex(index, "start")?.[0] ?? 0;
        scroll.current.scrollTop = offset + saved.offset;
        lastScrollTop.current = scroll.current.scrollTop;
      }
    } else if (following.current) {
      // Stick to the live scrollHeight after layout. Using virtual totalSize alone lags
      // mid-stream growth and onScroll then clears following when we land short of the bottom.
      const frame = requestAnimationFrame(() => {
        requestAnimationFrame(() => {
          const element = scroll.current;
          if (!element || !following.current) return;
          stickScrollToBottom(element);
          lastScrollTop.current = element.scrollTop;
        });
      });
      return () => cancelAnimationFrame(frame);
    }
  }, [rows, view.fetching, virtual, totalHeight, tailVersion]);
  return <ProcessDisclosures.Provider value={disclosures.current}><AnswerActionsProvider threadId={threadId} messageIds={visibleMessages}><div className="flex h-full min-h-0 flex-col gap-1">
    {!showWelcome && (view.hasMore || view.hasNewer) && <div className="flex flex-wrap items-center gap-2 px-1 text-[11px] text-muted-foreground">
      {view.hasMore && <button onClick={() => load("older")} disabled={view.fetching} className="underline underline-offset-2">{view.historyError === "older" ? "重试加载更早消息" : "加载更早"}</button>}
      {view.hasNewer && <button onClick={() => load("newer")} disabled={view.fetching} className="underline underline-offset-2">{view.historyError === "newer" ? "重试加载较新消息" : "加载较新消息"}</button>}
      {view.fetching && <span>加载中…</span>}
    </div>}
    {diagnostic && <p className="break-all font-mono text-[10px] text-muted-foreground">
      执行水位 {view.status?.execSeq ?? 0} / 输入水位 {view.status?.inboxSeq ?? 0} / 展示版本 {view.status?.revision ?? 0}
    </p>}
    {artifacts.error && <p role="status" className="text-xs text-muted-foreground">{artifacts.error}
      <button type="button" className="ml-2 underline" onClick={artifacts.retry}>刷新文件列表</button></p>}
    {view.loading && <p role="status" className="px-1 text-sm text-muted-foreground">正在加载会话…</p>}
    {view.error && <p role="status" className="px-1 text-xs text-amber-700">{view.error} <button onClick={() => void view.reload()} className="underline">重新加载</button></p>}
    <div ref={scroll} style={{ overflowAnchor: "none" }} className="chat-message-scroll min-h-0 flex-1 overflow-auto" onWheel={event => {
      anchor.current = null;
      // 用户向上阅读时立即取消等待中的自动滚动，避免下一帧把视口拉回底部。
      if (event.deltaY < 0) {
        following.current = false;
        view.setReadingHistory(true);
        if (event.currentTarget.scrollTop <= 0 && !view.historyError) load("older");
      }
    }} onTouchStart={() => {
      anchor.current = null;
    }} onScroll={() => {
      const element = scroll.current;
      if (!element) return;
      // 虚拟行重新测量、思考分片追加都可能突然增高内容。仅向上移动才视为离开底部。
      const delta = element.scrollTop - lastScrollTop.current;
      const atBottom = isNearBottom(element.scrollTop, element.scrollHeight, element.clientHeight);
      if (atBottom && !view.hasNewer) following.current = true;
      else if (delta < 0 || view.hasNewer) following.current = false;
      lastScrollTop.current = element.scrollTop;
      view.setReadingHistory(!following.current);
      if (!view.fetching && !view.historyError && !following.current) {
        if (delta < 0 && element.scrollTop <= 120 && view.hasMore) load("older");
        if (delta > 0 && atBottom && view.hasNewer) load("newer");
      }
    }} aria-label={diagnostic ? "服务端历史视图" : "会话消息"}>
      {showWelcome ? emptyState : (!emptyState && !view.loading && !view.items.length && (
        <p className="px-1 py-8 text-center text-sm text-muted-foreground">发送一条消息，开始会话。</p>
      ))}
      <div className="chat-message-column" style={{ height: virtual.getTotalSize(), position: "relative" }}>
        {virtual.getVirtualItems().map(row => <div key={row.key} data-index={row.index} ref={virtual.measureElement}
          style={{ position: "absolute", top: 0, left: 0, width: "100%", transform: `translateY(${row.start}px)` }}>
          <div className="pb-5">
            <TranscriptRowView row={rows[row.index]!} threadId={threadId} onChanged={view.refresh} />
            {links.get(row.index)?.map(file => {
              const expires = Date.parse(file.expires_at);
              const expired = !(expires > Date.now());
              return <button key={file.file_id} type="button" disabled={expired}
                className="my-2 flex w-full min-w-0 flex-wrap items-center gap-2 rounded-xl border border-border bg-card px-3 py-2 text-left text-sm hover:bg-accent disabled:opacity-60"
                onClick={() => void artifacts.download(file)}>
                <strong className="min-w-0 flex-1 truncate" title={file.name}>{file.name}</strong>
                <span className="text-xs text-muted-foreground">{Math.ceil(file.size / 1024)} KiB · {expired ? "已过期" : new Date(expires).toLocaleDateString() + " 到期"}</span>
                {!expired && <span>下载</span>}
              </button>;
            })}
          </div>
        </div>)}
      </div>
    </div>
  </div></AnswerActionsProvider></ProcessDisclosures.Provider>;
}

function rowKey(row: TranscriptRow): string {
  return row.kind === "item" ? row.entry.itemId : row.key;
}

const TranscriptRowView = memo(function TranscriptRowView({
  row, threadId, onChanged,
}: {
  row: TranscriptRow; threadId: string; onChanged: () => Promise<void>;
}) {
  const disclosures = useContext(ProcessDisclosures);
  if (row.kind === "pending") {
    return <PendingReply title={row.title} acceptedAt={row.acceptedAt} />;
  }
  if (row.kind === "item") {
    return <TranscriptItem entry={row.entry} threadId={threadId} onChanged={onChanged} />;
  }
  return (
    <ProcessGroup
      saved={disclosures.get(row.key)}
      onDisclosure={state => disclosures.set(row.key, state)}
      title={row.title}
      hasReasoning={row.members.some(({ item }) => item.kind === "message" && item.role === "reasoning")}
      closed={row.closed}
      activity={row.activity}
      durationMs={row.durationMs}
      failed={row.failed}
      stopped={row.stopped}
    >
      {row.members.map((entry) => (
        <TranscriptItem key={entry.itemId} entry={entry} threadId={threadId} onChanged={onChanged} inProcess />
      ))}
    </ProcessGroup>
  );
});

export const TranscriptItem = memo(function TranscriptItem({ entry, threadId, onChanged, inProcess = false }: {
  entry: ViewItem; threadId: string; onChanged: () => Promise<void>; inProcess?: boolean;
}) {
  const caps = useContext(UiCapabilitiesContext);
  const item = entry.item;
  // 普通文本及巨大正文预览无需进入 Markdown 解析/代码高亮链，减少滚动时新行的挂载成本。
  const plain = item.kind === "message" && (item.role === "user" || !!entry.details.text || !/[`*_~#<>\[\]$|]/.test(item.text));
  if (item.kind !== "message") {
    return <div className="max-w-[92%]">
      <ToolCardView card={item} threadId={threadId} onChanged={() => void onChanged()} />
      {Object.entries(entry.details).map(([field, detail]) =>
        <ContentDetail key={`${entry.contentVersion}-${field}`} threadId={threadId} entry={entry} field={field} bytes={detail.bytes} />)}
    </div>;
  }
  if (inProcess && item.role === "reasoning") {
    // 思考过程独立于回答，按纯文本展示，不执行其中的 Markdown 图片或交互组件。
    return <div data-variant="think" className="my-1 border-l-2 border-border pl-3 text-[13px] leading-6 text-muted-foreground">
      <p className="whitespace-pre-wrap break-words">{item.text}</p>
      {entry.details.text && <ContentDetail key={entry.contentVersion} threadId={threadId} entry={entry}
        field="text" bytes={entry.details.text.bytes} />}
    </div>;
  }
  if (item.role === "assistant") {
    const body = (display: AnswerDisplay) => {
      const text = omitWaitingStatus(display.text);
      if (!text.trim()) return null;
      const shown: AnswerDisplay = { ...display, text };
      return <SoftMessageBubble role="assistant" eyebrow="" showCaret={!!item.partial}>
        {!inProcess && shown.source === "original" && shown.completeness === "preview" && shown.phase === "completed" && isCompletedAnswer(item)
          ? <FullAnswer key={`${entry.itemId}:${entry.contentVersion}:${shown.versionKey}`} entry={entry} threadId={threadId} preview={text} />
          : shown.completeness === "preview" || (!text.includes("::html-artifact{") && !/[`*_~#<>\[\]$|]/.test(text)) ? <p className="whitespace-pre-wrap break-words">{text}</p>
          : text.includes("::html-artifact{") || caps.renderEnabled && renderEligible(entry, shown, inProcess) && /(?:`{3,}|~{3,})openui-lang\b/.test(text) ? <Suspense fallback={<p>正在加载交互界面…</p>}><OpenUIReply key={shown.versionKey} text={text} entry={entry} threadId={threadId} original={shown.source === "original"} display={shown} inProcess={inProcess} /></Suspense>
          : !caps.renderEnabled && /(?:`{3,}|~{3,})openui-lang\b/.test(text) ? <ReadableUiText text={text} />
          : <CopilotChatAssistantMessage.MarkdownRenderer content={text} mode={item.partial ? "streaming" : "static"} isAnimating={!!item.partial} className="break-words text-foreground" />}
      </SoftMessageBubble>;
    };
    return <>
      {inProcess ? body(originalDisplay(entry)) : <AssistantAnswer entry={entry}>{body}</AssistantAnswer>}
      {inProcess && item.completion === "incomplete" && <p className="chat-action-notice">本次输出未完成。</p>}
      {Object.entries(entry.details).map(([field, detail]) => <ContentDetail key={`${entry.contentVersion}-${field}`} threadId={threadId} entry={entry} field={field} bytes={detail.bytes} />)}
    </>;
  }
  const chrome = messageChrome({ role: item.role, partial: item.partial, localPhase: entry.localPhase });
  // 仅旧版无回执的表单沿用正文提取。回执损坏时保留手工输入的完整内容。
  const text = item.role === "user" && item.uiSubmission == null ? visibleUserText(item.text) : item.text;
  return (
    <div>
      <div className={item.role === "user" ? "chat-user-message flex flex-col items-end" : undefined}>
        <SoftMessageBubble
          role={item.role}
          eyebrow={chrome.eyebrow}
          showCaret={chrome.showCaret}
          text={item.role === "reasoning" ? item.text : undefined}
        >
          {item.role === "user" && validSubmissionReceipt(item.uiSubmission)
            ? <SubmissionReceipt receipt={item.uiSubmission} />
            : plain ? <p className="whitespace-pre-wrap break-words">{text}</p>
            : <CopilotChatAssistantMessage.MarkdownRenderer content={text} mode={item.partial ? "streaming" : "static"} isAnimating={!!item.partial} className="break-words text-foreground" />}
        </SoftMessageBubble>
        {item.role === "user" && <UserMessageActions entry={entry} threadId={threadId} />}
      </div>
      {Object.entries(entry.details).map(([field, detail]) =>
        <ContentDetail key={`${entry.contentVersion}-${field}`} threadId={threadId} entry={entry} field={field} bytes={detail.bytes} />)}
    </div>
  );
});

/** 用户显式读取完整正文后才进入富展示；预览与部分分页永不执行。 */
function FullAnswer({ entry, threadId, preview }: { entry: ViewItem; threadId: string; preview: string }) {
  const [load, setLoad] = useState(false), [text, setText] = useState<string>(), [error, setError] = useState("");
  const bytes = entry.details.text?.bytes ?? 0;
  // 富展示解析有独立内存预算；更大正文继续使用原分页文字阅读。
  const withinBudget = bytes > 0 && bytes <= 262144;
  useEffect(() => {
    if (!load || !withinBudget) return;
    const abort = new AbortController();
    setError(""); setText(undefined);
    void (async () => {
      let cursor = "0", combined = "";
      const seen = new Set<string>();
      while (!abort.signal.aborted) {
        if (seen.has(cursor)) throw new Error("完整正文读取未完成，请重试");
        seen.add(cursor);
        const response = await fetch(`/api/v2/threads/${encodeURIComponent(threadId)}/items/${encodeURIComponent(entry.itemId)}/content?version=${entry.contentVersion}&field=text&cursor=${encodeURIComponent(cursor)}`, { signal: abort.signal, credentials: "include", cache: "no-store" });
        if (!response.ok) throw new Error("该内容版本暂不可读，请刷新消息");
        const value = await response.json() as { blocks: unknown[]; nextCursor: string | null };
        if (!Array.isArray(value.blocks) || !value.blocks.every(block => typeof block === "string") || !(value.nextCursor === null || typeof value.nextCursor === "string")) throw new Error("完整正文读取未完成，请重试");
        combined += value.blocks.join("");
        if (new TextEncoder().encode(combined).length > 262144) throw new Error("正文超出完整交互展示预算，请按页阅读");
        if (value.nextCursor === null) { if (!abort.signal.aborted) setText(combined); return; }
        cursor = value.nextCursor;
      }
    })().catch(caught => { if (!abort.signal.aborted) { setError(caught.message); setLoad(false); } });
    return () => abort.abort();
  }, [load, withinBudget, entry.itemId, entry.contentVersion, threadId]);
  if (text !== undefined) {
    const { text: omitted, ...details } = entry.details;
    const full = { ...entry, details, item: { ...entry.item, text } } as ViewItem;
    return <div className="mt-3"><Suspense fallback={<p>正在加载完整回答…</p>}><OpenUIReply text={text} entry={full} threadId={threadId} original display={{ ...originalDisplay(full), completeness: "full" }} /></Suspense></div>;
  }
  return <>
    <p className="whitespace-pre-wrap break-words">{preview}</p>
    {withinBudget
      ? <div className="mt-2 text-xs"><button className="underline" disabled={load} onClick={() => setLoad(true)}>{load ? "正在加载完整回答…" : "加载完整回答及可视化"}</button>{error && <p role="status">{error}</p>}</div>
      : <p className="text-xs text-muted-foreground">正文较大，请在下方按页阅读；完整交互展示上限256 KiB。</p>}
  </>;
}

/** 巨大内容一次只保留一页；展开前不下载，不把全文隐藏在折叠 DOM 中。 */
function ContentDetail({ threadId, entry, field, bytes }: { threadId: string; entry: ViewItem; field: string; bytes: number }) {
  const [open, setOpen] = useState(false);
  const [cursor, setCursor] = useState(0);
  const [history, setHistory] = useState<number[]>([]);
  const [data, setData] = useState<{ blocks: string[]; nextCursor: string | null }>();
  const [error, setError] = useState<string>();
  useEffect(() => {
    if (!open) return;
    const abort = new AbortController(); setData(undefined); setError(undefined);
    void fetch(`/api/v2/threads/${encodeURIComponent(threadId)}/items/${encodeURIComponent(entry.itemId)}/content?version=${entry.contentVersion}&field=${encodeURIComponent(field)}&cursor=${cursor}`, { signal: abort.signal, credentials: "include" })
      .then(async response => { if (!response.ok) throw new Error("该内容版本暂不可读，请刷新消息"); return response.json(); })
      .then(value => { if (!abort.signal.aborted) setData(value); })
      .catch(caught => { if (!abort.signal.aborted) setError(String(caught.message)); });
    return () => abort.abort();
  }, [open, cursor, entry.contentVersion, entry.itemId, field, threadId]);
  const names: Record<string, string> = { text: "正文", arguments: "参数", result: "结果", error: "错误详情", progress: "进度详情", hitl: "审批参数" };
  return <div className="mt-2 border-t border-border pt-2 text-xs">
    <button className="underline" onClick={() => setOpen(value => !value)}>{open ? "收起" : "展开"}{names[field] ?? field} · {Math.ceil(bytes / 1024)} KiB</button>
    {open && <>
      <p className="my-1 text-muted-foreground">大内容以纯文本分块显示，保留完整内容，可逐页查看。</p>
      {error ? <p>{error}</p> : !data ? <p>加载中…</p> : <>
        <pre className="max-h-80 overflow-auto whitespace-pre-wrap break-all rounded bg-background/70 p-2">{data.blocks.join("")}</pre>
        <div className="mt-1 flex gap-3">
          {!!history.length && <button className="underline" onClick={() => { setCursor(history[history.length - 1]); setHistory(value => value.slice(0, -1)); }}>上一页</button>}
          {data.nextCursor && <button className="underline" onClick={() => { setHistory(value => [...value, cursor]); setCursor(Number(data.nextCursor)); }}>下一页</button>}
        </div>
      </>}
    </>}
  </div>;
}

function ReadableUiText({ text }: { text: string }) {
  const [value, setValue] = useState("");
  useEffect(() => { let active = true; void import("./openui/markdown").then(m => { if (active) setValue(m.readableMarkdown(text)); }); return () => { active = false; }; }, [text]);
  return <p className="whitespace-pre-wrap break-words">{value || "正在整理文字展示…"}</p>;
}
