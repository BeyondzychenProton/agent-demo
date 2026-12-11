import { ARTIFACT_ID } from "./artifactDirective";

export interface ArtifactBody { artifactId: string; title: string; summary: string; html: string; bytes: number; sha256: string }
const pending = new Map<string, { controller: AbortController; promise: Promise<ArtifactBody>; users: number; threadId: string }>();
/** 只共享正在进行的授权读取，不把正文放进持久缓存。 */
export function acquireArtifact(userId: string, threadId: string, id: string) {
  if (!userId || !threadId || !ARTIFACT_ID.test(id)) throw new Error("可视化暂不可用");
  const key = JSON.stringify([userId, threadId, id]);
  let read = pending.get(key);
  if (!read) {
    const controller = new AbortController();
    const promise = fetch(`/api/sessions/${encodeURIComponent(threadId)}/html-artifacts/${id}`, { credentials: "include", cache: "no-store", signal: controller.signal })
      .then(async response => {
        if (!response.ok) throw new Error("可视化暂不可用");
        const body = await response.json() as ArtifactBody;
        if (body.artifactId !== id || typeof body.html !== "string" || new TextEncoder().encode(body.html).length > 262144
          || typeof body.title !== "string" || typeof body.summary !== "string" || !/^[0-9a-f]{64}$/.test(body.sha256)) throw new Error("可视化暂不可用");
        return body;
      });
    read = { controller, promise, users: 0, threadId }; pending.set(key, read);
  }
  read.users++;
  const shared = read;
  let released = false;
  return { promise: shared.promise, release() {
    if (released) return; released = true;
    if (--shared.users === 0) { shared.controller.abort(); if (pending.get(key) === shared) pending.delete(key); }
  } };
}
export function clearArtifactReads(threadId?: string) {
  for (const [key, read] of pending) if (!threadId || read.threadId === threadId) { read.controller.abort(); pending.delete(key); }
}
