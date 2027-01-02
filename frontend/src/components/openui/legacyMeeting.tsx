import { useContext, useState } from "react";
import { useStateField, type ComponentRenderProps } from "@openuidev/react-lang";
import type { z } from "zod/v4";
import { formSchema, resultSchema } from "./catalog";
import { emptyMeeting, meetingMessage, meetingResult, type MeetingFields } from "./meetingModel";
import { useThreadView } from "@/readmodel/threadStore";
import { CardScope } from "./CardBlock";
import { ScopeContext } from "./scope";

// 仅兼容 meeting-v1 历史回答，新目录不发布这些组件。
export function MeetingForm({ props }: ComponentRenderProps<z.infer<typeof formSchema>>) {
  const scope = useContext(ScopeContext)!;
  const cards=useContext(CardScope);
  const field = useStateField<MeetingFields>("meeting", { ...emptyMeeting, ...props.defaults });
  const values: MeetingFields = { ...emptyMeeting, ...field.value };
  const [error, setError] = useState("");
  const update = (name: keyof MeetingFields, value: string | boolean) => { field.setValue({ ...values, [name]: value }); setError(""); };
  return <form className="legacy-meeting" aria-label="会议条件表单" onSubmit={event => {
    event.preventDefault(); setError("");
    try {
      const message=meetingMessage(values);
      void (cards?cards.submit("meeting","meeting",values):scope.send(message))
        .catch(()=>setError("提交未完成，请核对原卡"));
    } catch (caught) {setError(caught instanceof Error?caught.message:"请核对会议条件");}
  }}>
    <h3>会议条件</h3><p>时间均为北京时间 · 填写后先查询，不直接预约。</p>
    <fieldset disabled={scope.readOnly}>
      <label>会议主题<input value={values.subject} maxLength={35} onChange={e => update("subject", e.target.value)} required /></label>
      <label>参会人姓名<input value={values.participants} maxLength={500} placeholder="姓名，可附部门；下一步会核对人员" onChange={e => update("participants", e.target.value)} required /></label>
      <div className="meeting-time-grid">
        <label>搜索开始时间（北京时间）<input type="datetime-local" step={1} value={values.startTime.replace(" ", "T")} onChange={e => update("startTime", e.target.value)} required /></label>
        <label>搜索结束时间（北京时间）<input type="datetime-local" step={1} value={values.endTime.replace(" ", "T")} onChange={e => update("endTime", e.target.value)} required /></label>
      </div>
      <div className="meeting-time-grid">
        <label>会议时长（分钟）<input type="number" min={15} step={5} value={values.durationMinutes} onChange={e => update("durationMinutes", e.target.value)} required /></label>
        <label>楼层<select value={values.floor} onChange={e => update("floor", e.target.value)}><option value="">不限</option>{["16", "17", "18"].map(floor => <option key={floor} value={floor}>{floor} 层</option>)}</select></label>
      </div>
      <label className="meeting-checkbox"><input type="checkbox" checked={values.includeOrganizer} onChange={e => update("includeOrganizer", e.target.checked)} />发起人参加（默认加入，按登录身份查询）</label>
      <label>备注（可选）<textarea value={values.note} maxLength={500} onChange={e => update("note", e.target.value)} /></label>
      <button type="submit">查询可用时间与会议室</button>
    </fieldset>
    {error && <p role="alert">{error}</p>}
  </form>;
}

export function MeetingResult({ props }: ComponentRenderProps<z.infer<typeof resultSchema>>) {
  const scope = useContext(ScopeContext)!;
  const view = useThreadView(scope.threadId);
  const result = scope.userId && scope.allowResults ? meetingResult(view.items, scope.entry, props.toolCallId, true) : undefined;
  if (!result) return <p role="status">原始结果暂不可读，请查看原工具记录或重新查询。</p>;
  return <section className="legacy-meeting" aria-label="会议查询结果" data-business-state={result.state}>
    <h3>{result.title}</h3>
    {!!result.rows.length && <div className="meeting-table"><table><thead><tr>{result.columns.map(column => <th key={column}>{column}</th>)}</tr></thead>
      <tbody>{result.rows.map((row, index) => <tr key={index}>{row.map((cell, column) => <td key={column}>{cell}</td>)}</tr>)}</tbody></table></div>}
    {result.message && <p role={result.state === "error" ? "alert" : undefined}>{result.message}</p>}
  </section>;
}
