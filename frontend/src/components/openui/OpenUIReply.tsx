import { CardScope,CardFallback,useCardBlock } from "./CardBlock";
import { markNodes } from "./cardNodes";
import { UiCapabilitiesContext } from "./capabilities";
import "./runtime";
import { checkProgram } from "./policy";
import { htmlRenderEligible, renderEligible, resultEligible, type AnswerDisplay } from "./answerDisplay";
import { HtmlArtifact } from "../htmlui/HtmlArtifact";
import { remarkHtmlArtifacts } from "../htmlui/artifactDirective";
import { activeUiBlocks } from "./markdown";
import { Component, createContext, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import ReactMarkdown, { type Components } from "react-markdown";
import remarkGfm from "remark-gfm";
import { createStreamingParser, Renderer, type ActionEvent } from "@openuidev/react-lang";
import { library } from "./sharedLibrary";
import { OpenUiTheme, OpenUiUser, ScopeContext } from "./scope";
import { dispatchAction } from "./actions";
import { ThemeProvider } from "@openuidev/react-ui";
import { draftKey, readDraft, writeDraft } from "./drafts";
import { clearResultReads, resultGroupKey } from "./resultReads";
import { getThreadStore, submissionBlocked, useThreadView, type ViewItem } from "@/readmodel/threadStore";
import { submitMessage } from "@/readmodel/submitMessage";
import { isCompletedAnswer } from "@/types/chat";
import "./openui.css";
import "./official.css";
import "./form.css";
import type { SubmissionSpec } from "./submissionReceipt";

const uiTheme = {
  background: "var(--background)", foreground: "var(--card)", popoverBackground: "var(--popover)",
  textNeutralPrimary: "var(--foreground)", textNeutralSecondary: "var(--muted-foreground)",
  borderDefault: "var(--border)", borderInteractive: "var(--border)",
  interactiveAccentDefault: "var(--primary)", textAccentPrimary: "var(--primary-foreground)",
};
// ThemeProvider also carries these tokens into portalled select/date menus.
const lightUiTheme = { ...uiTheme,
  interactiveAccentDefault: "#416eb5", interactiveAccentHover: "#365f9f", interactiveAccentPressed: "#2e528d",
  interactiveAccentDisabled: "#e2e9f3", textAccentPrimary: "#fff", textNeutralTertiary: "#677487",
  highlightSubtle: "#fff", borderAccent: "#416eb5", borderInteractiveSelected: "#416eb5",
};
const darkUiTheme = { ...uiTheme,
  interactiveAccentDefault: "#88ace8", interactiveAccentHover: "#9abbed", interactiveAccentPressed: "#769bd9",
  interactiveAccentDisabled: "#33445e", textAccentPrimary: "#14243d", textNeutralTertiary: "#a5b0c1",
  highlightSubtle: "#272f3b", borderAccent: "#88ace8", borderInteractiveSelected: "#88ace8",
};

class UiBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  render() { return this.state.failed ? <CardFallback/> : this.props.children; }
}

function UiBlock({ source, blockId, entry, threadId, original, closed, display }: {
  source: string; blockId: number; entry: ViewItem; threadId: string; original: boolean; closed: boolean; display: AnswerDisplay;
}) {
  const caps = useContext(UiCapabilitiesContext);
  const userId = useContext(OpenUiUser), theme = useContext(OpenUiTheme), view = useThreadView(threadId);
  const key = draftKey(userId, threadId, entry.item.kind === "message" ? entry.item.messageId : entry.itemId, blockId);
  const saved = useMemo(() => original ? readDraft(key, source) : { source, state: {} }, [key, original]);
  const initialState = useRef(saved.state);
  const latestSource = useRef(source); latestSource.current = source;
  const [submitted, setSubmitted] = useState(!!saved.submitted);
  const [failure, setFailure] = useState("");
  const [actionError, setActionError] = useState("");
  const parser = useMemo(() => createStreamingParser(library.toJSONSchema()), []);
  const displayed = useRef("");
  const streaming = entry.item.kind === "message" && !!entry.item.partial;
  const frame = useMemo(() => {
    if (!checkProgram(source).ok) {
      if (!streaming) displayed.current = "";
      return { source: streaming ? displayed.current : "", error: !streaming };
    }
    try {
      const result = parser.set(source, !streaming);
      const errors = result.meta.errors.some(e => e.severity !== "warning");
      if (result.queryStatements.length || result.mutationStatements.length) return { source: "", error: true };
      const complete = !!(result.root || result.rootExpression) && !result.meta.incomplete && !errors;
      if (!streaming && (!complete || !closed || result.meta.unresolved.length)) { displayed.current = ""; return { source: "", error: true }; }
      if (complete) displayed.current = source;
      return { source: displayed.current, root: result.root, error: false };
    } catch { return { source: streaming ? displayed.current : "", error: !streaming }; }
  }, [parser, source, streaming, closed]);
  const queued=!!view.status?.inputQueue;
  const enabled=queued && original && closed && !!userId && caps.renderEnabled && caps.interactionEnabled
    && display.completeness==="full" && isCompletedAnswer(entry.item) && !streaming && !frame.error;
  const block=useCardBlock(threadId,entry.item.kind==="message"?entry.item.messageId:"",blockId,source,enabled);
  const initial=useMemo(()=>block.initial(),[block.key]);
  const response=useMemo(()=>{
    if (!enabled && (queued || streaming)) return frame.source;
    try {return markNodes(frame.source,!queued).marked;} catch {return queued?"":frame.source;}
  },[enabled,queued,streaming,frame.source]);
  const canSend = () => {
    if (queued) return false;
    const state = getThreadStore(threadId).state;
    const last = state.items.filter(row => row.item.kind === "message" && ["user", "assistant"].includes(row.item.role)).slice(-1)[0];
    return caps.renderEnabled && caps.interactionEnabled && !!userId && original && isCompletedAnswer(entry.item) && closed && !submitted
      && last?.itemId === entry.itemId && last.contentVersion === entry.contentVersion && !submissionBlocked(state);
  };
  const send = async (message: string, uiSubmission?: SubmissionSpec) => {
    if (!canSend()) throw new Error("表单已只读或当前会话正在处理，请先核对会话状态");
    const outcome = await submitMessage(threadId, message, { uiSubmission });
    if (outcome === "accepted") {
      const draft = readDraft(key, latestSource.current);
      writeDraft(key, { ...draft, source: latestSource.current, submitted: true }); setSubmitted(true);
    } else if (outcome === "uncertain") throw new Error("接收结果待确认，请使用输入框上方的“重试同一请求”核对，勿重复提交");
    else if (outcome === "rejected") throw new Error("提交未被接收，已保留填写内容，请调整后重试");
    else throw new Error("当前会话正在处理，请稍候");
  };
  const readOnly = queued ? !enabled : !canSend() || view.submissionBlocked;
  return <div className="meeting-openui chat-openui" aria-busy={streaming} data-openui-block={blockId}>
    {frame.error || failure ? <p role="alert">交互界面格式未完成或不受支持，请参考文字说明或让助手重新生成。</p>
      : <ScopeContext.Provider value={{ userId, entry, threadId, displayVersion: display.versionKey, readOnly, allowResults: !!userId && resultEligible(entry, display), send }}><CardScope.Provider value={queued?block:null}><UiBoundary>
        <ThemeProvider mode={theme} cssSelector=".chat-openui" lightTheme={lightUiTheme} darkTheme={darkUiTheme}><div className="openui-content" inert={streaming || undefined}><Renderer key={queued?"cards:"+block.key:"legacy"} response={response} library={library} isStreaming={streaming} initialState={queued?initial:initialState.current}
          onStateUpdate={state => { if (enabled) block.save(state); else if (original && canSend()) writeDraft(key, { source: latestSource.current, state, submitted }); }}
          onError={errors => { if (!streaming && errors.some(e => e.severity !== "warning")) setFailure("invalid"); }}
          onAction={(event: ActionEvent) => { if (enabled) { void block.dispatch(event).catch(()=>setActionError("请核对原卡或重新生成")); return; } if (!canSend()) return; void dispatchAction(event, { send, root: frame.root, openUrl: url => { window.open(url, "_blank", "noopener,noreferrer"); } }).catch(error => setActionError(error instanceof Error ? error.message : "操作未完成")); }}
          toolProvider={null} publishObservability={false} /></div></ThemeProvider>
      </UiBoundary></CardScope.Provider></ScopeContext.Provider>}
    {actionError && <p role="alert">{actionError}</p>}
    {streaming && <p role="status">正在生成交互界面…</p>}
  </div>;
}

interface MarkdownScope { text: string; entry: ViewItem; threadId: string; original: boolean; display: AnswerDisplay; inProcess?: boolean; blocks?: ReturnType<typeof activeUiBlocks> }
const MarkdownContext = createContext<MarkdownScope | null>(null);
// 稳定的组件类型让 Markdown 流式重算不会反复卸载运行时。
const Code: NonNullable<Components["code"]> = ({ className, children, node, ...props }) => {
  const scope = useContext(MarkdownContext)!;
  const caps = useContext(UiCapabilitiesContext);
  const previous = useRef("");
  const revision = useRef(0);
  const source = String(children).replace(/\n$/, "");
  if (!source.trimEnd().startsWith(previous.current.trimEnd())) revision.current++;
  previous.current = source;
  if (className !== "language-openui-lang" || !scope.blocks?.some(block => block.start === node?.position?.start.offset)) return <code className={className} {...props}>{children}</code>;
  if (!caps.renderEnabled || !renderEligible(scope.entry, scope.display, scope.inProcess)) return <span>交互或可视化内容仅在原会话中查看。</span>;
  const active = scope.blocks ?? [];
  if (active.length > 8 || active.reduce((n, b) => n + new TextEncoder().encode(b.source).length, 0) > 131072 || active.reduce((n, b) => n + checkProgram(b.source).components, 0) > 1000) return <p>界面内容超出展示预算，请参考文字说明。</p>;
  const start = node?.position?.start.offset ?? 0, end = node?.position?.end.offset ?? scope.text.length;
  const lines = scope.text.slice(start, end).trimEnd().split("\n");
  const opening = /^\s*(`{3,}|~{3,})/.exec(lines[0] ?? "")?.[1] ?? "```";
  const closing = lines.length > 1 && new RegExp(`^\\s*${opening[0]}{${opening.length},}\\s*$`).test(lines[lines.length - 1] ?? "");
  return <UiBlock key={`${start}:${revision.current}:${scope.original}`} source={source} blockId={start} entry={scope.entry}
    threadId={scope.threadId} original={scope.original} closed={closing} display={scope.display} />;
};
const Paragraph: NonNullable<Components["p"]> = ({ children, node }) => {
  const scope = useContext(MarkdownContext)!;
  const id = node?.properties["data-html-artifact"];
  return typeof id === "string" ? <HtmlArtifact id={id} threadId={scope.threadId}
    eligible={htmlRenderEligible(scope.entry, scope.display, scope.inProcess)} /> : <p>{children}</p>;
};
const markdownComponents: Components = { p: Paragraph, code: Code, pre: ({ children }) => <div className="meeting-code-container">{children}</div> };
export function OpenUIReply(scope: MarkdownScope) {
  const userId = useContext(OpenUiUser);
  const groupKey = resultGroupKey(userId, scope.threadId, scope.entry.itemId, scope.entry.contentVersion, scope.display.versionKey);
  // One reply owns all of its blocks. Replacing or unmounting it must not cancel another answer's shared reads.
  const resultOwner = useRef({ groupKey });
  useEffect(() => {
    const owner = { groupKey }; resultOwner.current = owner;
    return () => { queueMicrotask(() => {
      // React StrictMode immediately replays the same effect; retain that live owner's deduplicated request.
      if (resultOwner.current === owner || resultOwner.current.groupKey !== groupKey) clearResultReads(scope.threadId, groupKey);
    }); };
  }, [scope.threadId, groupKey]);
  const latest = useRef(scope.text); latest.current = scope.text;
  const pending = useRef<number | undefined>(undefined);
  const [sample, setSample] = useState(scope.text);
  const streaming = scope.display.phase === "streaming";
  useEffect(() => {
    if (!streaming) { if (pending.current !== undefined) cancelAnimationFrame(pending.current); pending.current = undefined; return; }
    if (pending.current === undefined) pending.current = requestAnimationFrame(() => { pending.current = undefined; setSample(latest.current); });
  }, [scope.text, streaming]);
  useEffect(() => () => { if (pending.current !== undefined) cancelAnimationFrame(pending.current); }, []);
  const text = streaming ? sample : scope.text;
  const blocks = useMemo(() => activeUiBlocks(text), [text]);
  return <MarkdownContext.Provider value={{ ...scope, text, blocks }}><ReactMarkdown components={markdownComponents} remarkPlugins={[remarkGfm, remarkHtmlArtifacts]} skipHtml>{text}</ReactMarkdown></MarkdownContext.Provider>;
}
