import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { ReactNode } from "react";
import { ArrowLeft, ChevronDown, Info, Plus, Search, X } from "lucide-react";
import { OrganizationDirectory, type Member } from "./OrganizationDirectory";
import { formatPermissionTime, permissionRequest } from "./permissions";
import type {
  Account,
  Change,
  History,
  PermissionSnapshot,
  Preview,
  Rule,
  RuleDraft,
} from "./permissions";
import "./permissions.css";

type PersonDraft = {
  member: Member;
  account: Account;
  role: string;
  status: string;
  overrides: Record<string, string>;
  reason: string;
  expectedRevision: string;
};
const typeLabels: Record<string, string> = {
  USER: "个人权限",
  DEPARTMENT: "部门授权",
  DIRECTORY: "通讯录更新",
};
function Drawer({
  title,
  subtitle,
  close,
  busy,
  children,
  footer,
}: {
  title: string;
  subtitle?: string;
  close: () => void;
  busy: boolean;
  children: ReactNode;
  footer: ReactNode;
}) {
  const panel = useRef<HTMLElement>(null);
  const closeRef = useRef(close);
  closeRef.current = close;
  const busyRef = useRef(busy);
  busyRef.current = busy;
  useEffect(() => {
    const previous = document.activeElement as HTMLElement | null;
    panel.current?.focus();
    const listener = (event: KeyboardEvent) => {
      if (event.key === "Escape" && !busyRef.current) closeRef.current();
      if (event.key === "Tab") {
        const elements = Array.from(
          panel.current?.querySelectorAll<HTMLElement>(
            'button:not(:disabled), input:not(:disabled), textarea:not(:disabled), select:not(:disabled), [tabindex="0"]',
          ) ?? [],
        ).filter((element) => element.getClientRects().length);
        const first = elements[0],
          last = elements[elements.length - 1];
        if (!first) {
          event.preventDefault();
          return;
        }
        if (
          event.shiftKey &&
          (document.activeElement === first ||
            document.activeElement === panel.current)
        ) {
          event.preventDefault();
          last.focus();
        } else if (
          !event.shiftKey &&
          (document.activeElement === last ||
            document.activeElement === panel.current)
        ) {
          event.preventDefault();
          first.focus();
        }
      }
    };
    document.addEventListener("keydown", listener);
    return () => {
      document.removeEventListener("keydown", listener);
      previous?.focus();
    };
  }, []);
  return (
    <div
      className="admin-overlay permission-overlay"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget && !busy) close();
      }}
    >
      <section
        ref={panel}
        tabIndex={-1}
        className="admin-drawer permission-drawer permission-v3-drawer"
        role="dialog"
        aria-modal="true"
        aria-label={title}
        aria-busy={busy}
      >
        <div className="admin-drawer-head">
          <div>
            <h2>{title}</h2>
            {subtitle && <p>{subtitle}</p>}
          </div>
          <button aria-label="关闭" disabled={busy} onClick={close}>
            <X size={18} />
          </button>
        </div>
        <div className="permission-drawer-body">{children}</div>
        <div className="permission-footer">{footer}</div>
      </section>
    </div>
  );
}

export function UserPermissions({ currentUserId }: { currentUserId?: number }) {
  const [snapshot, setSnapshot] = useState<PermissionSnapshot | null>(null);
  const [loadError, setLoadError] = useState("");
  const [refreshing, setRefreshing] = useState(false);
  const loadNumber = useRef(0);
  const [view, setView] = useState<"用户列表" | "部门授权">("用户列表");
  const [selectedDept, setSelectedDept] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState("");
  const [person, setPerson] = useState<PersonDraft | null>(null);
  const [editing, setEditing] = useState<RuleDraft | null>(null);
  const [preview, setPreview] = useState<Preview | null>(null);
  const [previewFilter, setPreviewFilter] = useState("");
  const [menu, setMenu] = useState(false);
  const [revoke, setRevoke] = useState<{
    rule: Rule;
    reason: string;
    revision: string;
  } | null>(null);
  const [mapping, setMapping] = useState(false);
  const [query, setQuery] = useState("");
  const [skillFilter, setSkillFilter] = useState("");
  const [historyOpen, setHistoryOpen] = useState(false);
  const [historyType, setHistoryType] = useState("ALL");
  const [historyPage, setHistoryPage] = useState(1);
  const [history, setHistory] = useState<History | null>(null);
  const [historyError, setHistoryError] = useState("");
  const [detail, setDetail] = useState<Change | null>(null);
  const load = useCallback(async () => {
    // 只接收最近一次刷新，防止较慢的旧请求覆盖保存后的权限快照。
    const number = ++loadNumber.current;
    setRefreshing(true);
    setLoadError("");
    try {
      const data = await permissionRequest<PermissionSnapshot>();
      if (number === loadNumber.current) setSnapshot(data);
    } catch (error) {
      if (number === loadNumber.current) setLoadError((error as Error).message);
    } finally {
      if (number === loadNumber.current) setRefreshing(false);
    }
  }, []);
  useEffect(() => {
    void load();
    return () => {
      loadNumber.current++;
    };
  }, [load]);
  useEffect(() => {
    if (!historyOpen) return;
    let cancelled = false;
    setHistory(null);
    setHistoryError("");
    void permissionRequest<History>(
      "/history?type=" + historyType + "&page=" + historyPage + "&size=20",
    )
      .then((data) => {
        if (!cancelled) setHistory(data);
      })
      .catch((error) => {
        if (!cancelled) setHistoryError((error as Error).message);
      });
    return () => {
      cancelled = true;
    };
  }, [historyOpen, historyType, historyPage]);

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
  const resetDrawer = () => {
    setPerson(null);
    setEditing(null);
    setPreview(null);
    setRevoke(null);
    setFormError("");
    setMenu(false);
  };
  async function perform(action: () => Promise<unknown>, success: string) {
    if (busy) return;
    setBusy(true);
    setFormError("");
    try {
      await action();
      resetDrawer();
      await load();
      setNotice(success);
    } catch (error) {
      setFormError((error as Error).message);
    } finally {
      setBusy(false);
    }
  }
  function newRule() {
    setFormError("");
    setPreview(null);
    setPreviewFilter("");
    setMenu(false);
    setEditing({
      skillId: "",
      departmentIds: selectedDept ? [selectedDept] : [],
      reason: "",
      expectedRevision: snapshot!.revision,
    });
  }
  function openPerson(member: Member) {
    const account = snapshot!.accounts.find((a) => a.sourceId === member.id);
    if (!account) return;
    setFormError("");
    // 抽屉固定打开时的版本，后端据此拒绝覆盖其他管理员的新修改。
    setPerson({
      member,
      account,
      role: account.role,
      status: account.status,
      reason: "",
      expectedRevision: snapshot!.revision,
      overrides: Object.fromEntries(
        account.skills.map((s) => [s.skillId, s.mode]),
      ),
    });
  }
  async function showPreview() {
    if (!editing || busy) return;
    setBusy(true);
    setFormError("");
    try {
      setPreview(
        await permissionRequest<Preview>(
          "/rules/preview" + (editing.id ? "?ruleId=" + editing.id : ""),
          "POST",
          editing,
        ),
      );
      setPreviewFilter("");
      setMenu(false);
    } catch (error) {
      setFormError((error as Error).message);
    } finally {
      setBusy(false);
    }
  }
  const self = person?.account.userId === String(currentUserId);
  const memberResults =
    preview?.members.filter(
      (row) => !previewFilter || row.result.includes(previewFilter),
    ) ?? [];
  const mappingRows = [
    [
      "员工唯一标识",
      "用户 ID",
      "满天星稳定用户 ID；跨端匹配及去重，不使用姓名作为标识。",
    ],
    ["工号（可选）", "工号", "用于搜索，需满天星明确提供；缺省不推断。"],
    ["姓名", "姓名", "显示在用户列表，支持姓名搜索。"],
    [
      "部门及组织关系",
      "所属部门",
      "使用部门 ID 关联组织树，部门迁移后按当前归属重新计算授权。",
    ],
    ["岗位", "岗位", "来源于账号岗位关系，支持一人多岗。"],
    [
      "在职状态（可选）",
      "在职状态",
      "只读展示来源值；登录状态同时受来源账号和平台停用控制。",
    ],
    [
      "组织分组（可选）",
      "人员分组",
      "只显示满天星提供的分组，不按岗位名称自动推断公司领导。",
    ],
    [
      "手机号码",
      "不在本页展示",
      "仅用于登录与满天星服务身份，仍沿用现有安全存储与调用链路。",
    ],
    [
      "平台维护",
      "平台角色",
      "平台管理员或普通员工，角色变更持久化并参与管理端鉴权。",
    ],
    [
      "平台维护",
      "账号状态",
      "平台停用立即撤销会话，后续 OA 同步不会自动解除平台停用。",
    ],
    ["平台维护", "Skill 授权", "按部门规则和个人配置计算，显示当前生效来源。"],
    [
      "来源系统校验",
      "业务数据范围",
      "仍由满天星按当前登录身份校验，平台 Skill 授权不会扩大业务数据范围。",
    ],
  ];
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
            setDetail(null);
            setHistoryOpen(true);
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
          onMapping={() => setMapping(true)}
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
                          setFormError("");
                          setPreview(null);
                          setEditing({
                            ...rule,
                            expectedRevision: snapshot.revision,
                          });
                        }}
                      >
                        编辑
                      </button>
                      <button
                        className="admin-link"
                        onClick={() => {
                          setFormError("");
                          setRevoke({
                            rule,
                            reason: "",
                            revision: snapshot.revision,
                          });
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

      {person && (
        <Drawer
          title="配置权限"
          subtitle={
            person.member.name +
            " · " +
            (person.member.employeeNo || person.member.account)
          }
          close={resetDrawer}
          busy={busy}
          footer={
            <>
              <button
                className="cap-secondary"
                disabled={busy}
                onClick={resetDrawer}
              >
                取消
              </button>
              <button
                className="cap-primary"
                disabled={busy || !person.reason.trim()}
                onClick={() =>
                  void perform(
                    () =>
                      permissionRequest(
                        "/users/" + person.account.userId,
                        "PUT",
                        {
                          expectedRevision: person.expectedRevision,
                          role: person.role,
                          status: person.status,
                          overrides: person.overrides,
                          reason: person.reason,
                        },
                      ),
                    "权限已保存，变更已记录",
                  )
                }
              >
                {busy ? "保存中…" : "保存权限"}
              </button>
            </>
          }
        >
          <dl className="permission-person-profile">
            {[
              [
                "所属部门",
                person.member.departmentId
                  ? deptName(person.member.departmentId)
                  : "未分配",
              ],
              [
                "岗位",
                person.member.posts?.map((p) => p.postName).join("、") ||
                  "未提供",
              ],
              ["员工 ID", person.member.id],
              ["在职状态", person.member.employmentStatus || "未提供"],
            ].map(([name, value]) => (
              <div key={name}>
                <dt>{name}</dt>
                <dd>{value}</dd>
              </div>
            ))}
          </dl>
          <div className="permission-person-settings">
            <label>
              平台角色
              <select
                aria-label="平台角色"
                disabled={busy || self}
                value={person.role}
                onChange={(e) => setPerson({ ...person, role: e.target.value })}
              >
                <option value="0">普通员工</option>
                <option value="1">平台管理员</option>
              </select>
            </label>
            <label>
              账号状态
              <select
                aria-label="账号状态"
                disabled={busy || self || person.member.status !== "0"}
                value={person.status}
                onChange={(e) =>
                  setPerson({ ...person, status: e.target.value })
                }
              >
                <option value="0">已启用</option>
                <option value="1">已停用</option>
              </select>
            </label>
            <label>
              业务数据范围
              <select aria-label="业务数据范围" disabled value="source">
                <option value="source">沿用满天星当前身份范围</option>
              </select>
            </label>
          </div>
          {self && (
            <p className="permission-muted-note">
              当前账号保持管理员身份和启用状态。
            </p>
          )}
          {person.member.status !== "0" && (
            <p className="permission-muted-note">
              来源账号已停用，需先在满天星恢复。
            </p>
          )}
          <div className="permission-section-heading">
            <h3>Skill 授权</h3>
            <small>显示当前生效来源</small>
          </div>
          <div className="permission-skill-list">
            {snapshot.skills.map((skill) => {
              const access = person.account.skills.find(
                (s) => s.skillId === skill.id,
              );
              const mode = person.overrides[skill.id] ?? "INHERIT";
              return (
                <div className="permission-person-row" key={skill.id}>
                  <div>
                    <strong>{skill.label}</strong>
                    <small className={access?.effective ? "admin-green" : ""}>
                      {access?.source ?? "未授权"}
                      {mode !== access?.mode ? " · 待保存" : ""}
                    </small>
                  </div>
                  <select
                    aria-label={skill.label + "授权方式"}
                    disabled={busy}
                    value={mode}
                    onChange={(e) =>
                      setPerson({
                        ...person,
                        overrides: {
                          ...person.overrides,
                          [skill.id]: e.target.value,
                        },
                      })
                    }
                  >
                    <option value="INHERIT">跟随部门</option>
                    <option value="GRANT">个人授权</option>
                    <option value="DENY">个人排除</option>
                  </select>
                </div>
              );
            })}
            {!snapshot.skills.length && (
              <p className="admin-empty">暂无已发布 Skill</p>
            )}
          </div>
          <p className="permission-muted-note">
            个人排除优先生效。部门规则控制 Skill
            可用性，业务数据仍按原有范围校验。
          </p>
          <label className="permission-reason">
            变更原因 <em>*</em>
            <textarea
              aria-label="变更原因"
              maxLength={500}
              value={person.reason}
              disabled={busy}
              onChange={(e) => setPerson({ ...person, reason: e.target.value })}
              placeholder="说明本次权限变更的原因"
            />
          </label>
          {formError && (
            <p className="cap-error" role="alert">
              {formError}
            </p>
          )}
        </Drawer>
      )}

      {editing && (
        <Drawer
          title={editing.id ? "编辑部门授权" : "新增部门授权"}
          subtitle={
            preview
              ? skillName(editing.skillId) +
                " · " +
                editing.departmentIds.map(deptName).join("、")
              : "按组织归属为员工配置 Skill"
          }
          close={resetDrawer}
          busy={busy}
          footer={
            <>
              <button
                className="cap-secondary"
                disabled={busy}
                onClick={() => (preview ? setPreview(null) : resetDrawer())}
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
        </Drawer>
      )}

      {revoke && (
        <Drawer
          title="撤销部门授权"
          close={resetDrawer}
          busy={busy}
          footer={
            <>
              <button
                className="cap-secondary"
                disabled={busy}
                onClick={resetDrawer}
              >
                取消
              </button>
              <button
                className="cap-primary permission-danger"
                disabled={busy || !revoke.reason.trim()}
                onClick={() =>
                  void perform(
                    () =>
                      permissionRequest(
                        "/rules/" + revoke.rule.id + "/revoke",
                        "POST",
                        {
                          expectedRevision: revoke.revision,
                          reason: revoke.reason,
                        },
                      ),
                    "部门授权已撤销",
                  )
                }
              >
                {busy ? "撤销中…" : "确认撤销"}
              </button>
            </>
          }
        >
          <div className="cap-hint">
            {skillName(revoke.rule.skillId)} ·{" "}
            {revoke.rule.departmentIds.map(deptName).join("、")}
          </div>
          <p className="permission-muted-note">
            撤销当前规则。其他部门规则或个人授权仍可能提供该 Skill 的使用权限。
          </p>
          <label className="permission-reason">
            变更原因 <em>*</em>
            <textarea
              aria-label="撤销原因"
              value={revoke.reason}
              disabled={busy}
              maxLength={500}
              onChange={(e) => setRevoke({ ...revoke, reason: e.target.value })}
            />
          </label>
          {formError && (
            <p className="cap-error" role="alert">
              {formError}
            </p>
          )}
        </Drawer>
      )}

      {mapping && (
        <Drawer
          title="通讯录字段映射"
          subtitle="满天星 OA 通讯录与平台维护字段对照"
          close={() => setMapping(false)}
          busy={false}
          footer={
            <button className="cap-secondary" onClick={() => setMapping(false)}>
              关闭
            </button>
          }
        >
          <div className="cap-hint">
            下表展示业务口径。员工唯一
            ID、部门组织关系、在职状态和分组均以来源系统提供的数据为准。
          </div>
          <table className="permission-mapping-table">
            <thead>
              <tr>
                <th>通讯录字段</th>
                <th>平台字段</th>
                <th>处理方式</th>
              </tr>
            </thead>
            <tbody>
              {mappingRows.map(([source, field, description]) => (
                <tr key={field}>
                  <td>{source}</td>
                  <td>{field}</td>
                  <td>{description}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Drawer>
      )}

      {historyOpen && (
        <Drawer
          title={detail ? "变更详情" : "变更记录"}
          subtitle={
            detail
              ? (typeLabels[detail.type] ?? detail.type) +
                " · " +
                formatPermissionTime(detail.time)
              : undefined
          }
          close={() => {
            setHistoryOpen(false);
            setDetail(null);
          }}
          busy={false}
          footer={
            detail ? (
              <button className="cap-secondary" onClick={() => setDetail(null)}>
                <ArrowLeft size={13} />
                返回变更记录
              </button>
            ) : (
              <button
                className="cap-secondary"
                onClick={() => setHistoryOpen(false)}
              >
                关闭
              </button>
            )
          }
        >
          {detail ? (
            <>
              <dl className="permission-person-profile">
                {[
                  ["操作者", detail.actor],
                  ["变更对象", detail.target],
                  ["操作", detail.action],
                  ["原因", detail.reason || "未填写"],
                ].map(([label, value]) => (
                  <div key={label}>
                    <dt>{label}</dt>
                    <dd>{value}</dd>
                  </div>
                ))}
              </dl>
              <ChangeComparison
                change={detail}
                skillName={skillName}
                deptName={deptName}
              />
            </>
          ) : (
            <>
              <div className="permission-history-filter">
                <label>
                  变更类型
                  <select
                    aria-label="变更类型"
                    value={historyType}
                    onChange={(e) => {
                      setHistoryType(e.target.value);
                      setHistoryPage(1);
                    }}
                  >
                    <option value="ALL">全部类型</option>
                    {Object.entries(typeLabels).map(([code, label]) => (
                      <option key={code} value={code}>
                        {label}
                      </option>
                    ))}
                  </select>
                </label>
                <span>共 {history?.total ?? 0} 条</span>
              </div>
              {historyError ? (
                <p className="cap-error" role="alert">
                  {historyError}
                </p>
              ) : !history ? (
                <p className="admin-empty" role="status">
                  正在读取变更记录…
                </p>
              ) : (
                <>
                  <div className="permission-change-list">
                    {history.items.map((change) => (
                      <article key={change.id}>
                        <div>
                          <strong>{change.action}</strong>
                          <time>{formatPermissionTime(change.time)}</time>
                        </div>
                        <p>{change.target}</p>
                        <small>
                          {change.actor} · {change.reason || "未填写原因"}
                        </small>
                        <button
                          className="admin-link"
                          onClick={() => setDetail(change)}
                        >
                          查看详情
                        </button>
                      </article>
                    ))}
                  </div>
                  {!history.items.length && (
                    <p className="admin-empty">暂无匹配的变更记录</p>
                  )}
                  <div className="admin-pagination">
                    <span>第 {historyPage} 页</span>
                    <div>
                      <button
                        aria-label="历史上一页"
                        disabled={historyPage === 1}
                        onClick={() => setHistoryPage(historyPage - 1)}
                      >
                        上一页
                      </button>
                      <button
                        aria-label="历史下一页"
                        disabled={historyPage * history.size >= history.total}
                        onClick={() => setHistoryPage(historyPage + 1)}
                      >
                        下一页
                      </button>
                    </div>
                  </div>
                </>
              )}
            </>
          )}
        </Drawer>
      )}
    </div>
  );
}

function ChangeComparison({
  change,
  skillName,
  deptName,
}: {
  change: Change;
  skillName: (id: string) => string;
  deptName: (id: string) => string;
}) {
  const object = (value: unknown): Record<string, unknown> =>
    value !== null && typeof value === "object" && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : {};
  const before = object(change.before),
    after = object(change.after);
  const modes: Record<string, string> = {
    INHERIT: "跟随部门",
    GRANT: "个人授权",
    DENY: "个人排除",
  };
  const rows: { label: string; before: string; after: string }[] = [];
  const from = object(before.overrides),
    to = object(after.overrides);
  for (const id of new Set([...Object.keys(from), ...Object.keys(to)])) {
    if (from[id] !== to[id])
      rows.push({
        label: skillName(id),
        before: modes[String(from[id] ?? "INHERIT")],
        after: modes[String(to[id] ?? "INHERIT")],
      });
  }
  for (const field of ["role", "status", "departmentIds", "skillId"]) {
    if (JSON.stringify(before[field]) === JSON.stringify(after[field]))
      continue;
    const display = (value: unknown) =>
      value === undefined
        ? "—"
        : field === "role"
          ? value === "1"
            ? "平台管理员"
            : "普通员工"
          : field === "status"
            ? value === "1"
              ? "已停用"
              : "已启用"
            : field === "skillId"
              ? skillName(String(value))
              : Array.isArray(value)
                ? value.map(String).map(deptName).join("、")
                : String(value);
    rows.push({
      label:
        {
          role: "平台角色",
          status: "账号状态",
          departmentIds: "授权部门",
          skillId: "Skill",
        }[field] ?? field,
      before: display(before[field]),
      after: display(after[field]),
    });
  }
  return rows.length ? (
    <table className="permission-preview-table">
      <thead>
        <tr>
          <th>变更项</th>
          <th>变更前</th>
          <th>变更后</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <tr key={row.label}>
            <td>{row.label}</td>
            <td>{row.before}</td>
            <td>{row.after}</td>
          </tr>
        ))}
      </tbody>
    </table>
  ) : (
    <p className="permission-muted-note">
      {change.type === "DIRECTORY"
        ? "通讯录批次处理结果见上方记录。历史不展示手机号或完整推送内容。"
        : "本次记录未包含可对比的字段变更。"}
    </p>
  );
}
