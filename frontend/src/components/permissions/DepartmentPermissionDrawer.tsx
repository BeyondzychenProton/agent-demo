import { useState } from "react";
import { ChevronDown } from "lucide-react";
import { permissionRequest, type PermissionSnapshot, type Preview, type RuleDraft } from "../permissions";
import { PermissionDrawer } from "./PermissionDrawer";
import { usePermissionAction } from "./usePermissionAction";

export function DepartmentPermissionDrawer({ initial, snapshot, onClose, onSaved }: {
  initial: RuleDraft; snapshot: PermissionSnapshot; onClose: () => void; onSaved: (message: string) => Promise<void>;
}) {
  const [editing, setEditing] = useState(initial);
  const [preview, setPreview] = useState<Preview | null>(null);
  const [previewFilter, setPreviewFilter] = useState("");
  const [menu, setMenu] = useState(false);
  const { busy, formError, run, perform } = usePermissionAction(onClose, onSaved);
  const departments = snapshot.directory.departments;
  const deptName = (id: string) => departments.find(d => d.id === id)?.name ?? "部门已不可用";
  const skillName = (id: string) => snapshot.skills.find(skill => skill.id === id)?.label ?? "已移除 Skill";
  const memberResults = preview?.members.filter(row => !previewFilter || row.result.includes(previewFilter)) ?? [];
  async function showPreview() {
    await run(async () => {
      setPreview(
        await permissionRequest<Preview>(
          "/rules/preview" + (editing.id ? "?ruleId=" + editing.id : ""),
          "POST",
          editing,
        ),
      );
      setPreviewFilter("");
      setMenu(false);
    });
  }
  return (
  <PermissionDrawer
    title={editing.id ? "编辑部门授权" : "新增部门授权"}
    subtitle={
      preview
        ? skillName(editing.skillId) +
          " · " +
          editing.departmentIds.map(deptName).join("、")
        : "按组织归属为员工配置 Skill"
    }
    close={onClose}
    busy={busy}
    footer={
      <>
        <button
          className="cap-secondary"
          disabled={busy}
          onClick={() => (preview ? setPreview(null) : onClose())}
        >
          {preview ? "上一步" : "取消"}
        </button>
        {preview ? (
          <button
            className="cap-primary"
            disabled={busy}
            onClick={() =>
              void perform(
                () =>
                  permissionRequest(
                    "/rules" + (editing.id ? "/" + editing.id : ""),
                    editing.id ? "PUT" : "POST",
                    editing,
                  ),
                "部门授权已保存",
              )
            }
          >
            {busy ? "保存中…" : "确认保存"}
          </button>
        ) : (
          <button
            className="cap-primary"
            disabled={
              busy || !editing.skillId || !editing.departmentIds.length
            }
            onClick={() => void showPreview()}
          >
            {busy ? "计算中…" : "预览授权"}
          </button>
        )}
      </>
    }
  >
    <div className="permission-steps">
      <span className={!preview ? "active" : ""}>
        1　选择 Skill 和部门
      </span>
      <span className={preview ? "active" : ""}>2　核对生效范围</span>
    </div>
    {!preview ? (
      <div className="cap-form">
        <div className="permission-rule-form-grid">
          <label>
            Skill{" "}
            <select
              aria-label="选择 Skill"
              disabled={busy || !!editing.id}
              value={editing.skillId}
              onChange={(e) =>
                setEditing({ ...editing, skillId: e.target.value })
              }
            >
              <option value="">请选择 Skill</option>
              {snapshot.skills.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.label}
                  {s.status !== "0" ? "（已停用）" : ""}
                </option>
              ))}
            </select>
          </label>
          <label>
            授权部门
            <button
              type="button"
              className="permission-select"
              aria-expanded={menu}
              disabled={busy}
              onClick={() => setMenu(!menu)}
            >
              {editing.departmentIds.length
                ? "已选 " + editing.departmentIds.length + " 个部门"
                : "请选择授权部门（可多选）"}
              <ChevronDown size={14} />
            </button>
          </label>
        </div>
        {menu && (
          <div className="permission-dept-menu">
            {departments.map((d) => {
              const exists = snapshot.rules.some(
                (r) =>
                  r.id !== editing.id &&
                  r.skillId === editing.skillId &&
                  r.departmentIds.includes(d.id),
              );
              return (
                <label key={d.id}>
                  <input
                    type="checkbox"
                    checked={editing.departmentIds.includes(d.id)}
                    disabled={busy || d.status !== "0" || exists}
                    onChange={(e) =>
                      setEditing({
                        ...editing,
                        departmentIds: e.target.checked
                          ? [...editing.departmentIds, d.id]
                          : editing.departmentIds.filter(
                              (id) => id !== d.id,
                            ),
                      })
                    }
                  />
                  <span>{d.name}</span>
                  {exists && <small>已授权</small>}
                  {d.status !== "0" && <small>已停用</small>}
                </label>
              );
            })}
            {!departments.length && <p>暂无可用部门</p>}
          </div>
        )}
        <div className="permission-tags">
          {editing.departmentIds.map((id) => (
            <button
              key={id}
              disabled={busy}
              onClick={() =>
                setEditing({
                  ...editing,
                  departmentIds: editing.departmentIds.filter(
                    (x) => x !== id,
                  ),
                })
              }
            >
              {deptName(id)} ×
            </button>
          ))}
        </div>
        <div className="cap-hint">
          包含所选部门及有效下级部门，重复成员只计算一次；账号停用或个人排除的成员不生效。
        </div>
        <label>
          变更原因（选填）
          <textarea
            aria-label="部门授权原因"
            value={editing.reason}
            disabled={busy}
            maxLength={500}
            onChange={(e) =>
              setEditing({ ...editing, reason: e.target.value })
            }
            placeholder="例如：为部门成员开通业务能力"
          />
        </label>
      </div>
    ) : (
      <>
        <div className="permission-stats">
          {[
            [preview.added, "新增授权"],
            [preview.existing, "已有授权"],
            [preview.removed, "移除授权"],
            [preview.skipped, "跳过"],
          ].map(([count, label]) => (
            <div key={label}>
              <strong>{count}</strong>
              <span>{label}</span>
            </div>
          ))}
        </div>
        <div className="cap-hint">
          确认后按当前部门归属生效，后续人员变动随通讯录同步自动更新。
        </div>
        <div className="permission-section-heading">
          <h3>
            受影响成员 <small>{preview.members.length} 人</small>
          </h3>
          <select
            aria-label="预览结果筛选"
            value={previewFilter}
            onChange={(e) => setPreviewFilter(e.target.value)}
          >
            <option value="">全部结果</option>
            {["新增授权", "已有授权", "移除授权", "跳过"].map((v) => (
              <option key={v}>{v}</option>
            ))}
          </select>
        </div>
        <div className="admin-table-scroll">
          <table className="permission-preview-table">
            <thead>
              <tr>
                <th>成员</th>
                <th>所属部门</th>
                <th>生效结果</th>
              </tr>
            </thead>
            <tbody>
              {memberResults.map((row) => (
                <tr key={row.id}>
                  <td>
                    {row.name}
                    <small>{row.id}</small>
                  </td>
                  <td>
                    {row.departmentId
                      ? deptName(row.departmentId)
                      : "未分配"}
                  </td>
                  <td
                    className={row.after ? "admin-green" : "admin-muted"}
                  >
                    {row.result}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {!memberResults.length && (
            <p className="admin-empty">暂无匹配成员</p>
          )}
        </div>
      </>
    )}
    {formError && (
      <p className="cap-error" role="alert">
        {formError}
      </p>
    )}
  </PermissionDrawer>
  );
}
