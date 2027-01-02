const prefix = "session-chat.openui.";
export function draftKey(userId: string, threadId: string, messageId: string, blockId: number) {
  return prefix + [userId, threadId, messageId, "original", blockId].map(encodeURIComponent).join(":");
}
export interface UiDraft { source: string; state: Record<string, unknown>; submitted?: boolean }
const memory = new Map<string, { draft: UiDraft; expires: number }>();
const ttl = 24 * 3600_000;
function expireMemory() {
  for (const [key, value] of memory) if (value.expires <= Date.now()) memory.delete(key);
}
// No trusted host field contract exists: all model-defined field values stay in memory.
function digest(source: string) {
  let h = 2166136261;
  for (let i = 0; i < source.length; i++) h = Math.imul(h ^ source.charCodeAt(i), 16777619);
  return `${source.length}:${h >>> 0}`;
}
function cleanState(state: unknown): Record<string, unknown> {
  let count = 0;
  const clean = (value: unknown, key: string, depth: number): unknown => {
    if (++count > 200 || depth > 4 || key.startsWith("$") || ["__proto__", "prototype", "constructor"].includes(key)) return undefined;
    if (typeof value === "string") return value.length <= 8000 ? value : undefined;
    if (typeof value === "boolean" || typeof value === "number" && Number.isFinite(value)) return value;
    if (value instanceof Date) {
      if (Object.getPrototypeOf(value) !== Date.prototype || Object.keys(value).length) return undefined;
      const time = Date.prototype.getTime.call(value);
      return Number.isFinite(time) ? new Date(time) : undefined;
    }
    if (Array.isArray(value)) {
      if (value.length > 1000) return undefined;
      const entries = value.map(child => typeof child === "string" || typeof child === "number" || typeof child === "boolean"
        ? clean(child, key, depth + 1) : undefined);
      return entries.some(child => child === undefined) ? undefined : entries;
    }
    if (!value || typeof value !== "object") return undefined;
    // Official form fields use {value, componentType}; preserve the wrapper, never a result or source.
    if (Object.prototype.hasOwnProperty.call(value, "value")) {
      const field = value as { value: unknown; componentType?: string };
      const next = clean(field.value, key, depth + 1);
      // useStateField stores an own componentType key even when its value is undefined.
      // Keep that envelope in memory so a remounted field still submits its value, not its wrapper.
      return next === undefined ? undefined : { value: next, ...(Object.prototype.hasOwnProperty.call(value, "componentType")
        ? { componentType: typeof field.componentType === "string" ? field.componentType : undefined } : {}) };
    }
    return Object.fromEntries(Object.entries(value).map(([name, child]) => [name, clean(child, name, depth + 1)])
      .filter(([, child]) => child !== undefined));
  };
  if (!state || typeof state !== "object" || Array.isArray(state)) return {};
  const result = Object.fromEntries(Object.entries(state).filter(([key]) => !key.startsWith("$"))
    .map(([key, value]) => [key, clean(value, key, 0)]).filter(([, value]) => value !== undefined));
  return new TextEncoder().encode(JSON.stringify(result)).length <= 32768 ? result : {};
}
// Strip legacy state across this namespace, including drafts not currently mounted.
// Only identity/expiry/submission metadata survives; it is not an HTTP receipt.
function sanitizeStoredDrafts() {
  for (const key of Object.keys(sessionStorage)) {
    if (!key.startsWith(prefix)) continue;
    try {
      const raw = sessionStorage.getItem(key) ?? "";
      const v = raw.length <= 32768 ? JSON.parse(raw) : null;
      if (!v || ![2, 3].includes(v.format) || !Number.isFinite(v.expires) || v.expires <= Date.now()
        || typeof v.sourceHash !== "string" || !/^\d{1,10}:\d{1,10}$/.test(v.sourceHash)) { sessionStorage.removeItem(key); continue; }
      const safe = JSON.stringify({ format: 3, sourceHash: v.sourceHash, expires: v.expires, submitted: v.submitted === true });
      if (raw !== safe) sessionStorage.setItem(key, safe);
    } catch { sessionStorage.removeItem(key); }
  }
}
export function readDraft(key: string, source: string): UiDraft {
  if (!key.startsWith(prefix)) return { source, state: {} };
  expireMemory();
  try { sanitizeStoredDrafts(); } catch { /* optional storage */ }
  const saved = memory.get(key);
  if (saved && source.trimEnd().startsWith(saved.draft.source.trimEnd())) return { ...saved.draft, state: cleanState(saved.draft.state) };
  try {
    const raw = sessionStorage.getItem(key);
    if (raw && raw.length <= 32768) {
      const value = JSON.parse(raw);
      if (value.format === 3 && value.expires > Date.now() && value.sourceHash === digest(source)) {
        const restored = { source, state: {}, submitted: value.submitted === true };
        memory.set(key, { draft: restored, expires: value.expires }); return restored;
      }
    }
    sessionStorage.removeItem(key);
  } catch { /* Optional storage cannot affect authentication or HTTP receipts. */ }
  return { source, state: {} };
}
export function writeDraft(key: string, value: UiDraft) {
  if (!key.startsWith(prefix)) return;
  expireMemory();
  const expires = Date.now() + ttl;
  memory.set(key, { draft: { ...value, state: cleanState(value.state) }, expires });
  if (memory.size > 80) { const oldest = memory.keys().next().value; if (oldest) memory.delete(oldest); }
  try {
    sanitizeStoredDrafts();
    const record = JSON.stringify({ format: 3, sourceHash: digest(value.source), expires, submitted: value.submitted === true });
    const keys = Object.keys(sessionStorage).filter(k => k.startsWith(prefix) && k !== key);
    let total = new TextEncoder().encode(record).length, kept = 0;
    for (const k of keys.reverse()) {
      const raw = sessionStorage.getItem(k) ?? "";
      if (++kept >= 40 || (total += new TextEncoder().encode(raw).length) > 1_048_576) sessionStorage.removeItem(k);
    }
    sessionStorage.setItem(key, record);
  } catch { /* Memory remains available across virtual-row unmounts. */ }
}
// 新卡不读旧 sessionStorage 标志。待核对请求跨虚拟窗口保留，避免重建后再次发送。
export const pendingCards = new Map<string,string>();
const cardDrafts = new Map<string,unknown>();
export function saveCardDraft(key:string,value:unknown) {
  if (value===undefined) cardDrafts.delete(key);
  else cardDrafts.set(key,structuredClone(value));
}
export function cardDraft(key:string) { return structuredClone(cardDrafts.get(key)); }
export function clearUiDrafts() {
  cardDrafts.clear();
  pendingCards.clear();
  memory.clear();
  try { for (const key of Object.keys(sessionStorage)) if (key.startsWith(prefix)) sessionStorage.removeItem(key); } catch { /* storage unavailable */ }
}
