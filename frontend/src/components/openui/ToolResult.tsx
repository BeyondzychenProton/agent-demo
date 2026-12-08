import { readResult, reserveResult } from "./resultReads";
import { useContext, useEffect, useMemo, useState } from "react";
import type { ComponentRenderProps } from "@openuidev/react-lang";
import { openuiLibrary } from "@openuidev/react-ui/genui-lib";
import type { z } from "zod/v4";
import { apiFetch } from "@/auth/api";
import { useThreadView } from "@/readmodel/threadStore";
import { ScopeContext } from "./scope";
import type { toolResultSchema } from "./sharedCatalog";
import { atPointer, localToolResult, resultCell, resultStatus, type ToolResultSource } from "./toolResults";

const OfficialTable = openuiLibrary.components.Table.component;
export function ToolResult({ props }: ComponentRenderProps<z.infer<typeof toolResultSchema>>) {
  const scope = useContext(ScopeContext)!;
  const view = useThreadView(scope.threadId);
  const groupKey = JSON.stringify([scope.userId, scope.threadId, scope.entry.itemId, scope.entry.contentVersion]);
  const withinBudget = scope.allowResults && reserveResult(groupKey, scope.threadId, props.toolCallId);
  const local = useMemo(() => withinBudget && scope.userId && scope.allowResults ? localToolResult(view.items, scope.entry, props.toolCallId, true) : undefined, [view.items, scope.entry, props.toolCallId, scope.userId, scope.allowResults, withinBudget]);
  const answerId = scope.entry.itemId;
  const sourceKey = JSON.stringify([scope.userId, scope.threadId, answerId, scope.entry.contentVersion, props.toolCallId]);
  const [remote, setRemote] = useState<{ key: string; source: ToolResultSource }>();
  const [unavailable, setUnavailable] = useState("");
  useEffect(() => {
    setRemote(undefined); setUnavailable("");
    if (local || !scope.userId || !scope.allowResults || !withinBudget) return;
    let active = true;
    const url = `/api/v2/threads/${encodeURIComponent(scope.threadId)}/tool-results/${encodeURIComponent(props.toolCallId)}?answerId=${encodeURIComponent(answerId)}`;
    void readResult(groupKey, scope.threadId, props.toolCallId, signal => apiFetch(url, { signal })).then(source => {
      if (source.name === "load_ui_catalog" || source.toolCallId !== props.toolCallId || source.turnId !== scope.entry.item.turnId) throw new Error("来源不匹配");
      if (active) setRemote({ key: sourceKey, source });
    }).catch(() => { if (active) setUnavailable(sourceKey); });
    return () => { active = false; };
  }, [sourceKey, scope.entry.item.turnId, !!local, scope.userId, scope.allowResults, withinBudget]);
  const source = scope.userId && scope.allowResults ? local ?? (remote?.key === sourceKey ? remote.source : undefined) : undefined;
  if (!withinBudget && scope.allowResults) return <p role="status">结果引用数量超限，请查看原工具记录。</p>;
  if (!scope.allowResults) return <p role="status">结果将在原始回答完成后显示。</p>;
  if (!source) return <p role="status">{unavailable === sourceKey ? "原始结果暂不可读，请查看原工具记录或重新查询。" : "正在读取原始工具结果…"}</p>;
  const selected = atPointer(source.result, props.path);
  if (selected === undefined) return <p role="status">结果路径不存在，请查看原工具记录或让助手重新生成。</p>;
  const columns = props.columns ?? [];
  const rows = Array.isArray(selected) ? selected.slice(0, 100) : [selected];
  const tableColumns = columns.map(column => ({ type: "element", typeName: "Col", props: {
    label: column.label, data: rows.map(row => resultCell(atPointer(row, column.path))),
  } }));
  const status = resultStatus(source.result);
  const json = JSON.stringify(selected, null, 2) ?? "";
  return <section aria-label="工具结果" className="tool-result" data-tool-call-id={source.toolCallId}>
    <p>来源：{source.name} · {source.toolCallId} · 执行状态：{source.status}</p>
    {status && <p role="status">{status}</p>}
    {(props.view === "table" || (!props.view && columns.length > 0)) && columns.length > 0
      ? rows.length ? <OfficialTable props={{ columns: tableColumns }} renderNode={value => String(value ?? "")} /> : <p>本次返回为空；业务状态见原始结果。</p>
      : props.view === "keyValue" && selected !== null && typeof selected === "object" && !Array.isArray(selected)
        ? <dl>{Object.entries(selected).slice(0, 100).map(([key, value]) => <div key={key}><dt>{key}</dt><dd>{resultCell(value)}</dd></div>)}</dl>
        : <><pre>{json.slice(0, 32000)}</pre>{json.length > 32000 && <p>仅展示前 32000 字符，请通过原工具记录分块查看。</p>}</>}
    {Array.isArray(selected) && selected.length > 100 && <p>仅展示前 100 项，请查看原工具记录获取完整结果。</p>}
  </section>;
}
