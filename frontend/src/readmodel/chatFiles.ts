import { useEffect, useRef, useState } from "react";
import { apiFetch, AuthExpiredError } from "@/auth/api";
import type { TranscriptRow } from "@/components/chat/groupTranscriptRows";

export interface Artifact {
  file_id: string; turn_id: string; name: string; size: number; expires_at: string;
}

/** 轮次不依赖近期命令窗口。中断时最后一个可见行也可以承载成品。 */
export function artifactRows(rows: TranscriptRow[], files: Artifact[]) {
  const last = new Map<string, number>();
  rows.forEach((row, index) => {
    if (row.kind === "pending") return;
    const turn = row.kind === "item" ? row.entry.item.turnId : row.turnId;
    if (turn) last.set(turn, index);
  });
  const result = new Map<number, Artifact[]>();
  for (const file of new Map(files.map(file => [file.file_id, file])).values()) {
    const index = last.get(file.turn_id);
    if (index !== undefined) result.set(index, [...(result.get(index) ?? []), file]);
  }
  return result;
}

export function useArtifacts(thread: string, enabled: boolean, version: string) {
  const [files, setFiles] = useState<Artifact[]>([]);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const retry = () => setAttempt(n => n + 1);
  const path = "/api/sessions/" + encodeURIComponent(thread) + "/files";
  const session = useRef<AbortController | undefined>(undefined);
  useEffect(() => {
    setFiles([]); setError("");
    if (!enabled) return;
    const abort = new AbortController();
    session.current = abort;
    return () => abort.abort();
  }, [path, enabled]);
  useEffect(() => {
    if (!enabled) return;
    const abort = new AbortController();
    let timer: ReturnType<typeof setTimeout>;
    void apiFetch(path, { cache: "no-store", signal: abort.signal }).then(async response => {
      if (!response.ok && ![403, 404].includes(response.status)) throw new Error();
      const list: Artifact[] = response.ok ? await response.json() : [];
      if (abort.signal.aborted) return;
      const now = Date.now();
      const next = Math.min(...list.map(file => Date.parse(file.expires_at)).filter(time => time > now));
      if (Number.isFinite(next)) timer = setTimeout(retry, Math.min(next - now + 50, 2147483647));
      setFiles(list); setError("");
    }).catch(error => {
      if (abort.signal.aborted) return;
      setFiles([]);
      if (error instanceof AuthExpiredError) throw error;
      setError("暂时无法读取文件列表");
    });
    return () => { abort.abort(); clearTimeout(timer); };
  }, [path, enabled, version, attempt]);

  async function download(file: Artifact) {
    const signal = session.current?.signal;
    if (!enabled || !signal || signal.aborted || !(Date.parse(file.expires_at) > Date.now())) return;
    try {
      const response = await apiFetch(path + "/" + encodeURIComponent(file.file_id), { signal, cache: "no-store" });
      if (!response.ok) {
        if (!signal.aborted && [403, 404, 410].includes(response.status))
          setFiles(current => current.filter(entry => entry.file_id !== file.file_id));
        throw new Error();
      }
      const blob = await response.blob();
      if (signal.aborted) return;
      const link = document.createElement("a");
      link.download = file.name; link.href = URL.createObjectURL(blob);
      try { link.click(); } finally { URL.revokeObjectURL(link.href); }
    } catch (error) {
      if (signal.aborted) return;
      if (error instanceof AuthExpiredError) throw error;
      setError("下载失败，请核对文件是否仍可用");
    }
  }
  return { files: enabled ? files : [], error: enabled ? error : "", retry, download };
}
