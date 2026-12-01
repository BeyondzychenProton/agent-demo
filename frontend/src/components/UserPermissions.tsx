import { useMemo, useState } from "react";
import { ChevronDown, Info, Plus, Search, X } from "lucide-react";
import { OrganizationDirectory, type Member } from "./OrganizationDirectory";
import type { RuleDraft } from "./permissions";
import { usePermissionSnapshot } from "./permissions/usePermissionSnapshot";
import { PersonPermissionDrawer, type PersonDraft } from "./permissions/PersonPermissionDrawer";
import { DepartmentPermissionDrawer } from "./permissions/DepartmentPermissionDrawer";
import { RevokePermissionDrawer, type RevokeDraft } from "./permissions/RevokePermissionDrawer";
import { PermissionHistoryDrawer } from "./permissions/PermissionHistoryDrawer";
import { PermissionMappingDrawer } from "./permissions/PermissionMappingDrawer";
import "./permissions.css";

export function UserPermissions({ currentUserId }: { currentUserId?: number }) {
  const { snapshot, loadError, refreshing, load } = usePermissionSnapshot();
  const [view, setView] = useState<"用户列表" | "部门授权">("用户列表");
  const [selectedDept, setSelectedDept] = useState("");
  const [notice, setNotice] = useState("");
  const [dialog, setDialog] = useState<
    | { kind: "person"; initial: PersonDraft }
    | { kind: "department"; initial: RuleDraft }
    | { kind: "revoke"; initial: RevokeDraft }
    | { kind: "mapping" | "history" }
    | null
  >(null);
  const [query, setQuery] = useState("");
  const [skillFilter, setSkillFilter] = useState("");
  const directory = useMemo(
    () =>
      snapshot
        ? {
            departments: snapshot.directory.departments,
            users: snapshot.directory.users.map((member) => {
              const account = snapshot.accounts.find(
                (account) => account.sourceId === member.id,
              );
              return {
                ...member,
                appUserId: account?.userId ?? null,
                role: account?.role,
                accountStatus: account?.status ?? "1",
                skillCount:
                  account?.skills.filter((skill) => skill.effective).length ??
                  0,
              };
            }),
          }
        : null,
    [snapshot],
  );
  if (!snapshot || !directory)
    return (
      <div className="admin-card admin-empty" role="status">
        {loadError || "正在读取用户与权限…"}
        {loadError && (
          <button className="cap-secondary" onClick={() => void load()}>
            重新加载
          </button>
        )}
      </div>
    );
  const departments = directory.departments;
  const deptName = (id: string) =>
    departments.find((d) => d.id === id)?.name ?? "部门已不可用";
  const skillName = (id: string) =>
    snapshot.skills.find((s) => s.id === id)?.label ?? "已移除 Skill";
  const skillCode = (id: string) =>
    snapshot.skills.find((s) => s.id === id)?.name ?? id;
  const filtered = snapshot.rules.filter(
    (rule) =>
      (!skillFilter || rule.skillId === skillFilter) &&
      (
        skillName(rule.skillId) +
        " " +
        skillCode(rule.skillId) +
        " " +
        rule.departmentIds.map(deptName).join(" ")
      )
        .toLowerCase()
        .includes(query.trim().toLowerCase()),
  );
  const closeDialog = () => setDialog(null);
  const onSaved = async (message: string) => { await load(); setNotice(message); };
  function newRule() {
    setDialog({ kind: "department", initial: {
      skillId: "",
      departmentIds: selectedDept ? [selectedDept] : [],
      reason: "",
      expectedRevision: snapshot!.revision,
    } });
  }
  function openPerson(member: Member) {
    const account = snapshot!.accounts.find((a) => a.sourceId === member.id);
    if (!account) return;
    // 抽屉固定打开时的版本，后端据此拒绝覆盖其他管理员的新修改。
    setDialog({ kind: "person", initial: {
      member,
      account,
      role: account.role,
      status: account.status,
      reason: "",
      expectedRevision: snapshot!.revision,
      overrides: Object.fromEntries(
        account.skills.map((s) => [s.skillId, s.mode]),
      ),
    } });
  }
  return (
    <div className="permissions permissions-v3">
      <div className="permissions-top">
        <div className="cap-tabs" role="tablist" aria-label="用户与权限">
          {(["用户列表", "部门授权"] as const).map((tab) => (
            <button
              key={tab}
              role="tab"
              aria-selected={view === tab}
              className={view === tab ? "active" : ""}
              onClick={() => setView(tab)}
            >
              {tab}
            </button>
          ))}
        </div>
        <button
          className="cap-secondary permissions-history-trigger"
          onClick={() => {
            setDialog({ kind: "history" });
          }}
        >
          变更记录
        </button>
      </div>
      {notice && (
        <div className="cap-notice" role="status">
          {notice}
          <button aria-label="关闭提示" onClick={() => setNotice("")}>
            <X size={14} />
          </button>
        </div>
      )}
      {loadError && (
        <div className="cap-error" role="alert">
          {loadError}
          <button className="admin-link" onClick={() => void load()}>
            刷新重试
          </button>
        </div>
      )}
      <div hidden={view !== "用户列表"}>
        <OrganizationDirectory
          value={directory}
          lastSyncAt={snapshot.lastSyncAt}
          refreshing={refreshing}
          onRefresh={() => void load()}
          onMapping={() => setDialog({ kind: "mapping" })}
          onAuthorize={newRule}
          onDepartment={setSelectedDept}
          onMember={openPerson}
        />
      </div>
      {view === "部门授权" && (
        <section className="admin-card permission-rule-card">
          <div className="permission-title">
            <div>
              <h2>
                部门授权规则 <span>{snapshot.rules.length} 条</span>
              </h2>
              <p>人员入职、调动或离职后，规则按最新部门归属自动计算。</p>
            </div>
            <button className="cap-primary" onClick={newRule}>
              <Plus size={14} />
              新增部门授权
            </button>
          </div>
          <div className="admin-filters">
            <label className="admin-search">
              <Search size={15} />
              <input
                aria-label="搜索部门或 Skill"
                placeholder="搜索部门或 Skill"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            </label>
            <label className="admin-select">
              <select
                aria-label="筛选 Skill"
                value={skillFilter}
                onChange={(e) => setSkillFilter(e.target.value)}
              >
                <option value="">全部 Skill</option>
                {snapshot.skills.map((s) => (
                  <option key={s.id} value={s.id}>
                    {s.label}
                  </option>
                ))}
              </select>
              <ChevronDown size={13} />
            </label>
            <button
              className="admin-reset"
              onClick={() => {
                setQuery("");
                setSkillFilter("");
              }}
            >
              重置
            </button>
          </div>
          <div className="admin-table-scroll">
            <table>
              <thead>
                <tr>
                  <th>Skill</th>
                  <th>授权部门</th>
                  <th>生效成员</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                {filtered.map((rule) => (
                  <tr key={rule.id}>
                    <td>
                      <strong>{skillName(rule.skillId)}</strong>
                      <small>{skillCode(rule.skillId)}</small>
                    </td>
                    <td>{rule.departmentIds.map(deptName).join("、")}</td>
                    <td>
                      {rule.effective} / {rule.covered} 人
                    </td>
                    <td>
                      <button
                        className="admin-link"
                        onClick={() => {
                          setDialog({ kind: "department", initial: {
                            ...rule,
                            expectedRevision: snapshot.revision,
                          } });
                        }}
                      >
                        编辑
                      </button>
                      <button
                        className="admin-link"
                        onClick={() => {
                          setDialog({ kind: "revoke", initial: {
                            rule,
                            reason: "",
                            revision: snapshot.revision,
                          } });
                        }}
                      >
                        撤销
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!filtered.length && (
              <p className="admin-empty">暂无匹配的部门授权规则</p>
            )}
          </div>
          <div className="admin-pagination">共 {filtered.length} 条规则</div>
        </section>
      )}
      <p className="admin-footnote">
        <Info size={14} />
        部门授权及个人配置已接入实际权限判断；业务数据仍按来源系统的范围校验。
      </p>

      {dialog?.kind === "person" && <PersonPermissionDrawer initial={dialog.initial} currentUserId={currentUserId}
        skills={snapshot.skills} deptName={deptName} onClose={closeDialog} onSaved={onSaved} />}
      {dialog?.kind === "department" && <DepartmentPermissionDrawer initial={dialog.initial} snapshot={snapshot}
        onClose={closeDialog} onSaved={onSaved} />}
      {dialog?.kind === "revoke" && <RevokePermissionDrawer initial={dialog.initial} skillName={skillName}
        deptName={deptName} onClose={closeDialog} onSaved={onSaved} />}
      {dialog?.kind === "mapping" && <PermissionMappingDrawer onClose={closeDialog} />}
      {dialog?.kind === "history" && <PermissionHistoryDrawer onClose={closeDialog} skillName={skillName} deptName={deptName} />}
    </div>
  );
}
