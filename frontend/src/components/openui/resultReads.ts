import type { ToolResultSource } from "./toolResults";

type Group = { thread: string; expires: number; calls: Set<string>; cache: Map<string, Promise<ToolResultSource>>;
  controllers: Set<AbortController>; running: number; queue: (() => void)[]; bytes: number; disposed: boolean };
const groups = new Map<string, Group>();
export function resultGroupKey(user: string, thread: string, answer: string, version: number, displayVersion = "original") {
  return JSON.stringify([user, thread, answer, version, displayVersion]);
}
function group(key: string, thread: string): Group {
  for (const [id, value] of groups) if (value.expires <= Date.now()) { dispose(value); groups.delete(id); }
  const prior = groups.get(key);
  if (prior && prior.expires > Date.now() && !prior.disposed) return prior;
  if (prior) dispose(prior);
  if (groups.size >= 16) clearResultReads();
  const value: Group = { thread, expires: Date.now() + 300_000, calls: new Set(), cache: new Map(), controllers: new Set(), running: 0, queue: [], bytes: 0, disposed: false };
  groups.set(key, value); return value;
}
export function reserveResult(key: string, thread: string, call: string): boolean {
  const g = group(key, thread);
  if (!g.calls.has(call) && g.calls.size >= 4) return false;
  g.calls.add(call); return true;
}
export function readResult(key: string, thread: string, call: string, fetcher: (signal: AbortSignal) => Promise<Response>): Promise<ToolResultSource> {
  if (!reserveResult(key, thread, call)) return Promise.reject(new Error("结果引用数量超限，请查看原工具记录"));
  const g = group(key, thread), prior = g.cache.get(call);
  if (prior) return prior;
  const task = new Promise<ToolResultSource>((resolve, reject) => {
    const run = async () => {
      if (g.disposed) { reject(new Error("cancelled")); return; }
      g.running++;
      const controller = new AbortController(); g.controllers.add(controller);
      let bytes = 0, cached = false;
      let reader: ReadableStreamDefaultReader<Uint8Array> | undefined;
      const abort = () => { void reader?.cancel().catch(() => {}); };
      controller.signal.addEventListener("abort", abort);
      try {
        const response = await fetcher(controller.signal);
        if (!response.ok || !response.body) throw new Error("来源不可用");
        reader = response.body.getReader();
        const decoder = new TextDecoder(); let text = "";
        if (g.disposed) throw new Error("cancelled");
        while (true) {
          const { done, value } = await reader.read(); if (done) break;
          if (g.disposed) throw new Error("cancelled");
          // Reserve each chunk synchronously across all groups, including in-flight reads.
          if ([...groups.values()].reduce((n, value) => n + value.bytes, 0) + value.byteLength > 2_097_152) throw new Error("结果过大");
          bytes += value.byteLength; g.bytes += value.byteLength;
          text += decoder.decode(value, { stream: true });
        }
        text += decoder.decode();
        if (g.disposed) throw new Error("cancelled");
        const result = JSON.parse(text); cached = true; resolve(result);
      } catch (error) { reject(error); }
      finally {
        if (!cached) { if (!g.disposed) g.bytes -= bytes; abort(); }
        controller.signal.removeEventListener("abort", abort);
        reader?.releaseLock(); g.controllers.delete(controller); g.running--; g.queue.shift()?.();
      }
    };
    if (g.running < 2) void run(); else g.queue.push(() => void run());
  });
  g.cache.set(call, task); return task;
}
function dispose(g: Group) { g.disposed = true; g.bytes = 0; g.controllers.forEach(c => c.abort()); g.queue.splice(0).forEach(run => run()); }
export function clearResultReads(thread?: string, groupKey?: string) {
  for (const [key, g] of groups) if ((!thread || thread === g.thread) && (!groupKey || key === groupKey)) { dispose(g); groups.delete(key); }
}
