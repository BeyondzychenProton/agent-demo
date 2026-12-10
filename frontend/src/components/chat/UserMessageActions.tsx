import { useState } from "react";
import { Copy, Check } from "lucide-react";
import { apiFetch } from "@/auth/api";
import type { ViewItem } from "@/readmodel/threadStore";
import { validSubmissionReceipt } from "../openui/submissionReceipt";

export function UserMessageActions({ entry, threadId }: { entry: ViewItem; threadId: string }) {
  const [copied, setCopied] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  if (entry.item.kind !== "message" || entry.item.role !== "user") return null;
  const item = entry.item;
  const copy = async () => {
    setBusy(true); setError(""); setCopied(false);
    try {
      let text = item.text;
      if (validSubmissionReceipt(item.uiSubmission)) {
        text = [item.uiSubmission.action, ...item.uiSubmission.fields.map(f => `${f.label}：${f.value}`)].join("\n");
      } else if (entry.details.text) {
        text = ""; let cursor: string | null = "0";
        while (cursor !== null) {
          const response = await apiFetch(`/api/v2/threads/${encodeURIComponent(threadId)}/items/${encodeURIComponent(entry.itemId)}/content?version=${entry.contentVersion}&field=text&cursor=${encodeURIComponent(cursor)}`);
          if (!response.ok) throw new Error("消息内容暂不可读，请刷新后重试");
          const page = await response.json() as { blocks: string[]; nextCursor: string | null };
          text += page.blocks.join("");
          if (page.nextCursor === cursor) throw new Error("消息内容加载失败");
          cursor = page.nextCursor;
        }
      }
      await navigator.clipboard.writeText(text); setCopied(true);
    } catch { setError("复制失败，请重试"); }
    finally { setBusy(false); }
  };
  return <div className="chat-user-actions">
    <button type="button" aria-label={copied ? "已复制用户消息" : "复制用户消息"} title={copied ? "已复制" : "复制"} disabled={busy} onClick={() => void copy()}>
      {copied ? <Check size={16} /> : <Copy size={16} />}
    </button>
    {error && <span role="status">{error}</span>}
  </div>;
}
