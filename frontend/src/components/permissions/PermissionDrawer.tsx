import { useEffect, useRef, type ReactNode } from "react";
import { X } from "lucide-react";
export function PermissionDrawer({
  title,
  subtitle,
  close,
  busy,
  children,
  footer,
}: {
  title: string;
  subtitle?: string;
  close: () => void;
  busy: boolean;
  children: ReactNode;
  footer: ReactNode;
}) {
  const panel = useRef<HTMLElement>(null);
  const closeRef = useRef(close);
  closeRef.current = close;
  const busyRef = useRef(busy);
  busyRef.current = busy;
  useEffect(() => {
    const previous = document.activeElement as HTMLElement | null;
    panel.current?.focus();
    const listener = (event: KeyboardEvent) => {
      if (event.key === "Escape" && !busyRef.current) closeRef.current();
      if (event.key === "Tab") {
        const elements = Array.from(
          panel.current?.querySelectorAll<HTMLElement>(
            'button:not(:disabled), input:not(:disabled), textarea:not(:disabled), select:not(:disabled), [tabindex="0"]',
          ) ?? [],
        ).filter((element) => element.getClientRects().length);
        const first = elements[0],
          last = elements[elements.length - 1];
        if (!first) {
          event.preventDefault();
          return;
        }
        if (
          event.shiftKey &&
          (document.activeElement === first ||
            document.activeElement === panel.current)
        ) {
          event.preventDefault();
          last.focus();
        } else if (
          !event.shiftKey &&
          (document.activeElement === last ||
            document.activeElement === panel.current)
        ) {
          event.preventDefault();
          first.focus();
        }
      }
    };
    document.addEventListener("keydown", listener);
    return () => {
      document.removeEventListener("keydown", listener);
      previous?.focus();
    };
  }, []);
  return (
    <div
      className="admin-overlay permission-overlay"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget && !busy) close();
      }}
    >
      <section
        ref={panel}
        tabIndex={-1}
        className="admin-drawer permission-drawer permission-v3-drawer"
        role="dialog"
        aria-modal="true"
        aria-label={title}
        aria-busy={busy}
      >
        <div className="admin-drawer-head">
          <div>
            <h2>{title}</h2>
            {subtitle && <p>{subtitle}</p>}
          </div>
          <button aria-label="关闭" disabled={busy} onClick={close}>
            <X size={18} />
          </button>
        </div>
        <div className="permission-drawer-body">{children}</div>
        <div className="permission-footer">{footer}</div>
      </section>
    </div>
  );
}
