import type { ToolResultSource } from "./toolResults";

type Group = { thread: string; expires: number; calls: Set<string>; cache: Map<string, Promise<ToolResultSource>>;
  controllers: Set<AbortController>; running: number; queue: (() => void)[]; bytes: number; disposed: boolean };
const groups = new Map<string, Group>();
function group(key: string, thread: string): Group {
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
      try {
        const response = await fetcher(controller.signal);
        if (!response.ok || !response.body) throw new Error("来源不可用");
        const reader = response.body.getReader(), decoder = new TextDecoder(); let bytes = 0, text = "";
        while (true) {
          const { done, value } = await reader.read(); if (done) break;
          bytes += value.byteLength;
          if (bytes > 2_097_152 || [...groups.values()].reduce((n, value) => n + value.bytes, 0) + bytes > 2_097_152) { await reader.cancel(); throw new Error("结果过大"); }
          text += decoder.decode(value, { stream: true });
        }
        text += decoder.decode();
        if (g.disposed) throw new Error("cancelled");
        g.bytes += bytes; resolve(JSON.parse(text));
      } catch (error) { reject(error); }
      finally { g.controllers.delete(controller); g.running--; g.queue.shift()?.(); }
    };
    if (g.running < 2) void run(); else g.queue.push(() => void run());
  });
  g.cache.set(call, task); return task;
}
function dispose(g: Group) { g.disposed = true; g.controllers.forEach(c => c.abort()); g.queue.splice(0).forEach(run => run()); }
export function clearResultReads(thread?: string) {
  for (const [key, g] of groups) if (!thread || thread === g.thread) { dispose(g); groups.delete(key); }
}
