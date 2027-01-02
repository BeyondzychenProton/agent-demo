import { useEffect, useState } from "react";
import { apiFetch } from "@/auth/api";

interface Row { requestId: string; summary: string; canWithdraw: boolean; state: string }
interface Page { items: Row[]; total: number; nextCursor?: number; interactionRevision: number }

export function InputQueue({thread, revision}: {thread:string; revision:number}) {
  const [page,setPage] = useState<Page>();
  const [after,setAfter] = useState(0);
  const [refresh,setRefresh] = useState(0);
  const [error,setError] = useState("");
  const [busy,setBusy] = useState("");
  const id = encodeURIComponent(thread);
  useEffect(()=>{ setAfter(0); },[revision]);
  useEffect(()=>{
    const controller = new AbortController();
    async function read() {
      try {
        const response = await apiFetch(`/api/v2/threads/${id}/queue?after=${after}&limit=30`,{signal:controller.signal});
        if (!response.ok) throw new Error();
        const next: Page = await response.json();
        if (controller.signal.aborted || next.interactionRevision < revision) return;
        setPage(old => {
          if (old && old.interactionRevision > next.interactionRevision) return old;
          if (!after) return next;
          if (!old || old.interactionRevision !== next.interactionRevision) return old;
          const rows = new Map([...old.items,...next.items].map(row=>[row.requestId,row]));
          return {...next,items:[...rows.values()]};
        });
      } catch { if (!controller.signal.aborted) setError("队列读取失败"); }
    }
    void read();
    return ()=>controller.abort();
  },[id,revision,after,refresh]);
  async function withdraw(row:Row) {
    setBusy(row.requestId);
    try {
      const response = await apiFetch(`/api/sessions/${id}/inputs/${row.requestId}/withdraw`,{method:"POST",signal:AbortSignal.timeout(10000)});
      if (!response.ok) setError(response.status===409 ? "已开始处理，无法撤回" : "撤回未确认");
    } catch { setError("撤回未确认"); }
    finally { setBusy(""); setAfter(0); setRefresh(v=>v+1); }
  }
  if (!page?.items.length && !error) return null;
  return <div className="mb-2 rounded-xl bg-muted px-3 py-2 text-sm">
    {error && <button onClick={()=>{setError("");setAfter(0);setRefresh(v=>v+1);}}>{error} · 刷新</button>}
    {!!page?.items.length && <details>
      <summary className="cursor-pointer">{page.total ? `已排队 ${page.total} 条` : page.items.some(row=>row.state==="failed") ? "技能已失效，请重新选择" : "正在投递"}</summary>
      <div className="chat-queue-rows max-h-[20dvh] overflow-y-auto">
        {page.items.map(row=><div className="flex items-center gap-2 py-1" key={row.requestId}>
          <span className="min-w-0 flex-1 truncate">{row.summary}</span>
          {row.canWithdraw ? <button className="px-2 py-1 underline" disabled={!!busy} onClick={()=>void withdraw(row)}>撤回</button>
            : <span>{row.state==="failed" ? "技能已失效，请重新选择" : row.state==="dispatching" ? "投递中" : "核对中"}</span>}
        </div>)}
        {page.nextCursor && <button onClick={()=>setAfter(page.nextCursor!)}>查看更多</button>}
      </div>
    </details>}
  </div>;
}
