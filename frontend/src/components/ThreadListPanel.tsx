import { pendingThreads } from "@/readmodel/threadStore";
import { useCopilotChatConfiguration, type Thread } from "@copilotkit/react-core/v2";
import { Check, ChevronLeft, MessageCirclePlus, PanelLeftClose, MessageSquare, MoreHorizontal, PencilLine, Pin, ListChecks, Share2, Search, Trash2, X } from "lucide-react";
import { useEffect, useLayoutEffect, useRef, useState, type RefObject } from "react";
import { createPortal } from "react-dom";

import type { AuthUser } from "@/auth/api";
import { apiFetch } from "@/auth/api";
import { publishThreadTitle } from "@/readmodel/threadTitles";
import type { ThreadCatalog } from "@/readmodel/threadCatalog";
import { ChangePasswordButton } from "@/auth/ChangePasswordButton";
import { AccountMenu } from "@/components/AccountMenu";
import { ScrollArea } from "@/components/ui/scroll-area";
import { cn } from "@/lib/utils";

const ACTIVE_THREAD_KEY = "session-chat.active-thread";
type SidebarThread = Thread & { pinned: boolean };

/** 优先展示可读姓名（中文或纯 ASCII）；乱码名回退手机号。 */
function accountLabel(user: AuthUser) {
  const name = user.name?.trim();
  if (!name) return user.phone;
  if (/[\u4e00-\u9fff]/.test(name) || /^[A-Za-z0-9 _.-]+$/.test(name)) return name;
  return user.phone;
}

export function ThreadListPanel({ catalog, scrollPosition, user, onLogout, onAdmin, hidden = false, searching, onSearch, onCollapse, onSelect, onNewThread, h5 = false }: {
  catalog: ThreadCatalog; scrollPosition?: RefObject<number>;
  user?: AuthUser; onLogout?: () => void; onAdmin?: () => void; hidden?: boolean; onCollapse?: () => void;
  searching?: boolean; onSearch?: (open: boolean) => void;
  onSelect?: () => void; onNewThread?: () => void; h5?: boolean;
}) {
  const [query, setQuery] = useState("");
  const chatConfig = useCopilotChatConfiguration();
  const restoredThreadRef = useRef(false);
  const {
    threads,
    isLoading,
    error,
    hasMoreThreads,
    isFetchingMoreThreads,
    fetchMoreError,
    fetchMoreThreads,
    refetchThreads,
    startNewThread,
  } = catalog;
  const viewport = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const element = viewport.current;
    if (!element || !scrollPosition) return;
    element.scrollTop = scrollPosition.current;
    return () => { scrollPosition.current = element.scrollTop; };
  }, [scrollPosition]);

  const [menu, setMenu] = useState<{ thread: SidebarThread; x: number; y: number }>();
  const menuElement = useRef<HTMLDivElement>(null);
  const menuTrigger = useRef<HTMLElement | null>(null);
  const [selected, setSelected] = useState<Set<string> | null>(null);
  const [rename, setRename] = useState<{ id: string; name: string }>();
  const [remove, setRemove] = useState<Thread[]>([]);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");
  const [shareStatus, setShareStatus] = useState("");
  const [shareCopyFallback, setShareCopyFallback] = useState("");
  const pendingShare = useRef<{ thread: string; requestId: string } | undefined>(undefined);
  useEffect(() => {
    if (shareStatus !== "分享链接已复制") return;
    const timer = setTimeout(() => setShareStatus(""), 3000);
    return () => clearTimeout(timer);
  }, [shareStatus]);
  const selecting = selected !== null;
  const exitSelection = () => { setSelected(null); setNotice(""); menuTrigger.current?.focus(); };

  useEffect(() => {
    if (!selecting || h5) return;
    menuTrigger.current?.closest(".chat-thread-row")?.querySelector<HTMLInputElement>('input[type="checkbox"]')?.focus();
  }, [selecting, h5]);

  useEffect(() => {
    if (!selecting || h5) return;
    const onEscape = (event: globalThis.KeyboardEvent) => {
      if (event.key !== "Escape" || event.defaultPrevented || event.isComposing || busy || menu || rename || remove.length) return;
      // 模态操作先处理自己的 Escape，不让同一次按键顺带退出多选。
      if (document.querySelector('[role="dialog"][aria-modal="true"]')) return;
      event.preventDefault(); exitSelection();
    };
    document.addEventListener("keydown", onEscape);
    return () => document.removeEventListener("keydown", onEscape);
  }, [selecting, h5, busy, menu, rename, remove.length]);

  const closeMenu = () => { setMenu(undefined); menuTrigger.current?.focus(); };
  const openMenu = (thread: SidebarThread, x: number, y: number, trigger: HTMLElement) => {
    menuTrigger.current = trigger;
    setMenu({ thread, x: Math.max(8, Math.min(x, window.innerWidth - 176)), y: Math.max(8, Math.min(y, window.innerHeight - 248)) });
  };
  useEffect(() => {
    if (!menu) return;
    menuElement.current?.querySelector<HTMLElement>('[role="menuitem"]')?.focus();
    const dismiss = (event: PointerEvent) => { if (!menuElement.current?.contains(event.target as Node)) setMenu(undefined); };
    const hide = () => setMenu(undefined);
    document.addEventListener("pointerdown", dismiss);
    window.addEventListener("resize", hide);
    return () => { document.removeEventListener("pointerdown", dismiss); window.removeEventListener("resize", hide); };
  }, [menu]);

  const copyShare = async (url: string) => {
    try { await navigator.clipboard.writeText(url); setShareCopyFallback(""); setShareStatus("分享链接已复制"); }
    catch { setShareCopyFallback(url); setShareStatus("链接已生成，自动复制失败，请手动复制或重试"); }
  };
  const shareNow = async (thread: string) => {
    if (busy) return;
    closeMenu(); setBusy(true); setNotice(""); setShareCopyFallback(""); setShareStatus("正在生成分享链接…");
    const task = pendingShare.current?.thread === thread ? pendingShare.current : { thread, requestId: crypto.randomUUID() };
    pendingShare.current = task;
    try {
      const response = await apiFetch(`/api/threads/${encodeURIComponent(thread)}/share`, {
        method: "POST", headers: { "Content-Type": "application/json" }, signal: AbortSignal.timeout(15000),
        body: JSON.stringify({ request_id: task.requestId }),
      });
      const value = await response.json();
      if (!response.ok) {
        if (response.status < 500) pendingShare.current = undefined;
        throw new Error(value.error ?? value.message ?? "分享未完成，请重试");
      }
      pendingShare.current = undefined;
      await copyShare(new URL(value.path, window.location.origin).href);
    } catch (error) { setShareStatus(""); setNotice(error instanceof Error ? error.message : "分享结果未确认，请再次点击分享重试"); }
    finally { setBusy(false); }
  };

  const update = async (id: string, body: { name: string } | { pinned: boolean }) => {
    const response = await apiFetch(`/agui/run/threads/${encodeURIComponent(id)}`, {
      method: "PATCH", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
    });
    if (!response.ok) throw new Error("未能更新对话，请重试");
    if ("name" in body) {
      publishThreadTitle(await response.json());
      return;
    }
    catalog.setPinned(id, body.pinned);
  };
  const pin = async (thread: SidebarThread) => {
    closeMenu(); setNotice(""); setBusy(true);
    try { await update(thread.id, { pinned: !isPinned(thread) }); }
    catch (error) { setNotice(error instanceof Error ? error.message : "置顶失败，请重试"); }
    finally { setBusy(false); }
  };
  const saveName = async () => {
    if (!rename || busy) return;
    const name = rename.name.trim();
    if (!name || name.length > 100) { setNotice("请输入1到100个字符的对话名称"); return; }
    setBusy(true); setNotice("");
    try { await update(rename.id, { name }); setRename(undefined); }
    catch (error) { setNotice(error instanceof Error ? error.message : "重命名失败，请重试"); }
    finally { setBusy(false); }
  };
  const toggleSelected = (id: string) => setSelected(current => {
    if (!current) return null;
    const next = new Set(current); if (next.has(id)) next.delete(id); else next.add(id); return next;
  });

  const activeThreadId = chatConfig?.threadId;
  const [pending, setPending] = useState(pendingThreads);
  useEffect(() => {
    const update = () => setPending(pendingThreads());
    window.addEventListener("chat-submission", update);
    return () => window.removeEventListener("chat-submission", update);
  }, []);

  useEffect(() => {
    if (!chatConfig || restoredThreadRef.current) return;
    restoredThreadRef.current = true;
    const saved = sessionStorage.getItem(ACTIVE_THREAD_KEY);
    if (saved) chatConfig.setActiveThreadId(saved, { explicit: true });
  }, [chatConfig]);

  const handleNewThread = () => {
    if (onNewThread) {
      onNewThread();
      return;
    }
    sessionStorage.removeItem(ACTIVE_THREAD_KEY);
    startNewThread();
    chatConfig?.startNewThread();
  };

  const handleSelectThread = (threadId: string) => {
    sessionStorage.setItem(ACTIVE_THREAD_KEY, threadId);
    chatConfig?.setActiveThreadId(threadId, { explicit: true });
    onSelect?.();
  };

  const deleteSelected = async () => {
    if (busy) return;
    setBusy(true); setNotice("");
    let removed = 0;
    try {
      for (const thread of remove) {
        const response = await apiFetch(`/agui/run/threads/${encodeURIComponent(thread.id)}`, { method: "DELETE" });
        if (!response.ok) throw new Error(response.status === 409 ? "请先结束对话中的任务，再删除。" : "删除未完成，请重试。");
        catalog.removeThread(thread.id);
        removed++;
        setSelected(current => { if (!current) return null; const next = new Set(current); next.delete(thread.id); return next; });
        if (thread.id === activeThreadId) handleNewThread();
      }
      setSelected(null); setRemove([]);
    } catch (error) {
      setRemove(current => current.slice(removed));
      setNotice(`${removed ? `已删除${removed}条；` : ""}${error instanceof Error ? error.message : "删除未完成"}`);
    } finally { setBusy(false); }
  };

  const search = h5 || searching ? query.trim().toLowerCase() : "";
  const results = search ? threads.filter(thread => friendlyThreadTitle(thread).toLowerCase().includes(search)) : threads;
  const pageEnd = useRef<HTMLDivElement>(null);
  // 只观察侧栏自己的滚动区域。搜索限定为已加载的对话，避免少量匹配结果触发连续翻页。
  const autoLoad = !hidden && !search && hasMoreThreads && !isLoading && !isFetchingMoreThreads && !fetchMoreError;
  useEffect(() => {
    const root = viewport.current, end = pageEnd.current;
    if (!autoLoad || !root || !end) return;
    let active = true;
    const observer = new IntersectionObserver(entries => {
      if (!active || !entries.some(entry => entry.isIntersecting)) return;
      active = false;
      observer.disconnect();
      fetchMoreThreads();
    }, { root, rootMargin: "0px 0px 100px 0px" });
    observer.observe(end);
    return () => { active = false; observer.disconnect(); };
  }, [autoLoad, fetchMoreThreads, threads.length]);

  // SDK 将续页 HTTP 状态放在错误消息末尾。游标过期后重发同一请求仍会失败。
  const cursorInvalid = fetchMoreError?.message.endsWith(": 400");
  const pagination = hasMoreThreads && !search && (
    <div ref={pageEnd} className="min-h-px text-center text-sm text-muted-foreground" role="status">
      {isFetchingMoreThreads ? "正在加载更多对话…" : fetchMoreError && (
        <button type="button" className={h5 ? "h5-load-more" : "w-full py-2"}
          onClick={cursorInvalid ? () => { viewport.current?.scrollTo(0, 0); refetchThreads(); } : fetchMoreThreads}>
          {cursorInvalid ? "分页已过期，点击重新加载列表" : "加载失败，点击重试"}
        </button>
      )}
    </div>
  );
  if (h5) {
    return <aside className="h5-history" aria-label="历史对话" hidden={hidden}>
      <header className="h5-header">
        <button type="button" onClick={onCollapse}><ChevronLeft size={18} aria-hidden />返回</button>
        <h1>历史对话</h1>
      </header>
      <div className="h5-account">
        {user && <span>{accountLabel(user)}</span>}
        {user && <ChangePasswordButton/>}
        {onLogout && <button type="button" onClick={onLogout}>退出登录</button>}
      </div>
      <label className="h5-search">
        <Search size={18} aria-hidden />
        <input type="search" aria-label="搜索已加载对话" placeholder="搜索已加载对话" value={query}
          onChange={event => setQuery(event.target.value)} />
      </label>
      <div ref={viewport} className="h5-history-list">
        {isLoading && <ThreadListHint text="正在加载会话…" />}
        {error && <button type="button" onClick={refetchThreads}>会话列表加载失败，点击重试</button>}
        {!isLoading && !error && results.length === 0 && <ThreadListHint text={search ? "没有匹配的对话" : "还没有历史对话"} />}
        {results.map(thread => <button type="button" className="h5-thread" key={thread.id}
          aria-current={activeThreadId === thread.id ? "true" : undefined} onClick={() => handleSelectThread(thread.id)}>
          <MessageSquare size={19} aria-hidden />
          <span><strong>{friendlyThreadTitle(thread)}</strong><small>{formatThreadTime(thread.lastRunAt ?? thread.updatedAt)}</small></span>
        </button>)}
        {pagination}
      </div>
      <footer className="h5-history-footer">
        <button type="button" onClick={handleNewThread} disabled={!chatConfig}>新建对话</button>
      </footer>
    </aside>;
  }

  const closeSearch = () => {
    setQuery("");
    onSearch?.(false);
  };
  return (
    <aside
      className={cn("grid h-full w-[260px] min-w-0 max-w-[260px] shrink-0 grid-rows-[auto_auto_minmax(0,1fr)_auto] overflow-hidden border-r border-border/80 bg-secondary/40 max-[760px]:h-[180px] max-[760px]:w-full max-[760px]:max-w-none max-[760px]:border-r-0 max-[760px]:border-b", hidden && "hidden")}
      aria-label="会话列表"
    >
      <div className="chat-brand">
        <span className="chat-brand-logo"><img src="/brand/dolphin-source.png" alt="海豚 Logo" /></span>
        <div><h2>海豚</h2><p>SHSETS AI WORKBENCH</p></div>
        {onSearch && <div className="chat-shortcuts">
          <button type="button" title="搜索对话" aria-expanded={searching} onClick={() => searching ? closeSearch() : onSearch(true)}><Search size={18} /></button>
          <button type="button" title="隐藏会话列表" onClick={() => { closeSearch(); onCollapse?.(); }}><PanelLeftClose size={18} /></button>
        </div>}
      </div>

      <div className="chat-sidebar-actions">
        <button type="button" className="chat-new-thread flex w-full items-center gap-2" onClick={handleNewThread}>
          <MessageCirclePlus size={17} />新建对话
        </button>
        {searching && !hidden ? <div className="chat-history-search">
          <input autoFocus type="search" aria-label="搜索已加载的对话" placeholder="搜索已加载的对话"
            value={query} onChange={event => setQuery(event.target.value)}
            onKeyDown={event => { if (event.key === "Escape") closeSearch(); }} />
          <button type="button" title="关闭搜索" onClick={closeSearch}><X size={16} /></button>
        </div> : <p className="chat-recent-label">最近对话</p>}
        {selected && <div className="chat-selection-bar" role="region" aria-label="会话多选操作"><span aria-live="polite">已选{selected.size}项</span>
          <button type="button" disabled={!selected.size || busy} title={selected.size ? "删除勾选的对话" : "请先勾选需要删除的对话"}
            onClick={() => { setNotice(""); setRemove(threads.filter(thread => selected.has(thread.id))); }}>批量删除</button>
          <button type="button" disabled={busy} title="取消多选（Esc）" onClick={exitSelection}>取消多选</button></div>}
        {shareStatus && shareStatus !== "分享链接已复制" && <p className="chat-share-status" role="status">{shareStatus}</p>}
        {shareCopyFallback && <div className="chat-share-fallback"><input aria-label="分享链接" readOnly value={shareCopyFallback} onFocus={event => event.target.select()}/>
          <button type="button" onClick={() => void copyShare(shareCopyFallback)}>复制链接</button></div>}
        {(notice || catalog.pinError) && !rename && !remove.length && <p className="chat-sidebar-notice" role="status">{notice || catalog.pinError}</p>}
        {error && <button type="button" onClick={refetchThreads}>会话列表加载失败，点击重试</button>}
      </div>

      <ScrollArea viewportRef={viewport} className="min-h-0 min-w-0 overflow-hidden px-2">
        <div className="grid grid-cols-1 w-full max-w-full min-w-0 gap-0.5 pb-3">
          {pending.filter(id => id !== activeThreadId).map((id, index) =>
            <button type="button" key={id} className="p-2 text-left text-xs underline"
              onClick={() => handleSelectThread(id)}>返回待确认对话 {index + 1}</button>)}
          {isLoading ? (
            <ThreadListHint text="正在加载会话..." />
          ) : error && !threads.length ? null : search && !results.length ? (
            <ThreadListHint text="没有匹配的对话" />
          ) : threads.length === 0 ? (
            <ThreadListHint text="还没有会话。发送第一条消息后会自动刷新这里。" />
          ) : (
            results.map((thread, index) => (
              <div key={thread.id}>
              {threadGroup(thread) !== (index ? threadGroup(results[index - 1]!) : "今天") && <p className="chat-thread-date">{threadGroup(thread)}</p>}
              <ThreadRow
                key={thread.id}
                thread={thread}
                active={thread.id === activeThreadId}
                onSelect={() => selected ? toggleSelected(thread.id) : handleSelectThread(thread.id)}
                selected={selected?.has(thread.id)} selecting={selected !== null}
                onMenu={(x, y, trigger) => openMenu(thread, x, y, trigger)}
              />
              </div>
            ))
          )}

          {pagination}
        </div>
      </ScrollArea>

      {user && onLogout ? (
        <div className="flex items-center gap-2 border-t border-border/70 px-3 py-3">
          <div className="flex size-8 shrink-0 items-center justify-center rounded-full bg-primary/10 text-xs font-semibold text-primary">
            {accountLabel(user).slice(0, 1)}
          </div>
          <div className="min-w-0 flex-1">
            <p className="truncate text-sm font-medium text-foreground">{accountLabel(user)}</p>
            <p className="truncate text-[11px] text-muted-foreground">{user.phone}</p>
          </div>
          <AccountMenu onAdmin={user.admin ? onAdmin : undefined} onLogout={onLogout} />
        </div>
      ) : null}
      {shareStatus === "分享链接已复制" && createPortal(<div className="chat-share-toast" role="status" aria-live="polite"><span className="chat-share-success-icon"><Check size={15} strokeWidth={3} aria-hidden/></span>对话链接已复制</div>, document.body)}
      {menu && createPortal(<div ref={menuElement} className="chat-thread-menu" role="menu" aria-label="对话操作"
        style={{ left: menu.x, top: menu.y }} onKeyDown={event => {
          if (event.key === "Escape" || event.key === "Tab") { closeMenu(); return; }
          const items = Array.from(menuElement.current?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]:not(:disabled)') ?? []);
          const index = items.indexOf(document.activeElement as HTMLButtonElement);
          if (event.key === "ArrowDown" || event.key === "ArrowUp") { event.preventDefault(); items[(index + (event.key === "ArrowDown" ? 1 : -1) + items.length) % items.length]?.focus(); }
        }}>
        <button type="button" role="menuitem" onClick={() => { setRename({ id: menu.thread.id, name: friendlyThreadTitle(menu.thread) }); setNotice(""); closeMenu(); }}><PencilLine size={17}/>重命名</button>
        <button type="button" role="menuitem" disabled={busy} onClick={() => void pin(menu.thread)}><Pin size={17}/>{isPinned(menu.thread) ? "取消置顶" : "置顶"}</button>
        <button type="button" role="menuitem" disabled={busy} onClick={() => void shareNow(menu.thread.id)}><Share2 size={17}/>分享</button>
        <button type="button" role="menuitem" disabled={busy} onClick={() => { setSelected(new Set()); setNotice(""); closeMenu(); }}><ListChecks size={17}/>多选</button>
        <button type="button" role="menuitem" className="chat-menu-delete" disabled={busy} onClick={() => { setRemove([menu.thread]); setNotice(""); closeMenu(); }}><Trash2 size={17}/>删除</button>
      </div>, document.body)}
      {(rename || remove.length > 0) && createPortal(<div className="chat-dialog-overlay" onMouseDown={event => {
        if (!busy && event.target === event.currentTarget) { setRename(undefined); setRemove([]); }
      }}><div className="chat-confirmation chat-sidebar-dialog" role="dialog" aria-modal="true" aria-label={rename ? "重命名对话" : "删除对话"}
        onKeyDown={event => { if (event.key === "Escape" && !busy) { event.preventDefault(); event.stopPropagation(); setRename(undefined); setRemove([]); }
          if (event.key === "Tab") { const buttons = Array.from(event.currentTarget.querySelectorAll<HTMLElement>('button:not(:disabled), input:not(:disabled)'));
            if (event.shiftKey && document.activeElement === buttons[0]) { event.preventDefault(); buttons[buttons.length - 1]?.focus(); }
            else if (!event.shiftKey && document.activeElement === buttons[buttons.length - 1]) { event.preventDefault(); buttons[0]?.focus(); } }
        }}>
        <header><h2>{rename ? "重命名对话" : `删除${remove.length > 1 ? ` ${remove.length} 条` : ""}对话？`}</h2>
          <button type="button" aria-label="关闭对话操作" disabled={busy} onClick={() => { setRename(undefined); setRemove([]); }}><X size={18}/></button></header>
        {rename ? <form onSubmit={event => { event.preventDefault(); void saveName(); }}>
          <input autoFocus aria-label="对话名称" maxLength={100} value={rename.name} disabled={busy} onChange={event => setRename({ ...rename, name: event.target.value })}/>
          {notice && <p role="alert">{notice}</p>}
          <footer><button type="button" disabled={busy} onClick={() => setRename(undefined)}>取消</button><button type="submit" className="chat-dialog-primary" disabled={busy}>保存</button></footer>
        </form> : <><p>对话将从列表移除，原始执行记录会保留。</p>{notice && <p role="alert">{notice}</p>}
          <footer><button type="button" autoFocus disabled={busy} onClick={() => setRemove([])}>取消</button><button type="button" className="chat-dialog-danger" disabled={busy} onClick={() => void deleteSelected()}>{busy ? "删除中…" : "确认删除"}</button></footer></>}
      </div></div>, document.body)}
    </aside>
  );
}

function ThreadRow({
  thread,
  active,
  onSelect,
  onMenu, selected, selecting,
}: {
  thread: SidebarThread;
  active: boolean;
  onSelect: () => void;
  onMenu: (x: number, y: number, trigger: HTMLElement) => void;
  selected?: boolean; selecting: boolean;
}) {
  return (
    <div
      className={cn("chat-thread-row", active && "is-active", selected && "is-selected")}
      onContextMenu={event => { event.preventDefault(); if (!selecting) onMenu(event.clientX, event.clientY, event.currentTarget.querySelector('button')!); }}
    >
      {selecting && <input type="checkbox" aria-label={`选择对话 ${friendlyThreadTitle(thread)}`} checked={selected ?? false} onChange={onSelect}/>}
      <button type="button" onClick={onSelect} className="chat-thread-title" aria-current={active ? "true" : undefined}
        onKeyDown={event => { if (event.key === "ContextMenu" || event.key === "F10" && event.shiftKey) { event.preventDefault(); if (!selecting) { const box = event.currentTarget.getBoundingClientRect(); onMenu(box.right - 8, box.top, event.currentTarget); } } }}>
        <span>
          {thread.name || friendlyThreadTitle(thread)}
        </span>
        {isPinned(thread) && <Pin size={12} aria-label="已置顶"/>}
      </button>
      {!selecting && <button type="button" className="chat-thread-more" aria-label={`对话菜单 ${friendlyThreadTitle(thread)}`} onClick={event => {
        const box = event.currentTarget.getBoundingClientRect(); onMenu(box.right, box.bottom, event.currentTarget);
      }}><MoreHorizontal size={18}/></button>}
    </div>
  );
}

function isPinned(thread: SidebarThread) { return thread.pinned; }
function threadGroup(thread: SidebarThread) {
  if (isPinned(thread)) return "置顶";
  const stamp = new Date(thread.lastRunAt ?? thread.updatedAt ?? thread.createdAt ?? "");
  const today = new Date(); today.setHours(0, 0, 0, 0);
  if (stamp.getTime() >= today.getTime()) return "今天";
  const yesterday = new Date(today); yesterday.setDate(yesterday.getDate() - 1);
  if (stamp.getTime() >= yesterday.getTime()) return "昨天";
  return "更早";
}

function ThreadListHint({ text }: { text: string }) {
  return (
    <div className="w-full max-w-full min-w-0 rounded-xl px-2.5 py-3 text-sm leading-6 break-words text-muted-foreground">
      {text}
    </div>
  );
}

/** 与侧栏会话行同一套标题规则，供主栏 header 复用。 */
export function friendlyThreadTitle(thread: Thread) {
  if (thread.name?.trim()) return thread.name.trim();
  const stamp = thread.createdAt ?? thread.updatedAt ?? thread.lastRunAt;
  if (stamp) {
    const date = new Date(stamp);
    if (!Number.isNaN(date.getTime())) {
      return `会话 · ${date.toLocaleString(undefined, {
        month: "numeric",
        day: "numeric",
        hour: "2-digit",
        minute: "2-digit",
      })}`;
    }
  }
  const short = thread.id.length > 14 ? `${thread.id.slice(0, 8)}…` : thread.id;
  return `会话 ${short}`;
}

function formatThreadTime(value?: string) {
  if (!value) return "暂无运行记录";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}
