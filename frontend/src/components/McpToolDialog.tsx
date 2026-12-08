import { useEffect, useState } from "react";
import { SkillDialog } from "./SkillDialog";
import { approvalLabel, McpRequestError, mcpRequest, mcpWrite, toolLoadLabel,
  type ApprovalDisplayConfig, type McpApprovalPolicy, type McpTool } from "./mcpApi";

/** 工具发现信息只读；管理员审批设置独立提交，失败保留草稿。 */
export function McpToolDialog({ serviceId, configured, tool, busy, setBusy, onSaved, onClose }: {
  serviceId: string; configured: boolean; tool: McpTool; busy: boolean; setBusy: (value: boolean) => void;
  onSaved: (tool: McpTool) => void; onClose: () => void;
}) {
  const [draft, setDraft] = useState<McpApprovalPolicy>(tool.approvalPolicy);
  const [error, setError] = useState("");
  const [saved, setSaved] = useState(false);
  const [conflict, setConflict] = useState(false);
  const [display, setDisplay] = useState<ApprovalDisplayConfig | null>(tool.approvalDisplay ?? null);
  const policyDirty = draft !== tool.approvalPolicy;
  const displayDirty = JSON.stringify(display) !== JSON.stringify(tool.approvalDisplay ?? null);
  const dirty = policyDirty || displayDirty;
  const properties = (tool.inputSchema?.properties ?? {}) as Record<string, { title?: string }>;
  const present = (key: string) => Object.prototype.hasOwnProperty.call(properties, key);
  const pointer = (key: string) => "/" + key.replace(/~/g, "~0").replace(/\//g, "~1");
  const keyOf = (path: string) => path.slice(1).replace(/~1/g, "/").replace(/~0/g, "~");
  const defaults: ApprovalDisplayConfig = { schemaVersion: 1, operationName: "", impactText: "",
    fields: Object.keys(properties).map(key => ({ path: pointer(key), label: "", hideWhenEmpty: true })) };
  const config = display ?? defaults;
  const extra = Object.keys(properties).filter(key => !config.fields.some(field => field.path === pointer(key)));
  const changeDisplay = (value: ApprovalDisplayConfig | null) => { setDisplay(value); setSaved(false); };
  const editable = configured && tool.present;
  useEffect(() => {
    const navigate = (event: Event) => {
      if (dirty || busy) { event.preventDefault(); setError("请先保存或取消当前工具的审批设置"); }
    };
    const unload = (event: BeforeUnloadEvent) => {
      if (dirty || busy) { event.preventDefault(); event.returnValue = ""; }
    };
    window.addEventListener("admin-before-navigate", navigate);
    window.addEventListener("beforeunload", unload);
    return () => { window.removeEventListener("admin-before-navigate", navigate); window.removeEventListener("beforeunload", unload); };
  }, [dirty, busy]);

  async function save() {
    setBusy(true); setError(""); setSaved(false);
    try {
      const updated = await mcpWrite<McpTool>(`/${serviceId}/tools/${tool.id}/approval-policy`,
        { approvalPolicy: draft, expectedVersion: tool.controlVersion }, "PUT");
      onSaved(updated); setSaved(true); setConflict(false);
    } catch (caught) {
      const isConflict = caught instanceof McpRequestError && caught.status === 409;
      setConflict(isConflict);
      setError(isConflict ? "工具状态已变化。你的选择已保留，请重新加载当前设置后核对。" : caught instanceof Error ? caught.message : "保存失败，请重试");
    } finally { setBusy(false); }
  }

  async function reload() {
    setBusy(true);
    try {
      const updated = await mcpRequest<McpTool>(`/${serviceId}/tools/${tool.id}`);
      onSaved(updated); setDraft(updated.approvalPolicy); setDisplay(updated.approvalDisplay ?? null); setConflict(false); setError(""); setSaved(false);
    } catch (caught) { setError(caught instanceof Error ? caught.message : "加载失败"); }
    finally { setBusy(false); }
  }

  async function saveDisplay() {
    setBusy(true); setError(""); setSaved(false);
    try {
      const updated = await mcpWrite<McpTool>(`/${serviceId}/tools/${tool.id}/approval-display`,
        { approvalDisplay: display, expectedVersion: tool.controlVersion }, "PUT");
      onSaved(updated); setDisplay(updated.approvalDisplay ?? null); setSaved(true); setConflict(false);
    } catch (caught) {
      setConflict(caught instanceof McpRequestError && caught.status === 409);
      setError(caught instanceof McpRequestError && caught.status === 409
        ? "工具状态已变化。你的展示草稿已保留，请重新加载后核对。" : caught instanceof Error ? caught.message : "保存失败，请重试");
    } finally { setBusy(false); }
  }

  return <SkillDialog title="工具详情" busy={busy} onClose={onClose} footer={<>
    <button className="cap-secondary" disabled={busy} onClick={onClose}>{dirty ? "取消" : "关闭"}</button>
    <button className="cap-primary" disabled={busy || !editable || !policyDirty || conflict} onClick={() => void save()}>保存审批设置</button>
  </>}>
    <h3>{tool.toolKey}</h3><p>{tool.description || "服务未提供说明"}</p>
    <p>{tool.write ? "按写操作处理" : "只读操作"} · {approvalLabel(tool.approvalPolicy)} · {tool.enabled ? "已开放" : "已关闭"} · {toolLoadLabel(tool)}</p>
    {!tool.serviceEnabled && <p className="mcp-error">服务已停用，当前不可调用。</p>}
    <fieldset disabled={busy || !editable}><legend>调用审批</legend>
      <label className="mcp-policy-option"><input type="radio" name="approvalPolicy" value="ASK" checked={draft === "ASK"} onChange={() => { setDraft("ASK"); setSaved(false); }}/>需要审批：每次调用前，由当前会话用户确认</label>
      <label className="mcp-policy-option"><input type="radio" name="approvalPolicy" value="AUTO" checked={draft === "AUTO"} onChange={() => { setDraft("AUTO"); setSaved(false); }}/>无需审批：具备使用权限时，直接执行</label>
    </fieldset>
    <p className="mcp-hint">保存后对后续进入权限检查的调用生效，无需重启。已有待审批请求仍需处理；审批设置不改变工具开放状态和用户权限。</p>
    {!editable && <p className="mcp-hint">工具或服务配置已移除，审批设置仅供查看。</p>}
    {error && <p className="mcp-error" role="alert">{error}<button className="admin-link" disabled={busy} onClick={() => void reload()}>重新加载当前设置</button></p>}
    {saved && <p role="status">审批设置已保存</p>}
    <section aria-label="审批展示">
      <h3>审批展示</h3>
      <p className="mcp-hint">默认根据工具声明和实际调用参数自动展示，无需逐个 Skill 配置。同一工具的所有 Skill 共用展示设置。</p>
      <p className="mcp-hint">{tool.approvalDisplay ? "当前使用自定义展示设置，可在高级设置中恢复默认自动展示。" : "当前使用默认自动展示，无需填写或保存展示配置。"}</p>
    <details className="mcp-display-advanced">
      <summary>高级展示设置（可选）{displayDirty && <span> · 有未保存更改</span>}</summary>
    <fieldset className="mcp-display-settings" disabled={busy || !editable}><legend>自定义展示</legend>
      <p className="mcp-hint">仅在需要调整名称、提示或字段顺序时覆盖默认展示。留空的名称继续使用工具声明。</p>
      <label className="cap-field">操作名称<input aria-label="审批操作名称" maxLength={128} value={config.operationName} placeholder={tool.toolKey}
        onChange={event => changeDisplay({ ...config, operationName: event.target.value })} /></label>
      <label className="cap-field">影响提示<textarea aria-label="审批影响提示" maxLength={1000} value={config.impactText}
        onChange={event => changeDisplay({ ...config, impactText: event.target.value })} /></label>
      <p className="mcp-hint">按下面顺序展示字段。未配置的新参数自动补入；仅可隐藏空值，0 和 false 仍展示。关键业务资料要求由服务端检查。</p>
      {config.fields.map((field, index) => <div key={field.path} className="mcp-display-field">
        <span>{keyOf(field.path)}{!present(keyOf(field.path)) && <em>（字段已失效，新审批将忽略此配置）</em>}</span>
        <input aria-label={`字段名称 ${keyOf(field.path)}`} maxLength={128} value={field.label}
          placeholder={properties[keyOf(field.path)]?.title || keyOf(field.path)}
          onChange={event => changeDisplay({ ...config, fields: config.fields.map((item, i) => i === index ? { ...item, label: event.target.value } : item) })} />
        <label><input type="checkbox" checked={field.hideWhenEmpty}
          onChange={event => changeDisplay({ ...config, fields: config.fields.map((item, i) => i === index ? { ...item, hideWhenEmpty: event.target.checked } : item) })} />隐藏空值</label>
        <button type="button" aria-label={`上移字段 ${keyOf(field.path)}`} disabled={busy || index === 0} onClick={() => {
          const fields = [...config.fields]; [fields[index - 1], fields[index]] = [fields[index]!, fields[index - 1]!]; changeDisplay({ ...config, fields });
        }}>上移</button>
        <button type="button" aria-label={`下移字段 ${keyOf(field.path)}`} disabled={busy || index === config.fields.length - 1} onClick={() => {
          const fields = [...config.fields]; [fields[index], fields[index + 1]] = [fields[index + 1]!, fields[index]!]; changeDisplay({ ...config, fields });
        }}>下移</button>
      </div>)}
      {!!extra.length && <button type="button" onClick={() => changeDisplay({ ...config, fields: [...config.fields,
        ...extra.map(key => ({ path: pointer(key), label: "", hideWhenEmpty: true }))] })}>补入新增字段配置</button>}
      <button type="button" disabled={display === null} onClick={() => changeDisplay(null)}>恢复默认展示</button>
      <p className="mcp-hint">以下仅预览字段布局；实际审批由服务端根据本次调用参数生成，并可补充已查询的业务详情。</p>
      <div aria-label="审批展示预览" className="mcp-display-preview"><strong>{config.operationName || tool.toolKey}</strong>
        {config.impactText && <p>{config.impactText}</p>}
        <dl>{[...config.fields.filter(field => present(keyOf(field.path))), ...extra.map(key => ({ path: pointer(key), label: "" }))].map(field =>
          <div key={field.path}><dt>{field.label || properties[keyOf(field.path)]?.title || keyOf(field.path)}</dt><dd>实际调用时展示该字段值</dd></div>)}</dl>
      </div>
      <p className="mcp-hint">保存后仅新审批生效，已产生审批保留原快照。展示配置不改变工具权限和调用审批策略。</p>
      <button type="button" className="cap-primary" disabled={busy || !editable || !displayDirty || conflict} onClick={() => void saveDisplay()}>保存展示配置</button>
    </fieldset>
    </details>
    </section>
    <h3>输入参数声明</h3><pre className="mcp-schema">{JSON.stringify(tool.inputSchema, null, 2)}</pre>
    <h3>输出结构</h3><p>未提供输出结构</p>
  </SkillDialog>;
}
