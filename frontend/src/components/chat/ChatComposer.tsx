import { useEffect, useRef, useState } from "react";
import { ArrowUp, X } from "lucide-react";
import { apiFetch } from "@/auth/api";

export interface ChatSkill { name: string; description: string; contentHash: string }

/** 受控文本输入与单次技能选择，不包含上传或录音入口。 */
export function ChatComposer({ text, setText, disabled, selected, onSelect, onSend }: {
  text: string; setText: (value: string) => void; disabled: boolean;
  selected?: ChatSkill; onSelect: (skill?: ChatSkill) => void; onSend: () => void;
}) {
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
  return <div className="chat-composer">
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
    <textarea ref={input} aria-label="消息" rows={2} placeholder="向海豚提问，或按@调用技能" value={text} disabled={disabled}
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
    <div className="chat-composer-actions"><span/>
      <button type="button" className="chat-send" aria-label="发送消息" disabled={disabled || !text.trim()} onClick={onSend}><ArrowUp size={19}/></button>
    </div>
  </div>;
}
