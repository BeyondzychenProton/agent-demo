import { useEffect, useState } from "react";
import { ChevronDown } from "lucide-react";
import { PermissionDrawer } from "../permissions/PermissionDrawer";
import { kb, draftOf, matchesSave, message, uncertain, RequestError, type Draft, type Detail, type Preview } from "./api";
import { formatTime, SearchBox, sourceWarning, Status } from "./common";
import { nameOf, type Choices, type Option } from "./options";

function toggle(ids: string[], id: string) {
  return ids.includes(id) ? ids.filter(v => v !== id) : [...ids, id];
}

function MultiSelect({ title, options, selected, change, skills = false }: {
  title: string; options: Option[]; selected: string[]; change: (value: string[]) => void; skills?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [search, setSearch] = useState("");
  const query = search.trim().toLowerCase();
  const values = selected.map(id => nameOf(options, id)).join("、");
  const missing = selected.filter(id => !options.some(o => o.id === id))
    .map(id => ({ id, name: "ID " + id, disabled: true, hint: "" }));
  const filtered = [...missing, ...options].filter(o => (!o.disabled || selected.includes(o.id))
    && [o.name, o.hint, o.id].some(text => text?.toLowerCase().includes(query)));
  return <div className="kb-picker" onKeyDown={e => {
    if (open && e.key === "Escape") { e.stopPropagation(); setOpen(false); }
  }}>
    {skills ? <>
      {selected.map(id => <div className="kb-between" key={id}>
        <strong>{nameOf(options, id)}</strong>
        <button className="kb-link" onClick={() => change(toggle(selected, id))}>取消绑定</button>
      </div>)}
      <div className="kb-between">
        <strong>{selected.length ? "" : "暂无关联 Skill"}</strong>
        <button className="kb-link" aria-expanded={open} onClick={() => setOpen(!open)}>{open ? "收起" : title}</button>
      </div>
    </> : <button className="kb-select" aria-expanded={open} onClick={() => setOpen(!open)}>
      <strong>{title}</strong><span title={values}>{values || "请选择"}</span><ChevronDown size={14}/>
    </button>}
    {open && <div className="kb-choices">
      <SearchBox label={"搜索" + title} text={search} change={setSearch}/>
      <div>{filtered.map(o => <label key={o.id}>
        <input type="checkbox" checked={selected.includes(o.id)} onChange={() => change(toggle(selected, o.id))}/>
        {o.name}<small>{o.disabled ? "已失效，可移除" : o.hint}</small>
      </label>)}
      {!filtered.length && <p>暂无可选项</p>}</div>
    </div>}
  </div>;
}

type Props = { id: string; choices: Choices; close: () => void; done: (notice: string) => void };

export function KnowledgeDrawer(props: Props) {
  const { id, close, choices, done } = props;
  const [detail, setDetail] = useState<Detail>();
  const [draft, setDraft] = useState<Draft>();
  const [result, setResult] = useState<{ draft: Draft; data?: Preview; error?: string }>();
  const [retry, setRetry] = useState(0);
  const [reload, setReload] = useState(0);
  const [error, setError] = useState("");
  const [conflict, setConflict] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let current = true;
    setBusy(true);
    setError("");
    kb.detail(id).then(data => {
      if (!current) return;
      setDetail(data);
      setDraft(draftOf(data.item));
      setConfirm(false);
      setConflict(false);
    }).catch(e => { if (current) setError(message(e)); })
      .finally(() => { if (current) setBusy(false); });
    return () => { current = false; };
  }, [id, reload]);

  useEffect(() => {
    if (!draft) return;
    let current = true;
    const timer = setTimeout(async () => {
      try {
        const data = await kb.preview(id, draft);
        if (current) setResult({ draft, data });
      } catch (e) {
        if (!current) return;
        setResult({ draft, error: message(e) });
        if (e instanceof RequestError && e.status === 409) setConflict(true);
      }
    }, 220);
    return () => { current = false; clearTimeout(timer); };
  }, [draft, id, retry]);

  // 草稿一变，旧预览和最后解绑确认立即失效。
  const preview = result?.draft === draft ? result?.data : undefined;
  const previewError = result?.draft === draft ? result?.error : undefined;
  const item = detail?.item;
  function update(patch: Partial<Draft>) {
    setConfirm(false);
    setError("");
    setDraft(prev => prev && { ...prev, ...patch });
  }

  async function save() {
    if (busy || !preview || !draft || conflict) return;
    if (preview.lastUnbindSkillIds.length && !confirm) { setConfirm(true); return; }
    setBusy(true);
    setError("");
    try {
      await kb.configure(id, draft, preview.lastUnbindSkillIds);
      done("知识库配置已保存");
    } catch (e) {
      setConfirm(false);
      if (uncertain(e)) {
        const latest = await kb.detail(id).catch(() => null);
        if (latest && matchesSave(latest.item, draft)) return done("已核实知识库配置保存成功");
        setConflict(true);
        setError("未能确认保存结果，已保留草稿，请核对最新配置。");
      } else {
        setError(message(e));
        if (e instanceof RequestError && e.status === 409) setConflict(true);
      }
    } finally { setBusy(false); }
  }

  const allow = draft?.allow;
  const exclude = draft?.exclude;
  const invalid = preview?.invalidTargets ?? detail?.invalidTargets ?? [];
  return <PermissionDrawer title="配置知识库权限" close={close} busy={busy} footer={<>
    {(error || conflict) && <div role="alert">{error || "配置已变化，已保留当前草稿。"}
      <button className="kb-link" disabled={busy} onClick={() => setReload(n => n + 1)}>重新加载</button>
    </div>}
    {confirm && preview && <div className="kb-impact" role="alert">
      解除最后绑定后，{preview.lastUnbindSkillIds.map(s => nameOf(choices.skills, s)).join("、")} 将恢复普通检索范围。
    </div>}
    <button className="cap-secondary" disabled={busy} onClick={confirm ? () => setConfirm(false) : close}>
      {confirm ? "返回编辑" : "取消"}
    </button>
    <button className="cap-primary" disabled={busy || !preview || conflict} onClick={save}>
      {confirm ? "确认解绑并保存" : "保存配置"}
    </button>
  </>}>
    {!item || !draft || !allow || !exclude ? <p>{busy ? "正在读取配置…" : "配置加载失败"}</p> :
      <fieldset disabled={busy || confirm} className="kb-form">
        <section>
          <h3>基础信息</h3>
          <dl>{[
            ["知识库名称", item.name], ["当前状态", <Status item={item}/>],
            ["kb_key", item.kbKey], ["RAGFlow dataset_id", item.datasetId],
            ["源库更新时间", formatTime(item.sourceUpdatedAt)], ["文档数", item.documentCount ?? "—"],
          ].map(([label, value]) => <div key={String(label)}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>
          {!item.enabled && <p className="kb-warning">此库已停用，以下配置将在启用后生效。</p>}
          {sourceWarning(item) && <p className="kb-warning">{sourceWarning(item)}</p>}
        </section>
        <section>
          <h3>谁可以检索</h3>
          <p>满足任一授权条件即可入选，排除规则优先。</p>
          <div className="kb-between">
            <label><input type="checkbox" checked={allow.all}
              onChange={() => update({ allow: { ...allow, all: !allow.all } })}/>全员</label>
            <label><input type="checkbox" checked={allow.includeChildren}
              onChange={() => update({ allow: { ...allow, includeChildren: !allow.includeChildren } })}/>包含子部门</label>
          </div>
          <MultiSelect title="指定部门" options={choices.teams} selected={allow.departmentIds}
            change={departmentIds => update({ allow: { ...allow, departmentIds } })}/>
          <MultiSelect title="指定人员" options={choices.people} selected={allow.userIds}
            change={userIds => update({ allow: { ...allow, userIds } })}/>
          <div className="kb-roles"><strong>指定角色</strong>
            {["普通员工", "平台管理员"].map((label, i) => <label key={label}>
              <input type="checkbox" checked={allow.roles.includes(String(i))}
                onChange={() => update({ allow: { ...allow, roles: toggle(allow.roles, String(i)) } })}/>{label}
            </label>)}
          </div>
          <strong>排除规则</strong>
          <MultiSelect title="排除部门（含子部门）" options={choices.teams} selected={exclude.departmentIds}
            change={departmentIds => update({ exclude: { ...exclude, departmentIds } })}/>
          <MultiSelect title="排除人员" options={choices.people} selected={exclude.userIds}
            change={userIds => update({ exclude: { ...exclude, userIds } })}/>
          <div className="kb-preview" aria-live="polite">
            {preview ? <>
              <strong>预计授权 {preview.total} 人</strong> 仅统计在职且已启用的账号，按人去重
              <p>{!preview.hasAllow ? "尚未设置允许规则" : !preview.total ? "当前范围内无人获得检索权限"
                : preview.departments.map(d => (d.name || d.departmentId) + " " + d.count + " 人").join("、")}</p>
            </> : previewError ? <>暂无法预估，{previewError} <button className="kb-link"
              onClick={() => { setResult(undefined); setRetry(n => n + 1); }}>重试</button></> : "正在预估授权人数…"}
          </div>
          {!!invalid.length && <p className="kb-warning">已失效，可移除：{invalid.map(t =>
            nameOf(t.type === "SKILL" ? choices.skills : t.type === "USER" ? choices.people : choices.teams, t.id)).join("、")}</p>}
        </section>
        <section>
          <h3>Skill 绑定</h3>
          <MultiSelect title="绑定 Skill" options={choices.skills} selected={draft.skillIds}
            change={skillIds => update({ skillIds })} skills/>
          <p>关联后，该 Skill 仅检索已绑定且用户有权访问的库。未绑定时使用普通检索范围，普通聊天不受影响。</p>
        </section>
      </fieldset>}
  </PermissionDrawer>;
}
