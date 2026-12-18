import { useEffect, useRef, useState } from "react";
import { Paperclip, X } from "lucide-react";
import { AuthExpiredError, uploadForm } from "@/auth/api";

interface Draft {
  key: string; file: File; progress: number; id?: string; error?: string;
}
const limit = 10 * 1024 * 1024;

export function useChatAttachments(thread: string, enabled: boolean, formats = ["xlsx"]) {
  const [items, setItems] = useState<Draft[]>([]);
  const [error, setError] = useState("");
  const transfers = useRef(new Map<string, AbortController>());
  const clear = () => {
    for (const abort of transfers.current.values()) abort.abort();
    transfers.current.clear();
    setItems([]); setError("");
  };
  useEffect(() => {
    if (!enabled) clear();
    return () => { for (const abort of transfers.current.values()) abort.abort(); transfers.current.clear(); };
  }, [enabled, thread]);
  // 并行数和服务端上传闸门对齐。完成顺序不改变选择顺序。
  useEffect(() => {
    if (!enabled) return;
    // 收到回执后仍占用槽位，直到 React 提交对应终态。并发进度更新不能重复调度尚未提交的文件。
    for (const item of items) if (item.id || item.error) transfers.current.delete(item.key);
    for (const { key, file, id, error } of items) {
      if (transfers.current.size >= 2) break;
      if (id || error || transfers.current.has(key)) continue;
      const abort = new AbortController();
      transfers.current.set(key, abort);
      const patch = (fields: Partial<Draft>) => {
        if (transfers.current.get(key) === abort)
          setItems(prev => prev.map(item => item.key === key ? { ...item, ...fields } : item));
      };
      void uploadForm("/api/sessions/" + encodeURIComponent(thread) + "/files", file, abort.signal,
        progress => patch({ progress })).then(data => {
        const id = (data as { file_id?: string })?.file_id;
        if (!id || typeof id !== "string") throw new Error("上传回执不完整");
        patch({ id, progress: 100 });
      }).catch(error => {
        if (abort.signal.aborted) return;
        if (error instanceof AuthExpiredError) throw error;
        patch({ error: error.message || "上传失败" });
      });
    }
  }, [items, enabled, thread]);
  const accepts = (file: File) => formats.some(format => file.name.toLowerCase().endsWith("." + format));
  function select(files: File[]) {
    const bytes = [...items.map(item => item.file), ...files].reduce((sum, file) => sum + file.size, 0);
    if (items.length + files.length > 5) return setError("每条消息最多 5 份文件");
    if (files.some(file => !accepts(file) || !file.size || file.size > limit))
      return setError("请选择非空文件，每份不超过 10 MiB。支持 " + formats.join("、"));
    if (bytes > limit * 2) return setError("每条消息的文件合计不超过 20 MiB");
    setError("");
    setItems(prev => [...prev, ...files.map(file => ({ file, key: crypto.randomUUID(), progress: 0 }))]);
  }
  function remove(key: string) {
    transfers.current.get(key)?.abort(); transfers.current.delete(key);
    setItems(prev => prev.filter(item => item.key !== key)); setError("");
  }
  function retry(key: string) {
    setItems(prev => prev.map(item => item.key === key ? { ...item, error: undefined, progress: 0 } : item));
  }
  const invalid = items.some(item => !accepts(item.file));
  return { items, formats, error: invalid ? "文件格式已停用，请移除不支持的附件" : error,
    select, retry, remove, clear, blocked: invalid || items.some(item => !item.id),
    ids: items.flatMap(item => item.id ? [item.id] : []) };
}

export type Attachments = ReturnType<typeof useChatAttachments>;

export function FilePicker({ draft, disabled }: { draft: Attachments; disabled: boolean }) {
  const picker = useRef<HTMLInputElement>(null);
  const excel = draft.formats.length === 1 && draft.formats[0] === "xlsx";
  return <>
    <input hidden ref={picker} type="file" multiple accept={draft.formats.map(ext => "." + ext).join(",")} aria-label={excel ? "选择 Excel 文件" : "选择附件"}
      disabled={disabled} onChange={event => {
        draft.select(Array.from(event.target.files ?? [])); event.target.value = "";
      }} />
    <button type="button" className="flex items-center gap-1 rounded-xl px-2 py-1 text-xs text-muted-foreground hover:bg-accent"
      disabled={disabled} onClick={() => picker.current?.click()}><Paperclip size={16}/>{excel ? "添加 Excel" : "添加附件"}</button>
  </>;
}

export function FileDrafts({ draft }: { draft: Attachments }) {
  return <div className="grid min-w-0 gap-1 text-xs" aria-live="polite">
    {draft.items.map(({ key, file, id, progress, error }, i) =>
      <div key={key} className="flex min-w-0 items-center gap-2 rounded-xl bg-secondary px-2 py-2">
        <span className="min-w-0 flex-1 truncate" title={file.name}>{i + 1}. {file.name}</span>
        <span>{Math.ceil(file.size / 1024)} KiB</span>
        {error ? <button type="button" className="max-w-32 text-destructive underline" onClick={() => draft.retry(key)}>{error}，重试</button>
          : <span>{id ? "已上传" : progress === 100 ? "校验中" : progress + "%"}</span>}
        <button type="button" aria-label={"移除附件 " + (i + 1)} onClick={() => draft.remove(key)}><X size={15}/></button>
      </div>)}
    {!!draft.items.length && <p className="text-muted-foreground">发送后可在本对话继续使用，切换对话会清空未发送的附件。</p>}
    {draft.error && <p className="text-destructive">{draft.error}</p>}
  </div>;
}
