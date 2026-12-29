import { ChevronLeft, ChevronRight, Search, X } from "lucide-react";
import { useEffect, useRef, type ReactNode } from "react";
import type { Base } from "./api";

export const statusNames = { ENABLED: "已启用", DISABLED: "已停用", PENDING: "待授权" };

export function Status({ item }: { item: Base }) {
  return <span className={"kb-tag kb-" + item.status}>{statusNames[item.status]}</span>;
}

export function sourceWarning(item: Base) {
  if (item.sourceStatus === "UNAVAILABLE") return "源库不可用";
  return item.refreshFailed ? "刷新失败，显示上次数据" : "";
}

export function formatTime(value: string | null) {
  return value ? value.replace("T", " ").slice(0, 16) : "—";
}

export function SearchBox({ label, text, change }: { label: string; text: string; change: (s: string) => void }) {
  return <label className="admin-search"><Search size={15}/>
    <input type="search" aria-label={label} placeholder={label} value={text} onChange={e => change(e.target.value)}/>
  </label>;
}

export function Pager({ page, more, change }: { page: number; more: boolean; change: (n: number) => void }) {
  if (!more && page === 1) return null;
  return <div className="kb-pages">
    <button aria-label="上一页" disabled={page === 1} onClick={() => change(page - 1)}><ChevronLeft size={15}/></button>
    <span>第 {page} 页</span>
    <button aria-label="下一页" disabled={!more} onClick={() => change(page + 1)}><ChevronRight size={15}/></button>
  </div>;
}

export function Modal({ title, close, busy, children, footer, small }: {
  title: string; close: () => void; busy: boolean; children: ReactNode; footer: ReactNode; small?: boolean;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    return () => dialog.close();
  }, []);
  return <dialog ref={ref} className={"kb-modal" + (small ? " kb-small" : "")} aria-label={title}
    onCancel={e => { e.preventDefault(); if (!busy) close(); }}>
    <header><h2>{title}</h2><button aria-label="关闭" disabled={busy} onClick={close}><X size={18}/></button></header>
    <div className="kb-modal-body">{children}</div>
    <footer>{footer}</footer>
  </dialog>;
}
