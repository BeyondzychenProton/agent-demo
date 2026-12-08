const prefix = "session-chat.openui.";
export function draftKey(userId: string, threadId: string, messageId: string, blockId: number) {
  return prefix + [userId, threadId, messageId, "original", blockId].map(encodeURIComponent).join(":");
}
export interface UiDraft { source: string; state: Record<string, unknown>; submitted?: boolean }
const memory = new Map<string, UiDraft>();
const ttl = 24 * 3600_000;
// Explicit host policy for ordinary planning fields in the shipped examples. Others stay in memory.
const persistentFields = new Set(["subject", "keyword", "floor", "durationMinutes", "includeOrganizer"]);
function digest(source: string) {
  let h = 2166136261;
  for (let i = 0; i < source.length; i++) h = Math.imul(h ^ source.charCodeAt(i), 16777619);
  return `${source.length}:${h >>> 0}`;
}
function cleanState(state: unknown, persistent: boolean): Record<string, unknown> {
  let count = 0;
  const clean = (value: unknown, key: string, depth: number): unknown => {
    if (++count > 200 || depth > 4 || key.startsWith("$") || ["__proto__", "prototype", "constructor"].includes(key)) return undefined;
    if (typeof value === "string") return (!persistent || persistentFields.has(key)) && value.length <= 8000
      && (!persistent || !/1[3-9]\d{9}|bearer\s|password|token|secret|api[_-]?key/i.test(value)) ? value : undefined;
    if (typeof value === "boolean" || typeof value === "number" && Number.isFinite(value)) return !persistent || persistentFields.has(key) ? value : undefined;
    if (!value || typeof value !== "object" || Array.isArray(value)) return undefined;
    // Official form fields use {value, componentType}; preserve the wrapper, never a result or source.
    if (Object.prototype.hasOwnProperty.call(value, "value")) {
      const field = value as { value: unknown; componentType?: string };
      const next = clean(field.value, key, depth + 1);
      return next === undefined ? undefined : { value: next, ...(typeof field.componentType === "string" ? { componentType: field.componentType } : {}) };
    }
    return Object.fromEntries(Object.entries(value).map(([name, child]) => [name, clean(child, name, depth + 1)])
      .filter(([, child]) => child !== undefined));
  };
  if (!state || typeof state !== "object" || Array.isArray(state)) return {};
  const result = Object.fromEntries(Object.entries(state).filter(([key]) => !key.startsWith("$"))
    .map(([key, value]) => [key, clean(value, key, 0)]).filter(([, value]) => value !== undefined));
  return new TextEncoder().encode(JSON.stringify(result)).length <= 32768 ? result : {};
}
export function readDraft(key: string, source: string): UiDraft {
  const saved = memory.get(key);
  if (saved && source.trimEnd().startsWith(saved.source.trimEnd())) return { ...saved, state: cleanState(saved.state, false) };
  try {
    const raw = sessionStorage.getItem(key);
    if (raw && raw.length <= 32768) {
      const value = JSON.parse(raw);
      if (value.format === 2 && value.expires > Date.now() && value.sourceHash === digest(source)) {
        const restored = { source, state: cleanState(value.state, true), submitted: value.submitted === true };
        memory.set(key, restored); return restored;
      }
    }
    sessionStorage.removeItem(key); // Old full-source format and untrusted/expired values are discarded.
  } catch { /* Optional storage cannot affect authentication or HTTP receipts. */ }
  return { source, state: {} };
}
export function writeDraft(key: string, value: UiDraft) {
  const bounded = { ...value, state: cleanState(value.state, false) };
  memory.set(key, bounded);
  if (memory.size > 80) { const oldest = memory.keys().next().value; if (oldest) memory.delete(oldest); }
  try {
    const record = JSON.stringify({ format: 2, sourceHash: digest(value.source), expires: Date.now() + ttl,
      state: cleanState(value.state, true), submitted: value.submitted === true });
    if (new TextEncoder().encode(record).length > 32768) return;
    const keys = Object.keys(sessionStorage).filter(k => k.startsWith(prefix) && k !== key);
    let total = new TextEncoder().encode(record).length, kept = 0;
    for (const k of keys.reverse()) {
      const raw = sessionStorage.getItem(k) ?? "";
      let expired = true; try { expired = JSON.parse(raw).expires <= Date.now(); } catch { /* invalid */ }
      if (expired || ++kept >= 40 || (total += new TextEncoder().encode(raw).length) > 1_048_576) sessionStorage.removeItem(k);
    }
    sessionStorage.setItem(key, record);
  } catch { /* Memory remains available across virtual-row unmounts. */ }
}
export function clearUiDrafts() {
  memory.clear();
  try { for (const key of Object.keys(sessionStorage)) if (key.startsWith(prefix)) sessionStorage.removeItem(key); } catch { /* storage unavailable */ }
}
