import { ChoiceDrafts } from "./components/chat/BusinessChoice";
import { UiCapabilitiesProvider } from "@/components/openui/capabilities";
import { useCopilotChatConfiguration } from "@copilotkit/react-core/v2";
import "@copilotkit/react-core/v2/styles.css";
import { lazy, Suspense, useEffect, useRef, useState } from "react";
import { ArrowRight, ArrowUp, Check, MessageCirclePlus, Search, Menu, Sparkle, X } from "lucide-react";
import type { AuthUser } from "@/auth/api";
import { apiFetch } from "@/auth/api";
import { AdminPage } from "@/components/AdminPage";
import { clearSkillManagementRoute, hasSkillManagementRoute } from "@/components/skillPackages";
import { OperationDeck } from "@/components/chat/OperationDeck";
import { ApprovalBar } from "@/components/ApprovalBar";
import { friendlyThreadTitle, ThreadListPanel } from "@/components/ThreadListPanel";
import { WindowedTranscript } from "@/components/WindowedTranscript";
import { useThreadCatalog } from "@/readmodel/threadCatalog";
import { useThreadView, getThreadStore } from "@/readmodel/threadStore";
import { InputQueue } from "@/components/chat/InputQueue";
import { submitMessage } from "@/readmodel/submitMessage";
import { publishThreadTitle } from "@/readmodel/threadTitles";
import { OpenUiTheme, OpenUiUser } from "@/components/openui/scope";
import "./h5.css";
import { ChatComposer, type ChatSkill } from "@/components/chat/ChatComposer";
import "./chat.css";
import { useUserTheme } from "@/theme/userTheme";

/** 公共输入组件与受控消息视图组合，历史加载不启动 Agent，也不再连接全量历史通道。 */
const LegacyChatApp = lazy(() => import("@/components/LegacyChatApp"));

export default function App({ user, onLogout, h5 = false }: { user?: AuthUser; onLogout?: () => void; h5?: boolean } = {}) {
  const windowed = import.meta.env.VITE_WINDOWED_TRANSCRIPT !== "false";
  if (!windowed && !h5) {
    return <Suspense fallback={<p>正在加载兼容页面…</p>}><LegacyChatApp /></Suspense>;
  }
  if (!user || !onLogout) return <p>未登录</p>;
  return <UiCapabilitiesProvider key={String(user.userId) + String(h5)} userId={String(user.userId)} channel={h5 ? "web-h5" : "web-pc"}><ChoiceDrafts><WindowedApp user={user} onLogout={onLogout} h5={h5} /></ChoiceDrafts></UiCapabilitiesProvider>;
}

function WindowedApp({ user, onLogout, h5 }: { user: AuthUser; onLogout: () => void; h5: boolean }) {
  const { theme } = useUserTheme();
  const [adminOpen, setAdminOpen] = useState(() => !h5 && hasSkillManagementRoute());
  const [historyOpen, setHistoryOpen] = useState(false);
  const [sidebarHidden, setSidebarHidden] = useState(() => window.matchMedia("(max-width: 760px)").matches);
  useEffect(() => {
    if (h5) return;
    // 窄屏下展开的侧栏会完全遮住聊天区。仅在跨入窄屏时收起，保留用户手动打开的能力。
    const narrow = window.matchMedia("(max-width: 760px)");
    const collapse = () => { if (narrow.matches) setSidebarHidden(true); };
    narrow.addEventListener("change", collapse);
    return () => narrow.removeEventListener("change", collapse);
  }, [h5]);
  const [searching, setSearching] = useState(false);
  const closeNarrowSidebar = () => {
    if (window.matchMedia("(max-width: 760px)").matches) setSidebarHidden(true);
  };
  const [editingTitle, setEditingTitle] = useState(false);
  const [titleDraft, setTitleDraft] = useState("");
  const [titleError, setTitleError] = useState("");
  const [savingTitle, setSavingTitle] = useState(false);
  const config = useCopilotChatConfiguration();
  const threadId = config?.threadId;
  const catalog = useThreadCatalog(h5);
  const sidebarScroll = useRef(0);
  // 只记录主动切换，浏览器回退不能再次压栈。历史条目不携带正文或表单值。
  const drafts=useRef(new Map<string,string>());
  const navigating=useRef<string|undefined>(undefined);
  function rememberThread() {
    if (!threadId) return;
    history.replaceState({...history.state,chatOwner:user.userId,chatThread:threadId},"");
    navigating.current=threadId;
  }
  useEffect(()=>{
    if (threadId && navigating.current && navigating.current!==threadId) {
      history.pushState({chatOwner:user.userId,chatThread:threadId},"");
      navigating.current=undefined;
    }
    const restore=(event:PopStateEvent)=>{
      const state=event.state;
      if (!config || state?.chatOwner!==user.userId || typeof state.chatThread!=="string") return;
      navigating.current=undefined;
      sessionStorage.setItem("session-chat.active-thread",state.chatThread);
      config.setActiveThreadId(state.chatThread,{explicit:true});
      setHistoryOpen(false);
      setSearching(false);
    };
    window.addEventListener("popstate",restore);
    return ()=>window.removeEventListener("popstate",restore);
  },[config,threadId,user.userId]);
  const newThread = () => {
    rememberThread();
    sessionStorage.removeItem("session-chat.active-thread");
    catalog.startNewThread();
    config?.startNewThread();
    if (h5) setHistoryOpen(false);
    else closeNarrowSidebar();
  };
  const activeThread = threadId ? catalog.threads.find(thread => thread.id === threadId) : undefined;
  const headerTitle = activeThread
    ? friendlyThreadTitle(activeThread)
    : threadId
      ? "新对话"
      : "正在初始化会话…";

  useEffect(() => { setEditingTitle(false); setTitleError(""); }, [threadId]);
  const saveTitle = async () => {
    const title = titleDraft.trim();
    if (!title || title.length > 100) { setTitleError("请输入 1 到 100 个字符的会话名称"); return; }
    if (!threadId || savingTitle) return;
    setSavingTitle(true); setTitleError("");
    try {
      const response = await apiFetch(`/agui/run/threads/${encodeURIComponent(threadId)}`, {
        method: "PATCH", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ name: title }),
      });
      if (!response.ok) throw new Error(response.status === 404 ? "会话不存在，请先发送消息" : "保存失败，请重试");
      setEditingTitle(false);
      publishThreadTitle(await response.json());
    } catch (error) { setTitleError(error instanceof Error ? error.message : "保存失败，请重试"); }
    finally { setSavingTitle(false); }
  };

  if (adminOpen && user.admin) return <AdminPage user={user} onLogout={onLogout} onBack={() => { clearSkillManagementRoute(); setAdminOpen(false); }} />;

  if (h5) return (
    <main className="h5-shell">
      <ThreadListPanel catalog={catalog} user={user} onLogout={onLogout} h5 hidden={!historyOpen}
        onCollapse={() => setHistoryOpen(false)} onSelect={() => {rememberThread();setHistoryOpen(false);}} onNewThread={newThread} />
      <section className="h5-chat" hidden={historyOpen}>
        <header className="h5-header">
          <h1>海卓大脑</h1>
          <nav aria-label="对话操作">
            <button type="button" onClick={() => setHistoryOpen(true)}>历史</button>
            <button type="button" onClick={newThread} disabled={!threadId}>新对话</button>
          </nav>
        </header>
        {threadId ? <OpenUiUser.Provider value={String(user.userId)}><ChatBody drafts={drafts.current} key={threadId} threadId={threadId} h5 /></OpenUiUser.Provider> : (
          <p className="m-auto text-sm text-muted-foreground" role="status">正在初始化会话…</p>
        )}
      </section>
    </main>
  );

  return (
    <main className={`pc-chat-shell ${theme === "dark" ? "dark" : ""} flex h-screen w-screen overflow-hidden bg-background`}>
      <div className="flex h-full w-full min-w-0 max-[760px]:flex-col">
        <ThreadListPanel catalog={catalog} scrollPosition={sidebarScroll} user={user} onLogout={onLogout} onAdmin={() => setAdminOpen(true)} hidden={sidebarHidden} onCollapse={() => setSidebarHidden(true)}
          searching={searching} onSearch={setSearching} onSelect={()=>{rememberThread();closeNarrowSidebar();}} onNewThread={newThread} />
        {threadId ? (
          <section className="chat-main flex min-h-0 min-w-0 flex-1 flex-col bg-card">
            <header className="relative flex shrink-0 items-center">
              {!sidebarHidden && <button type="button" className="chat-sidebar-toggle" aria-label="隐藏会话列表" title="隐藏会话列表" onClick={() => { setSearching(false); setSidebarHidden(true); }}><Menu size={20} /></button>}
              {sidebarHidden && <>
                <span className="chat-brand-logo"><img src="/brand/dolphin-source.png" alt="海豚 Logo" /></span>
                <nav className="chat-shortcuts" aria-label="会话快捷操作">
                  <button type="button" aria-label="显示会话列表" title="显示会话列表" onClick={() => setSidebarHidden(false)}><Menu size={18} /></button>
                  <button type="button" aria-label="搜索对话" title="搜索对话" onClick={() => { setSearching(true); setSidebarHidden(false); }}><Search size={18} /></button>
                  <button type="button" aria-label="新建对话" title="新建对话" onClick={newThread}><MessageCirclePlus size={18} /></button>
                </nav>
              </>}
              {editingTitle ? (
                <form className="flex min-w-0 max-w-[75%] items-center gap-1" onSubmit={event => { event.preventDefault(); void saveTitle(); }}>
                  <input autoFocus aria-label="会话名称" maxLength={100} value={titleDraft}
                    onChange={event => setTitleDraft(event.target.value)} onKeyDown={event => {
                      if (event.key === "Escape") { setEditingTitle(false); setTitleError(""); }
                    }} className="h-8 min-w-0 rounded-md border border-border bg-background px-2 text-sm text-foreground outline-none focus:ring-2 focus:ring-primary/40" />
                  <button type="submit" disabled={savingTitle} aria-label="保存会话名称" title="保存" className="rounded-md p-1.5 hover:bg-accent disabled:opacity-50"><Check className="size-4" /></button>
                  <button type="button" disabled={savingTitle} aria-label="取消修改名称" title="取消" onClick={() => { setEditingTitle(false); setTitleError(""); }} className="rounded-md p-1.5 hover:bg-accent"><X className="size-4" /></button>
                </form>
              ) : (
                <button type="button" aria-label="修改会话名称" title="修改会话名称"
                  onClick={() => { setTitleDraft(headerTitle); setTitleError(""); setEditingTitle(true); }}
                  className="group flex min-w-0 items-center gap-2 rounded-md px-2 py-1 text-sm font-medium text-muted-foreground hover:bg-accent hover:text-foreground">
                  <span className="truncate text-[17px] font-semibold">{headerTitle}</span>
                </button>
              )}
              {titleError && <span role="alert" className="absolute top-full z-10 rounded-md border border-border bg-card px-2 py-1 text-xs text-destructive shadow-sm">{titleError}</span>}
            </header>
            <OpenUiTheme.Provider value={theme}><OpenUiUser.Provider value={String(user.userId)}><ChatBody drafts={drafts.current} key={threadId} threadId={threadId} /></OpenUiUser.Provider></OpenUiTheme.Provider>
          </section>
        ) : (
          <div className="relative flex flex-1 items-center justify-center text-sm text-muted-foreground">
            {sidebarHidden && <button type="button" onClick={() => setSidebarHidden(false)}
              aria-label="显示会话列表" title="显示会话列表"
              className="absolute top-2 left-3 flex size-8 items-center justify-center rounded-full hover:bg-accent">
              <Menu className="size-4" />
            </button>}
            正在初始化会话…
          </div>
        )}
      </div>
    </main>
  );
}

const suggestedPrompts = ["安排一场会议", "查看我的会议", "你可以帮我做什么？"];

function ChatBody({ threadId, drafts, h5 = false }: { threadId: string; drafts: Map<string,string>; h5?: boolean }) {
  const [text, updateText] = useState(()=>drafts.get(threadId)??"");
  function setText(value:string) {
    if (value) drafts.set(threadId,value); else drafts.delete(threadId);
    updateText(value);
  }
  return <>
    <div className={h5 ? "h5-transcript" : "chat-transcript flex min-h-0 min-w-0 flex-1 flex-col"}>
      <WindowedTranscript threadId={threadId} emptyState={h5 ? (
        <div className="h5-welcome">
          <Sparkle aria-hidden size={36} />
          <h2>你好，我是海卓大脑</h2>
          <p>想做什么，直接告诉我。</p>
          <div className="h5-prompts">
            {suggestedPrompts.map(prompt => (
              <button type="button" key={prompt} onClick={() => setText(prompt)}>
                {prompt}<ArrowRight size={16} aria-hidden />
              </button>
            ))}
          </div>
        </div>
      ) : undefined} />
    </div>
    <div className={h5 ? "h5-composer-footer" : "chat-footer min-w-0 shrink-0"}>
      <ApprovalBar threadId={threadId} />
      <OperationDeck key={"deck-"+threadId} thread={threadId} />
      <ChatInput key={threadId} threadId={threadId} text={text} setText={setText} h5={h5} />
    </div>
  </>;
}

function ChatInput({ threadId, text, setText, h5 }: {
  threadId: string; text: string; setText: (text: string) => void; h5: boolean;
}) {
  const view = useThreadView(threadId);
  const submission = view.submission;
  const protocol = view.status?.inputQueue?.protocolVersion;
  useEffect(() => {
    // 仅当前挂载的会话保存已受理状态，避免旧请求迟到时覆盖新会话。
    if (protocol && protocol >= 2) {
      try { sessionStorage.setItem("session-chat.active-thread", threadId); }
      catch { /* 浏览器禁用存储时仍可在当前页继续对话。 */ }
    }
  }, [threadId, protocol]);
  const [selectedSkill, setSelectedSkill] = useState<ChatSkill>();
  useEffect(() => {
    if (submission?.phase === "rejected" && !text) {
      setText(submission.text);
      setSelectedSkill(submission.selectedSkill ? { ...submission.selectedSkill, description: "" } : undefined);
    }
  }, [submission?.requestId, submission?.phase]);
  const [attachment,setAttachment]=useState<{id:string;name:string}>();
  const [uploading,setUploading]=useState(false);
  const send = async (message: string, retry = false) => {
    await submitMessage(threadId, message, { retry, selectedSkill, attachment, onStarted: () => { setAttachment(undefined); setText(""); setSelectedSkill(undefined); } });
  };
  const disabled = view.status?.inputQueue ? view.status.inputQueue.accepting===false || view.loading || !!view.rewriting : view.submissionBlocked;
  const notice = submission?.phase === "uncertain" || submission?.phase === "rejected" ? submission.error
    : "";
  return (
    <div data-copilotkit className="w-full min-w-0 pt-1">
      {view.status?.inputQueue?.accepting===false && <p role="status">暂时停止接收新消息和卡片答复，已受理的任务继续处理。</p>}
      {view.status?.inputQueue && <InputQueue key={threadId} thread={threadId}
        revision={Math.max(view.inputRevision ?? 0,view.status.inputQueue.interactionRevision)} />}
      {view.inputs?.map(row => <div key={row.requestId} className="truncate text-xs" role="status">
        {row.phase === "sending" ? "发送中" : row.error}
        {row.phase === "uncertain" && <button onClick={() => void submitMessage(threadId,row.text,{retryId:row.requestId})}>核对并重试</button>}
        {row.phase === "rejected" && <button disabled={!!text} onClick={()=>{
          setText(row.text); setAttachment(row.attachment);
          setSelectedSkill(row.selectedSkill ? {...row.selectedSkill,description:""} : undefined);
          getThreadStore(threadId).finishInput(row);
        }}>恢复草稿</button>} · {row.text.slice(0,40)}
      </div>)}
      {notice && <p role="status" className="mb-2 text-xs text-muted-foreground">{notice}</p>}
      {submission?.phase === "uncertain" && (
        <button onClick={() => void send(submission.text, true)} className="mb-2 text-xs underline">
          重试同一请求
        </button>
      )}
      {h5 && !view.status?.inputQueue ? (
        <form className="h5-composer" onSubmit={event => { event.preventDefault(); void send(text); }}>
          <textarea aria-label="消息" placeholder="发消息…" rows={2} value={text}
            disabled={disabled} onChange={event => setText(event.target.value)} />
          <button type="submit" aria-label="发送消息" disabled={!text.trim() || disabled}>
            <ArrowUp size={20} aria-hidden />
          </button>
        </form>
      ) : <ChatComposer mobile={h5} text={text} setText={setText} disabled={disabled || uploading}
        uploadThread={view.status?.inputQueue?.attachments ? threadId : undefined}
        attachment={attachment} onAttachment={setAttachment} onUploading={setUploading}
        selected={selectedSkill} onSelect={setSelectedSkill} onSend={() => void send(text)} />}
    </div>
  );
}
