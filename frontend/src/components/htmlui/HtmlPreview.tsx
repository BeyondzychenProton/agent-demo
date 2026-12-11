import { useEffect, useRef, useState } from "react";
import { previewMessage, previewSlot, previewTheme, releasePreviewSlot } from "./previewRuntime";

/** 固定受控外壳接收正文，宿主只接收尺寸和就绪，无业务事件桥。 */
export function HtmlPreview({ html, title }: { html: string; title: string }) {
  const container = useRef<HTMLSpanElement>(null), frame = useRef<HTMLIFrameElement>(null);
  const [visible, setVisible] = useState(false), [slot, setSlot] = useState(false);
  const [height, setHeight] = useState(280), [failed, setFailed] = useState(false);
  const token = useRef(crypto.randomUUID());
  const owner = useRef({});
  const active = visible && slot && !failed;
  useEffect(() => {
    if (!container.current) return;
    const observer = new IntersectionObserver(entries => setVisible(entries[0]?.isIntersecting === true));
    observer.observe(container.current); return () => observer.disconnect();
  }, []);
  useEffect(() => {
    if (!visible || failed) { setSlot(false); return; }
    const notify = () => setSlot(previewSlot(owner.current, notify));
    setSlot(previewSlot(owner.current, notify));
    return () => releasePreviewSlot(owner.current, notify);
  }, [visible, failed]);
  useEffect(() => {
    if (!active) return;
    let last = 0, ready = false;
    const timer = setTimeout(() => { if (!ready) setFailed(true); }, 10000);
    const listener = (event: MessageEvent) => {
      const message = previewMessage(event, frame.current?.contentWindow ?? null, token.current);
      if (!message) return;
      if (message.type === "ready") { ready = true; clearTimeout(timer); }
      if (message.type === "size" && performance.now() - last >= 100) { last = performance.now(); setHeight(old => Math.abs(old - message.height) >= 4 ? message.height : old); }
    };
    const theme = () => frame.current?.contentWindow?.postMessage({ type: "theme", token: token.current, theme: previewTheme(document.documentElement) }, "*");
    window.addEventListener("message", listener);
    const observer = new MutationObserver(theme); observer.observe(document.documentElement, { attributes: true, attributeFilter: ["class", "style", "data-theme"] });
    return () => { clearTimeout(timer); observer.disconnect(); window.removeEventListener("message", listener); };
  }, [active]);
  return <span ref={container} className="block">
    <span className="block text-xs text-muted-foreground">AI生成·本地交互；离屏或刷新会重置交互状态。</span>
    {failed ? <span role="status">可视化运行失败，请参考文字说明。</span> : active ? <iframe ref={frame} title={title} src="/api/chat/html-preview" sandbox="allow-scripts" referrerPolicy="no-referrer"
      allow="camera 'none'; microphone 'none'; geolocation 'none'; clipboard-read 'none'; clipboard-write 'none'; fullscreen 'none'"
      style={{ width: "100%", height, border: 0 }} onError={() => setFailed(true)} onLoad={() => {
        frame.current?.contentWindow?.postMessage({ type: "init", token: token.current, html, theme: previewTheme(document.documentElement) }, "*");
      }} /> : <span className="block" style={{ minHeight: 120 }}>可视化在可见区域按需加载（同时最多2件）。</span>}
  </span>;
}
