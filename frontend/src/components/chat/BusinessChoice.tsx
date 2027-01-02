import {createContext,useContext,useEffect,useRef,useState,type ReactNode} from "react";
import {apiFetch} from "@/auth/api";

export interface UiNode {
  node:string;start:number;digest:string;kind:string;fields:{name:string;label:string}[];actions:{id:string;label:string}[];
}
export interface Card {
  cardId:string; messageId:string; sourceVersion:string;
  schema:{ui?:{node:UiNode;original:string};question:string;options:{id:string;label:string;requiresInput:boolean}[]};
  requestId?:string; acceptedAt?:number; state?:string;
  answer?:{values?:Record<string,unknown>;label:string;otherText?:string};
}
interface Draft {option:string;text:string;request?:string; uncertain?:boolean}
const Drafts=createContext(new Map<string,Draft>());
export const Cards=createContext<{accepting?:boolean;items:Card[];failed:boolean;reload:()=>void}>({items:[],failed:false,reload:()=>{}});
const url=(thread:string)=>"/api/sessions/"+encodeURIComponent(thread)+"/cards";

export function ChoiceDrafts({children}:{children:ReactNode}) {
  const drafts=useRef(new Map<string,Draft>());
  return <Drafts.Provider value={drafts.current}>{children}</Drafts.Provider>;
}

export function ChoiceWindow({thread,messages,revision,children,accepting}:{
  thread:string;messages:string[];revision:number;children:ReactNode;accepting?:boolean
}) {
  const [attempt,setAttempt]=useState(0);
  const [data,setData]=useState<{thread:string;items:Card[];failed:boolean}>({thread,items:[],failed:false});
  const query=new URLSearchParams(messages.map(id=>["messages",id])).toString();
  useEffect(()=>{
    if (!query || revision<0) return;
    const controller=new AbortController();
    const signal=controller.signal;
    void (async()=>{
      try {
        const res=await apiFetch(url(thread)+"?"+query,{signal});
        if (!res.ok) throw Error();
        const page=await res.json();
        if (!signal.aborted && page.interactionRevision>=revision) setData({thread,items:page.items,failed:false});
      } catch {
        if (!signal.aborted) setData({thread,items:[],failed:true});
      }
    })();
    return ()=>controller.abort();
  },[thread,query,revision,attempt]);
  return <Cards.Provider value={{accepting,items:data.thread===thread?data.items:[],failed:data.failed,reload:()=>setAttempt(n=>n+1)}}>{children}</Cards.Provider>;
}

export function BusinessChoice({thread,message,text}:{thread:string;message:string;text:string}) {
  const {items,failed,reload}=useContext(Cards);
  const card=items.find(c=>c.messageId===message && text==="【业务选择】"+c.schema.question);
  if (!card) return <div><p>{text}</p><p className="text-sm text-muted-foreground">正在核对原卡，暂不可提交</p>
    <button type="button" onClick={reload}>{failed?"重试加载":"核对状态"}</button></div>;
  return <ChoiceForm key={card.cardId} thread={thread} card={card}/>;
}

function ChoiceForm({thread,card}:{thread:string;card:Card}) {
  const drafts=useContext(Drafts);
  const paused=useContext(Cards).accepting===false;
  const key=thread+"/"+card.cardId+"/"+card.sourceVersion;
  const [draft,setDraft]=useState<Draft>(()=>drafts.get(key)??{option:"",text:""});
  const [winner,setWinner]=useState<Card>();
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  const endpoint=url(thread)+"/"+encodeURIComponent(card.cardId);
  const submitted=!!(winner?.requestId || card.requestId);
  const selected=card.schema.options.find(o=>o.id===draft.option);
  function update(value:Draft) { drafts.set(key,value);setDraft(value);setError(""); }
  function accept(result:Card) { drafts.delete(key);setWinner(result);setError(""); }
  async function check() {
    setBusy(true);
    try {
      const res=await apiFetch(endpoint);
      if (!res.ok) throw Error();
      const value:Card=await res.json();
      if (value.requestId) accept(value);
      else if (!submitted) update({...draft,uncertain:false});
    } catch {setError("暂时无法核对，请稍后重试");}
    finally {setBusy(false);}
  }
  useEffect(()=>{if (card.requestId && !winner) void check();},[card.requestId]);
  async function submit() {
    if (paused || busy || submitted || drafts.get(key)?.uncertain) return;
    const request=draft.request??crypto.randomUUID();
    update({...draft,request,uncertain:true});
    setBusy(true);
    try {
      const res=await apiFetch(endpoint+"/responses",{method:"POST",headers:{"Content-Type":"application/json"},
        body:JSON.stringify({request_id:request,action_id:"choose",source_version:card.sourceVersion,
          values:{option_id:draft.option,...(selected?.requiresInput?{other_text:draft.text.trim()}:{})}})});
      if (res.status===400) {
        update({...draft,request:undefined});
        setError("请检查选项或补充内容，勿填写敏感信息");
        return;
      }
      if (!res.ok) throw Error();
      accept(await res.json());
    } catch {
      setError("正在核对提交结果");
      try {
        const response=await apiFetch(endpoint);
        if (!response.ok) throw Error();
        const found:Card=await response.json();
        if (found.requestId) accept(found);
        else {update({...draft,request});setError("未查到提交记录，请核对后重试");}
      } catch {setError("提交结果未知，请先核对原卡");}
    } finally {setBusy(false);}
  }
  const style="rounded-lg border border-current/20 px-3 py-2 text-left break-all disabled:opacity-60";
  return <section aria-label="业务选择" className="flex min-w-0 flex-col gap-2 rounded-xl border border-current/15 p-3 text-sm"
      onKeyDown={event=>event.stopPropagation()}>
    <strong className="break-words">{card.schema.question}</strong>
    {submitted ? <>
      <p role="status">已提交{(card.state??winner?.state)==="queued"?" · 已排队":""}</p>
      {winner?.answer?<p className="whitespace-pre-wrap break-all">{winner.answer.label} {winner.answer.otherText}</p>
        :<button type="button" disabled={busy} onClick={()=>void check()}>核对提交内容</button>}
    </>:<>
      {[...card.schema.options,{id:"__decline",label:"不采用这些方案"}].map(o=>
        <button type="button" key={o.id} aria-pressed={draft.option===o.id} disabled={busy || draft.uncertain}
          className={style+(draft.option===o.id?" bg-primary/10 text-primary":"")}
          onClick={()=>update({option:o.id,text:draft.text})}>{draft.option===o.id?"✓ ":""}{o.label}</button>)}
      {selected?.requiresInput && <textarea aria-label="补充内容" maxLength={1000} className={style+" bg-transparent"}
        placeholder="请补充普通业务信息，勿输入敏感信息" value={draft.text} disabled={busy || draft.uncertain}
        onChange={e=>update({option:draft.option,text:e.target.value})}/>}
      {draft.uncertain && !busy ? <button type="button" onClick={()=>void check()}>核对原卡</button> :
        <button type="button" className="rounded-lg bg-primary px-3 py-2 text-primary-foreground disabled:opacity-50"
          disabled={paused || busy || !draft.option || selected?.requiresInput && !draft.text.trim()} onClick={()=>void submit()}>{busy?"正在提交…":"提交选择"}</button>}
    </>}
    {error && <p role="alert">{error}</p>}
  </section>;
}
