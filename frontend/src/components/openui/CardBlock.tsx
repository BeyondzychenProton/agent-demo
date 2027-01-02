import {createContext,useContext,useEffect,useState,type ReactNode} from "react";
import type {ActionEvent} from "@openuidev/react-lang";
import {apiFetch} from "@/auth/api";
import {Cards,type Card} from "../chat/BusinessChoice";
import {actionValues} from "./actions";
import {cardDraft,saveCardDraft,pendingCards} from "./drafts";

const nodeOf=(c:Card)=>c.schema.ui!.node;
const identity=(c:Card)=>c.cardId+"/"+c.sourceVersion;
export const CardScope=createContext<ReturnType<typeof useCardBlock>|null>(null);

export function useCardBlock(thread:string,message:string,start:number,source:string,enabled:boolean) {
  const {items,reload,accepting}=useContext(Cards);
  const [verified,setVerified]=useState({source:"",digest:""});
  const [details,setDetails]=useState<Record<string,Card>>({});
  const [errors,setErrors]=useState<Record<string,string>>({});
  const [busy,setBusy]=useState<Record<string,boolean>>({});
  useEffect(()=>{
    if (!enabled || !crypto.subtle) return;
    let alive=true;
    void crypto.subtle.digest("SHA-256",new TextEncoder().encode(source)).then(bytes=>{
      if (alive) setVerified({source,digest:Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,"0")).join("")});
    });
    return ()=>{alive=false;};
  },[enabled,source]);
  const cards=enabled && verified.source===source ? items.filter(c=>c.messageId===message && c.schema.ui?.node.start===start
    && nodeOf(c).digest===verified.digest) : [];
  // 展示事件可能早于卡片登记，短暂补读。旧卡或禁用目录不会持续轮询。
  const missing=enabled && !cards.length && /Form\s*\(|@ToAssistant/.test(source);
  useEffect(()=>{
    if (!missing) return;
    const timers=[1500,4500,12000].map(ms=>window.setTimeout(reload,ms));
    return ()=>timers.forEach(id=>window.clearTimeout(id));
  },[missing,thread,message,start,source]);
  const endpoint=(c:Card)=>"/api/sessions/"+encodeURIComponent(thread)+"/cards/"+encodeURIComponent(c.cardId);
  const find=(id:string)=>cards.find(c=>nodeOf(c).node===id);
  function error(c:Card,text:string){setErrors(old=>({...old,[c.cardId]:text}));}
  function accept(c:Card){
    pendingCards.delete(identity(c));
    saveCardDraft(identity(c),undefined);
    setDetails(old=>({...old,[c.cardId]:c}));
    error(c,"");
  }
  async function check(c:Card){
    try {
      const res=await apiFetch(endpoint(c));
      if (!res.ok) throw Error();
      const found:Card=await res.json();
      if (found.requestId) accept(found);
      else {
        pendingCards.delete(identity(c));
        error(c,"未查到提交记录，请核对后重试");
      }
    } catch {error(c,"暂时无法核对，请稍后重试");}
  }
  const revision=cards.map(c=>identity(c)+c.requestId).join(",");
  useEffect(()=>{
    for (const c of cards) if ((c.requestId || pendingCards.has(identity(c))) && !details[c.cardId] && !busy[c.cardId]) void check(c);
  },[revision]);
  function locked(c:Card){return !!(c.requestId || details[c.cardId] || busy[c.cardId] || pendingCards.has(identity(c)));}
  async function submit(node:string,action:string,values:unknown) {
    const c=find(node);
    if (!c || !nodeOf(c).actions.some(a=>a.id===action)) throw Error("无法核对动作，请重新生成");
    if (accepting===false) throw Error("暂停提交");
    if (locked(c)) return;
    const request=crypto.randomUUID();
    pendingCards.set(identity(c),request);
    setBusy(old=>({...old,[c.cardId]:true}));
    error(c,"");
    try {
      const res=await apiFetch(endpoint(c)+"/responses",{method:"POST",headers:{"Content-Type":"application/json"},
        body:JSON.stringify({request_id:request,source_version:c.sourceVersion,action_id:c.sourceVersion+"."+action,values})});
      if (res.status===400) {
        pendingCards.delete(identity(c));error(c,"请核对表单内容和字段范围");return;
      }
      if (!res.ok) throw Error();
      accept(await res.json());
      reload();
    } catch {await check(c);}
    finally {setBusy(old=>({...old,[c.cardId]:false}));}
  }
  async function dispatch(event:ActionEvent){
    if (event.type!=="continue_conversation") throw Error("当前操作不受支持");
    const id=event.humanFriendlyMessage??"";
    const {form,context}=actionValues(event);
    return submit(event.formName||id,id,event.formName?form??{}:context??{});
  }
  function initial(){
    const state:Record<string,unknown>={};
    for (const c of cards) {
      const draft=cardDraft(identity(c));
      if (!locked(c) && draft!==undefined) Object.assign(state,draft);
    }
    return state;
  }
  function save(state:Record<string,unknown>){
    for (const c of cards) if (!locked(c)) {
      const key=nodeOf(c).node;
      if (nodeOf(c).kind==="action") saveCardDraft(identity(c),Object.fromEntries(Object.entries(state).filter(([k])=>k.startsWith("$"))));
      else saveCardDraft(identity(c),state[key]===undefined?undefined:{[key]:state[key]});
    }
  }
  const inForm=(id:string)=>cards.some(c=>nodeOf(c).kind==="form" && nodeOf(c).actions.some(a=>a.id===id));
  return {accepting,cards,reload,inForm,find,locked,submit,dispatch,initial,save,details,errors,busy,check,key:cards.map(identity).sort().join(",")};
}

export function CardFallback() {
  const block=useContext(CardScope);
  return <>
    <p role="alert">交互界面暂时无法显示，请参考文字说明或让助手重新生成。</p>
    {block?.cards.filter(c=>c.requestId || block.details[c.cardId]).map(c=>
      <CardControl key={c.cardId} id={nodeOf(c).node}>{null}</CardControl>)}
  </>;
}

export function CardControl({id,children}:{id:string;children:ReactNode}) {
  const scope=useContext(CardScope)!;
  const card=scope.find(id);
  if (!card) return <div><fieldset disabled inert>{children}</fieldset><p>暂时无法核对，请重新生成或<button type="button" onClick={scope.reload}>重查原卡</button></p></div>;
  const detail=scope.details[card.cardId];
  const error=scope.errors[card.cardId];
  const node=nodeOf(card);
  if (detail?.answer) return <section aria-label="已提交内容" className="rounded-lg border p-3 text-sm">
    <strong>已提交 · {detail.answer.label}</strong>
    <dl>{Object.entries(detail.answer.values??{}).map(([key,value])=><div key={key}>
      <dt>{node.fields.find(f=>f.name===key)?.label??key}</dt>
      <dd className="whitespace-pre-wrap break-all">{typeof value==="string"?value:JSON.stringify(value)}</dd>
    </div>)}</dl>
  </section>;
  const locked=scope.locked(card);
  return <div><fieldset disabled={locked || scope.accepting===false} inert={locked || scope.accepting===false}>{children}</fieldset>
    {error && <p role="alert">{error}</p>}
    {locked && !scope.busy[card.cardId] && <button type="button" onClick={()=>void scope.check(card)}>核对原卡</button>}
  </div>;
}
