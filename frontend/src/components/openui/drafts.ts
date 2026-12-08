const prefix = "session-chat.openui.";
export function draftKey(userId: string, threadId: string, messageId: string, blockId: number) {
  return prefix + [userId, threadId, messageId, "original", blockId].map(encodeURIComponent).join(":");
}
export interface UiDraft { source: string; state: Record<string, unknown>; submitted?: boolean }
const memory = new Map<string, UiDraft>();
export function readDraft(key: string, source: string): UiDraft {
  let saved = memory.get(key);
  if (!saved) { try { saved = JSON.parse(sessionStorage.getItem(key) ?? "null") ?? undefined; } catch { /* storage unavailable */ } }
  // 只允许追加更新复用草稿；正文替换不能继承旧表单值。
  if (saved && typeof saved.source === "string" && saved.state && typeof saved.state === "object"
      && source.trimEnd().startsWith(saved.source.trimEnd())) { memory.set(key, saved); return saved; }
  const fresh: UiDraft = { source, state: {} }; writeDraft(key, fresh); return fresh;
}
export function writeDraft(key: string, value: UiDraft) {
  memory.set(key, value);
  if (memory.size > 80) { const oldest = memory.keys().next().value; if (oldest) memory.delete(oldest); }
  try { sessionStorage.setItem(key, JSON.stringify(value)); } catch { /* 内存仍可跨虚拟行卸载恢复。 */ }
}
export function clearUiDrafts() {
  memory.clear();
  try { for (const key of Object.keys(sessionStorage)) if (key.startsWith(prefix)) sessionStorage.removeItem(key); } catch { /* storage unavailable */ }
}
