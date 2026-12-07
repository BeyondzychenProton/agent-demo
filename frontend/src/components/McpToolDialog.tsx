import { useEffect, useState } from "react";
import { SkillDialog } from "./SkillDialog";
import { approvalLabel, McpRequestError, mcpRequest, mcpWrite, toolLoadLabel,
  type McpApprovalPolicy, type McpTool } from "./mcpApi";

/** 工具发现信息只读；管理员审批设置独立提交，失败保留草稿。 */
export function McpToolDialog({ serviceId, configured, tool, busy, setBusy, onSaved, onClose }: {
  serviceId: string; configured: boolean; tool: McpTool; busy: boolean; setBusy: (value: boolean) => void;
  onSaved: (tool: McpTool) => void; onClose: () => void;
}) {
  const [draft, setDraft] = useState<McpApprovalPolicy>(tool.approvalPolicy);
  const [error, setError] = useState("");
  const [saved, setSaved] = useState(false);
  const [conflict, setConflict] = useState(false);
  const dirty = draft !== tool.approvalPolicy;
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
      onSaved(updated); setDraft(updated.approvalPolicy); setConflict(false); setError(""); setSaved(false);
    } catch (caught) { setError(caught instanceof Error ? caught.message : "加载失败"); }
    finally { setBusy(false); }
  }

  return <SkillDialog title="工具详情" busy={busy} onClose={onClose} footer={<>
    <button className="cap-secondary" disabled={busy} onClick={onClose}>{dirty ? "取消" : "关闭"}</button>
    <button className="cap-primary" disabled={busy || !editable || !dirty || conflict} onClick={() => void save()}>保存审批设置</button>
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
    <h3>输入参数声明</h3><pre className="mcp-schema">{JSON.stringify(tool.inputSchema, null, 2)}</pre>
    <h3>输出结构</h3><p>未提供输出结构</p>
  </SkillDialog>;
}
