import { useThreads, type Thread } from "@copilotkit/react-core/v2";
import { useEffect, useMemo, useState } from "react";
import { apiFetch } from "@/auth/api";
import { THREAD_AGENT_ID } from "@/copilot/constants";
import { onThreadAccepted } from "./threadStore";
import { useThreadTitles } from "./threadTitles";

interface ThreadChange {
  activity?: { preview: string; time: string };
  pinned?: boolean;
  removed?: boolean;
}

/** 分页仍由 CopilotKit 管理。只叠加已确认的本地变化，晚到的分页按 ID 合并。 */
export function useThreadCatalog(h5 = false) {
  const list = useThreads({ agentId: THREAD_AGENT_ID, limit: 20 });
  const [changes, setChanges] = useState(new Map<string, ThreadChange>());
  const [pins, setPins] = useState(new Set<string>());
  const [pinError, setPinError] = useState("");

  useEffect(() => onThreadAccepted((id, preview, acceptedAt) => {
    // 旧回执没有接收时间时保留原有的临时排序行为。
    const time = new Date(acceptedAt && acceptedAt > 0 ? acceptedAt : Date.now()).toISOString();
    setChanges(current => {
      const previous = current.get(id);
      if (previous?.activity && previous.activity.time >= time) return current;
      const activity = { time, preview: previous?.activity?.preview ?? preview };
      return new Map(current).set(id, { ...previous, activity });
    });
  }), []);

  // SDK 的 Thread 不保留 metadata。置顶集合只在进入工作台时读取，后续以 PATCH 成功结果为准。
  useEffect(() => {
    if (h5) return;
    const controller = new AbortController();
    async function loadPins() {
      const response = await apiFetch("/api/chat/sidebar", { signal: controller.signal });
      if (!response.ok) throw new Error("置顶状态读取失败");
      const value: { pinned: string[] } = await response.json();
      if (!controller.signal.aborted) setPins(new Set(value.pinned));
    }
    void loadPins().catch(() => {
      if (!controller.signal.aborted) setPinError("置顶状态读取失败，请刷新重试");
    });
    return () => controller.abort();
  }, [h5]);

  const rows = useMemo(() => {
    const byId = new Map(list.threads.map(thread => [thread.id, thread]));
    for (const [id, change] of changes) {
      if (change.removed) { byId.delete(id); continue; }
      if (!change.activity) continue;
      const { time, preview } = change.activity;
      const saved = byId.get(id);
      if (saved && Date.parse(saved.lastRunAt ?? saved.updatedAt) >= Date.parse(time)) continue;
      const row: Thread = saved ?? {
        id, name: preview, agentId: THREAD_AGENT_ID, archived: false, createdAt: time, updatedAt: time,
      };
      byId.set(id, { ...row, updatedAt: time, lastRunAt: time });
    }
    return [...byId.values()]
      .map(thread => ({ ...thread, pinned: changes.get(thread.id)?.pinned ?? pins.has(thread.id) }))
      .sort((a, b) => Number(b.pinned) - Number(a.pinned)
        || Date.parse(b.lastRunAt ?? b.updatedAt) - Date.parse(a.lastRunAt ?? a.updatedAt));
  }, [list.threads, changes, pins]);
  const threads = useThreadTitles(rows);

  return {
    ...list, threads, pinError,
    isLoading: list.isLoading && !threads.length,
    setPinned: (id: string, pinned: boolean) =>
      setChanges(current => new Map(current).set(id, { ...current.get(id), pinned })),
    removeThread: (id: string) => setChanges(current => new Map(current).set(id, { removed: true })),
  };
}

export type ThreadCatalog = ReturnType<typeof useThreadCatalog>;
