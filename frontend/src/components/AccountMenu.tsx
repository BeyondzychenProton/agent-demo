import { useEffect, useId, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { LayoutDashboard, LogOut, Moon, Settings, Sun } from "lucide-react";
import { useUserTheme } from "@/theme/userTheme";

/** 侧栏唯一账户入口，管理项由当前用户权限决定。 */
export function AccountMenu({ onAdmin, onLogout }: { onAdmin?: () => void; onLogout: () => void }) {
  const { theme, toggleTheme } = useUserTheme();
  const [position, setPosition] = useState<{ left: number; top: number }>();
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const id = useId();
  const close = (restoreFocus = false) => { setPosition(undefined); if (restoreFocus) trigger.current?.focus(); };
  const open = () => {
    const box = trigger.current!.getBoundingClientRect();
    const height = (onAdmin ? 3 : 2) * 42 + 14;
    setPosition({ left: Math.max(8, Math.min(box.right - 184, window.innerWidth - 192)),
      top: box.top > height + 8 ? box.top - height - 8 : Math.min(box.bottom + 8, window.innerHeight - height - 8) });
  };
  useEffect(() => {
    if (!position) return;
    menu.current?.querySelector<HTMLButtonElement>('[role="menuitem"]')?.focus();
    const dismiss = (event: PointerEvent) => {
      if (!menu.current?.contains(event.target as Node) && !trigger.current?.contains(event.target as Node)) close();
    };
    const resize = () => close();
    document.addEventListener("pointerdown", dismiss);
    window.addEventListener("resize", resize);
    return () => { document.removeEventListener("pointerdown", dismiss); window.removeEventListener("resize", resize); };
  }, [position]);

  return <>
    <button ref={trigger} type="button" className="chat-account-trigger" aria-label="账户菜单" title="账户菜单"
      aria-haspopup="menu" aria-expanded={!!position} aria-controls={position ? id : undefined}
      onClick={() => position ? close(true) : open()} onKeyDown={event => {
        if (event.key === "ArrowUp" || event.key === "ArrowDown") { event.preventDefault(); open(); }
      }}><Settings size={20} aria-hidden /></button>
    {position && createPortal(<div id={id} ref={menu} role="menu" aria-label="账户操作" className="chat-account-menu"
      style={position} onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget as Node) && event.relatedTarget !== trigger.current) close(); }}
      onKeyDown={event => {
        if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); close(true); return; }
        if (event.key === "Tab") { event.preventDefault(); close(true); return; }
        const items = Array.from(menu.current?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]') ?? []);
        const index = items.indexOf(document.activeElement as HTMLButtonElement);
        if (["ArrowDown", "ArrowUp", "Home", "End"].includes(event.key)) {
          event.preventDefault();
          const next = event.key === "Home" ? 0 : event.key === "End" ? items.length - 1 : (index + (event.key === "ArrowDown" ? 1 : -1) + items.length) % items.length;
          items[next]?.focus();
        }
      }}>
      {onAdmin && <button type="button" role="menuitem" onClick={() => { close(); onAdmin(); }}><LayoutDashboard size={18} aria-hidden />管理界面</button>}
      <button type="button" role="menuitem" onClick={() => { toggleTheme(); close(true); }}>
        {theme === "dark" ? <Sun size={18} aria-hidden /> : <Moon size={18} aria-hidden />}
        {theme === "dark" ? "切换浅色模式" : "切换深色模式"}
      </button>
      <button type="button" role="menuitem" onClick={() => { close(true); onLogout(); }}><LogOut size={18} aria-hidden />退出登录</button>
    </div>, document.body)}
  </>;
}
