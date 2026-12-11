import { useEffect, useState } from "react";

export interface ThreadTitleUpdate { id: string; name: string; titleRevision?: number }
const eventName = "thread-title-changed";

export function publishThreadTitle(update: ThreadTitleUpdate) {
  if (typeof update.id !== "string" || typeof update.name !== "string" || !update.name.trim()) return;
  window.dispatchEvent(new CustomEvent<ThreadTitleUpdate>(eventName, { detail: update }));
}

/** 页面和侧栏共享同一事件，各自合并已加载窗口，不触发目录请求。 */
export function useThreadTitles<T extends { id: string; name?: string | null }>(threads: T[]): T[] {
  const [titles, setTitles] = useState<Record<string, ThreadTitleUpdate>>({});
  useEffect(() => {
    const changed = (event: Event) => {
      const update = (event as CustomEvent<ThreadTitleUpdate>).detail;
      setTitles(current => {
        const previous = current[update.id];
        if (previous && (previous.titleRevision ?? 0) > (update.titleRevision ?? 0)) return current;
        if (previous?.name === update.name && previous.titleRevision === update.titleRevision) return current;
        return { ...current, [update.id]: update };
      });
    };
    window.addEventListener(eventName, changed);
    return () => window.removeEventListener(eventName, changed);
  }, []);
  return threads.map(thread => titles[thread.id] !== undefined && thread.name !== titles[thread.id]?.name
    ? { ...thread, name: titles[thread.id]!.name } : thread);
}
