import { useEffect, useState } from "react";
import { checkSource, kb, message, uncertain, type Source, type Sources, type Adoption } from "./api";
import { Modal, Pager, SearchBox } from "./common";

export function SourcePicker({ close, done }: {
  close: () => void; done: (rows: Adoption[], notice: string) => void;
}) {
  const [keyword, setKeyword] = useState("");
  const [page, setPage] = useState(1);
  const [data, setData] = useState<Sources>();
  const [retry, setRetry] = useState(0);
  const [loadError, setLoadError] = useState("");
  const [selected, setSelected] = useState<Source[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [unknown, setUnknown] = useState(false);

  useEffect(() => {
    let current = true;
    setData(undefined);
    setLoadError("");
    const timer = setTimeout(async () => {
      try {
        const result = await kb.sources(keyword.trim(), page);
        if (!current) return;
        setData(result);
        // 跨页保留选择，已被其他管理员纳管的条目不可继续提交。
        const adopted = new Set(result.items.filter(s => s.adopted).map(s => s.datasetId));
        if (adopted.size) setSelected(prev => prev.filter(s => !adopted.has(s.datasetId)));
      } catch (e) { if (current) setLoadError(message(e)); }
    }, 200);
    return () => { current = false; clearTimeout(timer); };
  }, [keyword, page, retry]);

  async function adopt() {
    if (busy || !selected.length) return;
    setBusy(true);
    setError("");
    try {
      const rows = await kb.adopt(selected.map(row => row.datasetId));
      const changed = rows.filter(r => r.outcome !== "EXISTING");
      done(rows, changed.length ? "已纳管 " + changed.length + " 个知识库" : "所选知识库均已纳管");
    } catch (e) {
      if (!uncertain(e)) {
        setError(message(e));
        setRetry(n => n + 1);
      } else {
        setUnknown(true);
        // 结果未知时只读核实，不能直接重发批量写入。
        const results = [];
        for (const item of selected) {
          const row = await checkSource(item).catch(() => undefined);
          if (!row?.adopted) break;
          results.push(row);
        }
        if (results.length === selected.length) done([], "已核实所选知识库均已纳管");
        else setError("纳管结果尚未核实，请关闭弹窗并刷新列表后检查。");
      }
    } finally { setBusy(false); }
  }

  return <Modal title="从 RAGFlow 选择" busy={busy} close={close} footer={<>
    <span>已选 {selected.length} 个</span>
    <button className="cap-secondary" disabled={busy} onClick={close}>取消</button>
    <button className="cap-primary" disabled={busy || unknown || !selected.length || !data} onClick={adopt}>
      {busy ? "正在核实…" : "确认纳管"}
    </button>
  </>}>
    <p>勾选需要纳管的知识库，纳管后可单独配置检索权限。</p>
    <fieldset disabled={busy || unknown}>
      <div className="kb-between">
        <SearchBox label="搜索 RAGFlow 知识库" text={keyword} change={v => { setKeyword(v); setPage(1); }}/>
        <Pager page={page} more={!!data?.mayHaveMore} change={setPage}/>
      </div>
      <div className="kb-options">
        {loadError ? <div role="alert">{loadError} <button className="kb-link" onClick={() => setRetry(n => n + 1)}>重试</button></div>
          : !data ? <p>正在读取来源目录…</p> : !data.items.length ? <p>暂无匹配的知识库</p>
          : data.items.map(s => {
            const checked = selected.some(row => row.datasetId === s.datasetId);
            return <label key={s.datasetId} className={s.adopted ? "managed" : checked ? "chosen" : ""}>
              <input type="checkbox" aria-label={s.name} checked={checked}
                disabled={s.adopted || (!checked && selected.length >= 100)}
                onChange={() => setSelected(checked ? selected.filter(row => row.datasetId !== s.datasetId) : [...selected, s])}/>
              <span title={s.name + " · " + s.datasetId}><strong>{s.name}</strong>
                <small title={s.description ?? s.datasetId}>{s.description || s.datasetId}</small></span>
              <span>{s.documentCount ?? "—"} 篇</span>
              {s.adopted && <span className="kb-tag">已纳管</span>}
            </label>;
          })}
      </div>
    </fieldset>
    {selected.length === 100 && <p>一次最多选择 100 个知识库</p>}
    {error && <p role="alert">{error}</p>}
  </Modal>;
}
