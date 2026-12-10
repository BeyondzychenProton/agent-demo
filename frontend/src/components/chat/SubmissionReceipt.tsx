import { ClipboardList } from "lucide-react";
import type { SubmissionReceipt as Receipt } from "../openui/submissionReceipt";

/** 提交内容的摘要，不代表业务工具已经执行或成功。 */
export function SubmissionReceipt({ receipt }: { receipt: Receipt }) {
  return <section className="chat-submission-receipt" aria-label="表单提交内容">
    <div className="chat-submission-heading"><ClipboardList size={15} aria-hidden="true" /><span>表单提交</span></div>
    <p className="chat-submission-action">{receipt.action}</p>
    <dl>{receipt.fields.map((field, index) => <div key={index}><dt>{field.label}</dt><dd>{field.value}</dd></div>)}</dl>
    {receipt.totalFields > receipt.fields.length && <p className="chat-submission-more">另有 {receipt.totalFields - receipt.fields.length} 项未在摘要中展示</p>}
  </section>;
}
