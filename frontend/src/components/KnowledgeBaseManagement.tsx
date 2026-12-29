import { useEffect, useMemo, useState } from "react";
import { ChevronDown, Database, Plus } from "lucide-react";
import { usePermissionSnapshot } from "./permissions/usePermissionSnapshot";
import { kb, message, uncertain, type Base, type Page } from "./knowledge/api";
import { formatTime, Pager, SearchBox, sourceWarning, Status, statusNames } from "./knowledge/common";
import { choicesFor, summary } from "./knowledge/options";
import { KnowledgeDrawer } from "./knowledge/KnowledgeDrawer";
import { SourcePicker } from "./knowledge/SourcePicker";
import { WithdrawDialog } from "./knowledge/WithdrawDialog";
import "./knowledge/knowledge.css";

type Panel = { kind: "sources" } | { kind: "edit" | "withdraw"; item: Base };
const initial = { keyword: "", page: 1, status: "ALL" };

export function KnowledgeBaseManagement() {
  const { snapshot, loadError, load } = usePermissionSnapshot();
  const choices = useMemo(() => choicesFor(snapshot), [snapshot]);
  const [panel, setPanel] = useState<Panel>();
  const [filter, setFilter] = useState(initial);
  const [result, setResult] = useState<Page>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [pending, setPending] = useState<string[]>([]);
  const [highlight, setHighlight] = useState<string[]>([]);
  const [expanded, setExpanded] = useState<string>();

  useEffect(() => {
    let current = true;
    setLoading(true);
    setError("");
    const timer = setTimeout(async () => {
      try {
        const data = await kb.list(filter.keyword.trim(), filter.status, filter.page);
        if (!current) return;
        if (!data.items.length && filter.page > 1) {
          setFilter({ ...filter, page: Math.max(1, Math.ceil(data.total / data.size)) });
          return;
        }
        setResult(data);
      } catch (e) {
        if (current) { setError(message(e)); setResult(undefined); }
      } finally { if (current) setLoading(false); }
    }, 200);
    return () => { current = false; clearTimeout(timer); };
  }, [filter]);

  function search(patch: Partial<typeof initial>) {
    setNotice("");
    setHighlight([]);
    setExpanded(undefined);
    setFilter(prev => ({ ...prev, page: 1, ...patch }));
  }

  function refresh(text: string) {
    setNotice(text);
    setFilter(prev => ({ ...prev }));
  }

  async function toggle(item: Base) {
    if (pending.includes(item.id)) return;
    setPending(ids => [...ids, item.id]);
    try {
      const { item: updated } = await kb.enabled(item);
      refresh(updated.enabled ? "已启用知识库" : "已停用知识库，授权与绑定已保留");
    } catch (e) {
      if (uncertain(e)) {
        const data = await kb.detail(item.id).catch(() => null);
        refresh(data && data.item.revision === item.revision + 1 && data.item.enabled !== item.enabled
          ? "已核实知识库状态变更" : "状态变更结果尚未核实，请检查最新状态。");
      } else refresh(message(e));
    } finally { setPending(ids => ids.filter(id => id !== item.id)); }
  }

  const close = () => setPanel(undefined);
  const done = (text: string) => { close(); refresh(text); };
  const canEdit = !!snapshot && !loadError;
  return <div className="kb-workspace">
    <div className="admin-heading kb-heading">
      <div><h1>知识库管理</h1><p>从 RAGFlow 选库纳入平台管理，按部门、人员或角色配置检索权限。</p></div>
      <button className="cap-primary" onClick={() => setPanel({ kind: "sources" })}>
        <Plus size={15}/>从 RAGFlow 选择
      </button>
    </div>
    {notice && <div className="kb-notice" role="status">{notice}</div>}
    {loadError && <div role="alert">授权对象加载失败，部分操作不可用。<button className="kb-link" onClick={load}>重试</button></div>}
    <section className="admin-card kb-card" aria-label="已纳管知识库">
      <header>
        <h2>已纳管知识库</h2>
        <div className="kb-filters">
          <SearchBox label="搜索知识库名称或标识" text={filter.keyword} change={keyword => search({ keyword })}/>
          <div className="admin-select">
            <select aria-label="知识库状态" value={filter.status} onChange={e => search({ status: e.target.value })}>
              <option value="ALL">全部状态</option>
              {Object.entries(statusNames).map(([v, label]) => <option key={v} value={v}>{label}</option>)}
            </select><ChevronDown size={14}/>
          </div>
        </div>
      </header>
      <div className="kb-table" aria-busy={loading}>
        <table>
          <thead><tr>{["知识库名称", "文档数", "状态", "检索授权", "源库更新时间", "操作"].map(t => <th key={t}>{t}</th>)}</tr></thead>
          <tbody>{result?.items.map(item => {
            const locked = pending.includes(item.id);
            const text = summary(item, choices);
            const warning = sourceWarning(item);
            return <tr key={item.id} className={highlight.includes(item.id) ? "kb-new" : ""}>
              <td><div className="kb-name">
                <span><Database size={16}/></span>
                <div><strong title={item.name}>{item.name}</strong><code title={item.kbKey}>{item.kbKey}</code>
                  {warning && <small className="kb-warning">{warning}</small>}
                </div>
              </div></td>
              <td data-label="文档数">{item.documentCount ?? "—"}</td>
              <td><Status item={item}/></td>
              <td data-label="检索授权"><button title={text} className="kb-summary" aria-expanded={expanded === item.id}
                onClick={() => setExpanded(expanded === item.id ? undefined : item.id)}>{text}</button></td>
              <td data-label="源库更新时间">{formatTime(item.sourceUpdatedAt)}</td>
              <td><div className="kb-actions">
                <button disabled={locked || !canEdit} onClick={() => setPanel({ kind: "edit", item })}>配置权限</button>
                <button disabled={locked} onClick={() => toggle(item)}>{locked ? "处理中…" : item.enabled ? "停用" : "启用"}</button>
                <button disabled={locked || !canEdit} onClick={() => setPanel({ kind: "withdraw", item })}>取消纳管</button>
              </div></td>
            </tr>;
          })}</tbody>
        </table>
      </div>
      {error ? <div className="kb-empty" role="alert">{error} <button className="kb-link" onClick={() => refresh("")}>重新加载</button></div>
        : !result?.items.length && <div className="kb-empty">{loading ? "正在读取知识库…" :
          filter.keyword || filter.status !== "ALL" ? <>未找到匹配的知识库 <button className="kb-link"
            onClick={() => search(initial)}>清除筛选</button></> : "暂无已纳管知识库"}</div>}
      {result && <footer>共 {result.total} 个知识库
        <Pager page={result.page} more={result.total > result.page * result.size} change={page => search({ page })}/>
      </footer>}
    </section>
    {panel?.kind === "sources" && <SourcePicker close={close} done={(rows, text) => {
      close();
      setHighlight(rows.map(r => r.id));
      setNotice(text);
      const reused = rows.find(r => r.outcome === "REUSED");
      setFilter({ ...initial, keyword: reused?.kbKey ?? "" });
    }}/>}
    {panel?.kind === "edit" && <KnowledgeDrawer key={panel.item.id} id={panel.item.id} choices={choices} close={close} done={done}/>}
    {panel?.kind === "withdraw" && <WithdrawDialog item={panel.item} choices={choices} close={() => done("")} done={done}/>}
  </div>;
}
