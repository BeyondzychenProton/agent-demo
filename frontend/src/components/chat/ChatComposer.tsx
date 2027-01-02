import { useEffect, useRef, useState } from "react";
import { ArrowUp, Paperclip, X } from "lucide-react";
import { apiFetch } from "@/auth/api";

export interface ChatSkill { name: string; description: string; contentHash: string }

/** 受控文本、单次技能选择和可选的会话附件。 */
export function ChatComposer({ text, setText, disabled, selected, onSelect, onSend, mobile, uploadThread, attachment, onAttachment, onUploading }: {
  uploadThread?:string; attachment?:{id:string;name:string};
  onAttachment?:(file?:{id:string;name:string})=>void; onUploading?:(value:boolean)=>void;
  mobile?: boolean;
  text: string; setText: (value: string) => void; disabled: boolean;
  selected?: ChatSkill; onSelect: (skill?: ChatSkill) => void; onSend: () => void;
}) {
  const [uploadError,setUploadError]=useState("");
  const filePicker=useRef<HTMLInputElement>(null);
  const upload=useRef<AbortController|undefined>(undefined);
  useEffect(()=>()=>upload.current?.abort(),[]);
  const url="/api/sessions/"+encodeURIComponent(uploadThread??"")+"/attachments";
  async function chooseFile(file:File) {
    setUploadError("");
    if (!file.size || file.size>65536 || !/\.txt$/i.test(file.name)) {
      setUploadError("请选择 64 KiB 以内的 UTF-8 文本文件"); return;
    }
    const abort=new AbortController();
    upload.current=abort; onUploading?.(true);
    try {
      const bytes=new Uint8Array(await file.arrayBuffer());
      const response=await apiFetch(url,{method:"POST",headers:{"Content-Type":"application/json"},signal:abort.signal,
        body:JSON.stringify({name:file.name,data:btoa(Array.from(bytes,v=>String.fromCharCode(v)).join(""))})});
      if (!response.ok) throw Error();
      const saved=await response.json();
      if (!abort.signal.aborted) onAttachment?.({id:saved.id,name:saved.name});
    } catch {
      if (!abort.signal.aborted) setUploadError("上传失败，请重选 UTF-8 文本文件");
    } finally { upload.current=undefined; onUploading?.(false); }
  }
  const [skills, setSkills] = useState<ChatSkill[]>([]);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const [index, setIndex] = useState(0);
  const composing = useRef(false);
  const input = useRef<HTMLTextAreaElement>(null);
  const query = /(?:^|\s)@([^\s@]*)$/.exec(text);
  const candidates = skills.filter(skill => `${skill.name} ${skill.description}`.toLowerCase().includes((query?.[1] ?? "").toLowerCase()));
  const load = async (signal?: AbortSignal) => {
    setLoading(true); setError("");
    try {
      const response = await apiFetch("/api/chat/skills", { signal });
      if (!response.ok) throw new Error("技能列表暂不可用");
      const rows = await response.json() as ChatSkill[];
      if (!signal?.aborted) setSkills(rows);
    } catch { if (!signal?.aborted) setError("技能列表加载失败，请重试"); }
    finally { if (!signal?.aborted) setLoading(false); }
  };
  useEffect(() => {
    if (!open) return;
    const abort = new AbortController(); void load(abort.signal);
    return () => abort.abort();
  }, [open]);
  useEffect(() => { setIndex(0); }, [text]);
  const updateDraft = (value: string) => {
    setText(value);
    setOpen(!selected && /(?:^|\s)@[^\s@]*$/.test(value));
  };
  const choose = (skill: ChatSkill) => {
    onSelect(skill); setText(text.replace(/(^|\s)@[^\s@]*$/, "$1")); setOpen(false); input.current?.focus();
  };
  return <div className={mobile ? "chat-composer h5-composer" : "chat-composer"}>
    {open && !selected && <div className="chat-skill-picker" role="listbox" aria-label="选择技能" id="chat-skills">
      <div className="chat-picker-label">技能</div>
      {loading ? <p role="status">正在加载技能…</p> : error ? <p role="status">{error} <button type="button" onClick={() => void load()}>重试</button></p>
        : candidates.length ? candidates.map((skill, i) => <button type="button" role="option" aria-selected={i === index}
          id={`chat-skill-${i}`} key={skill.name} onMouseDown={event => event.preventDefault()} onClick={() => choose(skill)}>
          <strong>{skill.name}</strong><span>{skill.description}</span>
        </button>) : <p role="status">没有匹配的可用技能</p>}
    </div>}
    {selected && <div className="chat-selected-skill"><span>@{selected.name}</span>
      <button type="button" disabled={disabled} aria-label="移除选定技能" onClick={() => onSelect(undefined)}><X size={13}/></button></div>}
    <textarea ref={input} aria-label="消息" rows={2} placeholder={mobile ? "发消息…" : "向海豚提问，或按@调用技能"} value={text} disabled={disabled}
      aria-controls={open ? "chat-skills" : undefined} aria-expanded={open} aria-activedescendant={open ? `chat-skill-${index}` : undefined}
      onChange={event => updateDraft(event.target.value)}
      onPaste={event => {
        const pasted = event.clipboardData.getData("text/plain");
        const cleaned = pasted.replace(/[\r\n]\s*$/, "");
        if (cleaned === pasted) return;
        event.preventDefault();
        if (!cleaned.trim()) return;
        const field = event.currentTarget;
        field.setRangeText(cleaned.replace(/\r\n?/g, "\n"), field.selectionStart, field.selectionEnd, "end");
        updateDraft(field.value);
      }}
      onCompositionStart={() => { composing.current = true; }} onCompositionEnd={() => { composing.current = false; }}
      onKeyDown={event => {
        if (event.nativeEvent.isComposing || composing.current || event.keyCode === 229) return;
        if (event.key === "Escape") { if (open) { event.preventDefault(); event.stopPropagation(); } setOpen(false); return; }
        if (open && !selected && ["ArrowDown", "ArrowUp"].includes(event.key)) {
          event.preventDefault(); setIndex(i => Math.max(0, Math.min(candidates.length - 1, i + (event.key === "ArrowDown" ? 1 : -1)))); return;
        }
        if (event.key === "Enter" && !event.shiftKey) {
          event.preventDefault();
          if (open && !selected) { if (candidates[index]) choose(candidates[index]); return; }
          if (!disabled && text.trim()) onSend();
        }
      }}/>
    {uploadError && <p role="alert">{uploadError}</p>}
    <div className="chat-composer-actions">{uploadThread ? <span>
      <input ref={filePicker} type="file" hidden accept=".txt" onChange={e=>{
        const file=e.target.files?.[0]; e.target.value=""; if (file) void chooseFile(file);
      }}/>
      {attachment ? <button type="button" aria-label="移除附件" onClick={()=>{
        void apiFetch(url+"/"+attachment.id,{method:"DELETE"}).catch(()=>{});
        onAttachment?.();
      }}>{attachment.name.slice(0,28)} ×</button> : upload.current ?
        <button type="button" onClick={()=>upload.current?.abort()}>上传中 · 取消</button> :
        <button type="button" disabled={disabled} aria-label="上传文本附件" onClick={()=>filePicker.current?.click()}><Paperclip size={18}/></button>}
    </span> : <span/>}
      <button type="button" className="chat-send" aria-label="发送消息" disabled={disabled || !text.trim()} onClick={onSend}><ArrowUp size={19}/></button>
    </div>
  </div>;
}
