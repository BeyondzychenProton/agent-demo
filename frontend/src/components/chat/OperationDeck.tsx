import { useEffect, useRef, useState } from "react";
import { apiFetch } from "@/auth/api";
import { useThreadView } from "@/readmodel/threadStore";
import "./operationDeck.css";

type Card = {
  operationId: string; replacesId?: string; version: number; seq: number; deadlineAt: number;
  decision: string; executionState: string; canDecide: boolean; reviewRequired: boolean;
  presentation: { operationName: string; impactText: string; fields: {key:string; label:string; displayValue:string}[];
    missingDetails:string[] };
};
const labels: Record<string,string> = {
  verifying:"核对登记中", waiting:"待审批", rechecking:"已批准，等待查房复核", ready:"已批准，等待执行", running:"已批准，执行中",
  succeeded:"执行成功", failed:"执行失败", unknown:"结果未知，请人工核实", expired:"已超时，未执行",
  rejected:"已拒绝，未执行", cancelled:"已取消", superseded:"已被替换"
};
function status(c: Card) {
  return labels[c.executionState] ?? labels[c.decision] ?? "待核实";
}
function recipients(card?:Card):string[] | undefined {
  const value=card?.presentation.fields.find(v=>v.key==="/recipients")?.displayValue;
  if (!value) return;
  try {
    const list=JSON.parse(value);
    if (Array.isArray(list) && list.every(v=>typeof v==="string")) return list;
  } catch { /* 保留服务端展示原文 */ }
}
function Detail({card,showImpact=true}:{card:Card;showImpact?:boolean}) {
  return <details><summary>核对完整内容</summary>
    {showImpact && <p>{card.presentation.impactText}</p>}
    {card.presentation.fields.map(field=><p key={field.key}><b>{field.label}</b>　{field.key==="/recipients" ? recipients(card)?.join("、") ?? field.displayValue : field.displayValue}</p>)}
    {card.presentation.missingDetails.map(reason=><p key={reason}>{reason}</p>)}
  </details>;
}

export function OperationDeck({thread}:{thread:string}) {
  const view=useThreadView(thread);
  const queue=view.status?.inputQueue;
  const [readRevision,setReadRevision]=useState(0);
  const [cards,setCards]=useState<Card[]>([]);
  const [selected,select]=useState("");
  const [collapsed,collapse]=useState(false);
  const [refresh,reload]=useState(0);
  const [now,tick]=useState(0);
  const [reviewed,review]=useState("");
  const [error,notice]=useState("");
  const [busy,lock]=useState<string[]>([]);
  const pending=useRef(new Map<string,string>());
  const path=encodeURIComponent(thread);
  useEffect(()=>{
    if (!queue?.operations) return;
    const abort=new AbortController();
    let timer=0;
    async function read() {
      try {
        const list:Card[]=[];
        let rev:number|undefined;
        let server=0;
        for (;;) {
          const after=list[list.length-1]?.seq ?? 0;
          const response=await apiFetch(`/api/v2/threads/${path}/interactions?kind=operation&after=${after}&limit=50`,{signal:abort.signal});
          if (!response.ok) throw Error();
          const page=await response.json();
          if (rev!==undefined && rev!==page.interactionRevision) throw Error();
          rev=page.interactionRevision;
          server=page.serverNow;
          list.push(...page.items);
          if (page.items.length<50) break;
        }
        if (abort.signal.aborted) return;
        setReadRevision(rev??0);
        setCards(list);
        const start=performance.now();
        tick(server);
        window.clearInterval(timer);
        if (list.some(c=>c.decision==="pending"))
          timer=window.setInterval(()=>tick(server+performance.now()-start),500);
        notice("");
      } catch {
        if (!abort.signal.aborted) notice("暂时无法核对审批，请刷新");
      }
    }
    void read();
    return ()=>{abort.abort();window.clearInterval(timer);};
  },[path,queue?.operations,queue?.interactionRevision,view.inputRevision,refresh]);

  const open=cards.filter(c=>c.decision==="pending");
  const history=cards.filter(c=>c.decision!=="pending");
  const index=Math.max(0,open.findIndex(c=>c.operationId===selected));
  const card=open[index];
  const seconds=card?Math.max(0,Math.ceil((card.deadlineAt-now)/1000)):0;
  const key=card && card.operationId+"-"+card.version;
  const original=card?.replacesId ? cards.find(c=>c.operationId===card.replacesId) : undefined;
  const people=recipients(card);
  const before=recipients(original);
  const needsRefresh=!!error || cards.some(c=>["ready","verifying","running"].includes(c.executionState)
    || (c.decision==="pending" && c.deadlineAt<=now));
  useEffect(()=>{
    if (!queue?.operations || !needsRefresh) return;
    const id=window.setTimeout(()=>reload(n=>n+1),1500);
    return ()=>window.clearTimeout(id);
  },[queue?.operations,needsRefresh,cards,refresh]);
  async function answer(decision:string) {
    if (busy.includes(key)) return;
    const token=key+decision;
    const decisionId=pending.current.get(token) ?? crypto.randomUUID();
    pending.current.set(token,decisionId);
    lock(ids=>[...ids,key]);
    try {
      const r=await apiFetch(`/api/threads/${path}/interactions/${card.operationId}/answer`,{
        method:"POST",headers:{"Content-Type":"application/json"},signal:AbortSignal.timeout(15000),
        body:JSON.stringify({decisionId,decision,expectedVersion:card.version,reviewed:reviewed===key})
      });
      if (!r.ok && r.status!==409) throw Error();
      if (r.ok) select(open[(index+1)%open.length].operationId);
    } catch { notice("决定结果待核对"); }
    finally { lock(ids=>ids.filter(k=>k!==key)); reload(n=>n+1); }
  }
  if (!queue?.operations || (!cards.length && !error)) return null;
  const syncing=!!view.inputs?.some(i=>i.phase==="sending" || i.phase==="uncertain")
    || readRevision<Math.max(view.inputRevision??0,queue?.interactionRevision??0);
  const disabled=!!error || !seconds || busy.includes(key) || card?.executionState!=="waiting";
  return <section className="operation-deck" aria-label="独立审批">
    {error && <p role="alert">{error}</p>}
    {card && <article key={key} data-version={card.version}>
      <header>
        <button aria-label="上一项审批" disabled={open.length<2} onClick={()=>select(open[(index+open.length-1)%open.length].operationId)}>‹</button>
        <span>{index+1}/{open.length}</span>
        <button aria-label="下一项审批" disabled={open.length<2} onClick={()=>select(open[(index+1)%open.length].operationId)}>›</button>
        <strong>P{card.seq} · {card.presentation.operationName}</strong>
        <time>{Math.floor(seconds/60)}:{String(seconds%60).padStart(2,"0")}</time>
        <button onClick={()=>collapse(!collapsed)}>{collapsed?"展开":"收起"}</button>
      </header>
      {!collapsed && <>
        <p>{status(card)} · {people
          ? <>{before && before.length!==people.length && <>{before.length} 人 → </>}{people.length} 人 · {card.presentation.fields.find(v=>v.key==="/content")?.displayValue.slice(0,100)}</>
          : card.presentation.fields.map(v=>v.displayValue).join(" · ").slice(0,100)}</p>
        {card.replacesId && <details><summary>查看变更前的内容</summary>
          {original?.presentation.fields.map(v=><p key={v.key}>{v.label}　{v.displayValue}</p>)}
        </details>}
        {card.presentation.impactText && <p>{card.presentation.impactText}</p>}
        <Detail card={card} showImpact={false}/>
        {card.reviewRequired && <label><input type="checkbox" disabled={syncing || disabled || !card.canDecide} checked={reviewed===key} onChange={e=>review(e.target.checked?key:"")}/> 已核对新消息，仍按此内容执行</label>}
        <footer><button disabled={disabled} onClick={()=>void answer("rejected")}>拒绝</button>
          <button disabled={disabled || syncing || !card.canDecide || (card.reviewRequired && reviewed!==key)} onClick={()=>void answer("approved")}>
            {busy.includes(key)?"提交中":"同意"}</button></footer>
      </>}
    </article>}
    {!!history.length && <details><summary>审批记录 · {status(history[history.length-1])}</summary>
      {history.slice().reverse().map(c=><div key={c.operationId}>P{c.seq} · {c.presentation.operationName} · {status(c)}<Detail card={c}/></div>)}
    </details>}
  </section>;
}
