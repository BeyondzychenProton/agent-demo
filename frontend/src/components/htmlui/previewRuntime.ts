/** 只允许已持有的 frame window 发出有限尺寸/就绪事件。token用于实例关联，不是授权。 */
export function previewMessage(event: Pick<MessageEvent, "source" | "data">, source: Window | null, token: string): { type: "ready" } | { type: "size"; height: number } | undefined {
  if (!source || event.source !== source || !event.data || event.data.token !== token) return;
  if (event.data.type === "ready") return { type: "ready" };
  if (event.data.type === "size" && typeof event.data.height === "number" && Number.isFinite(event.data.height)) return { type: "size", height: Math.max(120, Math.min(1200, Math.round(event.data.height))) };
}
export const THEME_KEYS = ["--foreground", "--muted-foreground", "--accent", "--border", "--card"] as const;
export function previewTheme(element: Element): Record<string, string> {
  const style = getComputedStyle(element);
  return Object.fromEntries(THEME_KEYS.map(key => [key, style.getPropertyValue(key).trim().slice(0, 200)]));
}

const slots = new Set<object>();
const waiting = new Set<() => void>();
export function previewSlot(owner: object, changed: () => void): boolean {
  waiting.add(changed);
  if (slots.has(owner)) return true;
  if (slots.size >= 2) return false;
  slots.add(owner); return true;
}
export function releasePreviewSlot(owner: object, changed: () => void) {
  waiting.delete(changed);
  if (slots.delete(owner)) for (const notify of waiting) notify();
}
