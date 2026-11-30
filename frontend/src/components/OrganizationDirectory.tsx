import { useEffect, useMemo, useState } from "react";
import {
  Building2,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Folder,
  Info,
  RefreshCw,
  Search,
  Users,
} from "lucide-react";
import { apiFetch } from "@/auth/api";
import { formatPermissionTime } from "./permissions";

export type Department = {
  id: string;
  parentId: string | null;
  name: string;
  status: string;
};
export type Post = { postId: string; postCode: string; postName: string };
export type Member = {
  id: string;
  departmentId: string | null;
  account: string;
  name: string;
  email: string | null;
  posts?: Post[];
  status: string;
  employeeNo?: string | null;
  employmentStatus?: string | null;
  groups?: string[];
  appUserId?: string | null;
  role?: string;
  accountStatus?: string;
  skillCount?: number;
};
export type Directory = { departments: Department[]; users: Member[] };
const COMPANY_NAME = "海卓云智";

function indexDirectory({ departments, users }: Directory) {
  const byId = new Map(departments.map((d) => [d.id, d]));
  const children = new Map<string, Department[]>();
  for (const d of departments)
    children.set(d.parentId ?? "", [
      ...(children.get(d.parentId ?? "") ?? []),
      d,
    ]);
  const tree: { department: Department; depth: number; ancestors: string[] }[] =
    [];
  const visited = new Set<string>();
  function visit(root: Department) {
    const stack = [{ department: root, depth: 0, ancestors: [] as string[] }];
    while (stack.length) {
      const node = stack.pop()!;
      if (visited.has(node.department.id)) continue;
      visited.add(node.department.id);
      tree.push(node);
      for (const child of (children.get(node.department.id) ?? [])
        .slice()
        .reverse())
        stack.push({
          department: child,
          depth: node.depth + 1,
          ancestors: [...node.ancestors, node.department.id],
        });
    }
  }
  for (const d of departments)
    if (!d.parentId || !byId.has(d.parentId)) visit(d);
  for (const d of departments) visit(d);
  const membersByDepartment = new Map<string, Member[]>();
  const activeCountByDepartment = new Map<string, number>();
  let activeMemberCount = 0;
  for (const member of users) {
    const active = member.status === "0" && member.accountStatus !== "1";
    if (active) activeMemberCount++;
    let id = member.departmentId;
    const counted = new Set<string>();
    while (id && byId.has(id) && !counted.has(id)) {
      counted.add(id);
      membersByDepartment.set(id, [
        ...(membersByDepartment.get(id) ?? []),
        member,
      ]);
      if (active)
        activeCountByDepartment.set(
          id,
          (activeCountByDepartment.get(id) ?? 0) + 1,
        );
      id = byId.get(id)!.parentId;
    }
  }
  return {
    byId,
    tree,
    children,
    membersByDepartment,
    activeCountByDepartment,
    activeMemberCount,
  };
}

type Props = {
  value?: Directory;
  lastSyncAt?: string | null;
  refreshing?: boolean;
  onRefresh?: () => void;
  onMapping?: () => void;
  onAuthorize?: () => void;
  onDirectory?: (value: Directory) => void;
  onMember?: (member: Member) => void;
  onDepartment?: (id: string) => void;
};
export function OrganizationDirectory({
  value,
  lastSyncAt,
  refreshing,
  onRefresh,
  onMapping,
  onAuthorize,
  onDirectory,
  onMember,
  onDepartment,
}: Props) {
  const [result, setResult] = useState<Directory | null>(value ?? null);
  const [loading, setLoading] = useState(!value);
  const [error, setError] = useState("");
  const [request, setRequest] = useState(0);
  const [departmentId, setDepartmentId] = useState("");
  const [group, setGroup] = useState("");
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [companyExpanded, setCompanyExpanded] = useState(true);
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState("");
  const [role, setRole] = useState("");
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(10);
  useEffect(() => {
    if (value) {
      setResult(value);
      setLoading(false);
      setError("");
      onDirectory?.(value);
      return;
    }
    const controller = new AbortController();
    setLoading(true);
    setError("");
    void apiFetch("/api/admin/directory", { signal: controller.signal })
      .then((response) => {
        if (!response.ok)
          throw new Error(
            response.status === 403
              ? "需要平台管理员权限"
              : "组织通讯录加载失败",
          );
        return response.json() as Promise<Directory>;
      })
      .then((data) => {
        if (controller.signal.aborted) return;
        setResult(data);
        onDirectory?.(data);
        setLoading(false);
      })
      .catch((cause: Error) => {
        if (!controller.signal.aborted) {
          setError(cause.message);
          setLoading(false);
        }
      });
    return () => controller.abort();
  }, [value, request]);
  useEffect(() => {
    if (
      result &&
      departmentId &&
      !result.departments.some((d) => d.id === departmentId)
    ) {
      setDepartmentId("");
      onDepartment?.("");
    }
  }, [result, departmentId]);
  const directory = useMemo(
    () => (result ? indexDirectory(result) : null),
    [result],
  );
  const groups = useMemo(
    () => [
      ...new Set(result?.users.flatMap((user) => user.groups ?? []) ?? []),
    ],
    [result],
  );
  if (!result || !directory || error)
    return (
      <div className="admin-card admin-empty" role="status">
        {loading ? "正在加载组织通讯录…" : error}
        {error && (
          <button
            className="admin-link"
            onClick={() => setRequest(request + 1)}
          >
            重试
          </button>
        )}
      </div>
    );
  const search = query.trim().toLowerCase();
  const members = group
    ? result.users.filter((user) => user.groups?.includes(group))
    : departmentId
      ? (directory.membersByDepartment.get(departmentId) ?? [])
      : result.users;
  const filtered = members.filter(
    (member) =>
      (!status || (member.accountStatus ?? member.status) === status) &&
      (!role || member.role === role) &&
      [
        member.name,
        member.employeeNo,
        member.id,
        member.account,
        member.email,
        ...(member.posts ?? []).flatMap((post) => [
          post.postName,
          post.postCode,
          post.postId,
        ]),
      ].some((text) => text?.toLowerCase().includes(search)),
  );
  const pages = Math.max(1, Math.ceil(filtered.length / size));
  const current = Math.min(page, pages - 1),
    first = current * size;
  function selectDepartment(id: string) {
    setDepartmentId(id);
    setGroup("");
    onDepartment?.(id);
    setPage(0);
  }
  function refresh() {
    if (onRefresh) onRefresh();
    else setRequest(request + 1);
  }
  return (
    <div className="admin-workspace permission-directory">
      <section className="admin-org admin-card">
        <div className="permission-org-heading">
          <h2>组织架构</h2>
          <span title="人数仅统计已启用成员，包含下级部门">
            <Info size={14} />
          </span>
        </div>
        <div className="permission-org-tree">
          <div
            className={
              "permission-org-node " +
              (!departmentId && !group ? "selected" : "")
            }
          >
            <button
              className="permission-tree-toggle"
              aria-label={(companyExpanded ? "收起" : "展开") + COMPANY_NAME}
              aria-expanded={companyExpanded}
              onClick={() => setCompanyExpanded(!companyExpanded)}
            >
              {companyExpanded ? (
                <ChevronDown size={12} />
              ) : (
                <ChevronRight size={12} />
              )}
            </button>
            <button onClick={() => selectDepartment("")}>
              <span>
                <Building2 size={14} />
                {COMPANY_NAME}
              </span>
              <span>{directory.activeMemberCount} 位</span>
            </button>
          </div>
          {companyExpanded &&
            directory.tree
              .filter((node) =>
                node.ancestors.every((id) => !collapsed.has(id)),
              )
              .map(({ department, depth }) => (
                <div
                  key={department.id}
                  className={
                    "permission-org-node " +
                    (departmentId === department.id ? "selected" : "")
                  }
                  style={{ paddingInlineStart: Math.min(depth + 1, 6) * 12 }}
                >
                  {directory.children.has(department.id) ? (
                    <button
                      className="permission-tree-toggle"
                      aria-label={
                        (collapsed.has(department.id) ? "展开" : "收起") +
                        department.name
                      }
                      onClick={() =>
                        setCollapsed((old) => {
                          const next = new Set(old);
                          if (next.has(department.id))
                            next.delete(department.id);
                          else next.add(department.id);
                          return next;
                        })
                      }
                    >
                      {collapsed.has(department.id) ? (
                        <ChevronRight size={12} />
                      ) : (
                        <ChevronDown size={12} />
                      )}
                    </button>
                  ) : (
                    <span className="permission-tree-spacer" />
                  )}
                  <button onClick={() => selectDepartment(department.id)}>
                    <span>
                      <Folder size={13} />
                      {department.name}
                      {department.status === "1" && <small>已停用</small>}
                    </span>
                    <span>
                      {directory.activeCountByDepartment.get(department.id) ??
                        0}{" "}
                      位
                    </span>
                  </button>
                </div>
              ))}
        </div>
        <div className="permission-groups">
          <small>人员分组</small>
          {groups.length ? (
            groups.map((name) => (
              <button
                key={name}
                className={group === name ? "selected" : ""}
                onClick={() => {
                  setGroup(name);
                  setDepartmentId("");
                  onDepartment?.("");
                  setPage(0);
                }}
              >
                <span>
                  <Users size={14} />
                  {name}
                </span>
                <span>
                  {
                    result.users.filter(
                      (u) =>
                        u.groups?.includes(name) &&
                        (u.accountStatus ?? u.status) === "0",
                    ).length
                  }
                </span>
              </button>
            ))
          ) : (
            <p>暂无来源分组</p>
          )}
        </div>
        <div className="permission-sync">
          <strong>通讯录随满天星 OA 更新</strong>
          <small>最近更新 {formatPermissionTime(lastSyncAt ?? null)}</small>
          <div>
            <button className="admin-link" onClick={onMapping}>
              字段映射
            </button>
            <button
              className="admin-link"
              aria-label="刷新通讯录"
              disabled={refreshing || loading}
              onClick={refresh}
            >
              <RefreshCw size={12} />
              {refreshing ? "刷新中…" : "刷新"}
            </button>
          </div>
        </div>
      </section>
      <section className="admin-members admin-card admin-table-card">
        <div className="permission-members-heading">
          <div>
            <h2>
              {group || directory.byId.get(departmentId)?.name || "全部成员"}
            </h2>
            <span>{members.length} 人</span>
          </div>
          <button className="cap-secondary" onClick={onAuthorize}>
            按部门授权
          </button>
        </div>
        <div className="admin-filters permission-member-filters">
          <label className="admin-search">
            <Search size={15} />
            <input
              value={query}
              onChange={(e) => {
                setQuery(e.target.value);
                setPage(0);
              }}
              placeholder="搜索姓名或工号"
              aria-label="搜索成员"
            />
          </label>
          <label className="admin-select">
            <select
              aria-label="筛选角色"
              value={role}
              onChange={(e) => {
                setRole(e.target.value);
                setPage(0);
              }}
            >
              <option value="">全部角色</option>
              <option value="1">平台管理员</option>
              <option value="0">普通员工</option>
            </select>
            <ChevronDown size={13} />
          </label>
          <label className="admin-select">
            <select
              aria-label="筛选状态"
              value={status}
              onChange={(e) => {
                setStatus(e.target.value);
                setPage(0);
              }}
            >
              <option value="">全部状态</option>
              <option value="0">已启用</option>
              <option value="1">已停用</option>
            </select>
            <ChevronDown size={13} />
          </label>
          <button
            className="admin-reset"
            onClick={() => {
              setQuery("");
              setRole("");
              setStatus("");
              setPage(0);
            }}
          >
            重置
          </button>
        </div>
        <div className="admin-table-scroll">
          <table>
            <thead>
              <tr>
                <th>姓名</th>
                <th>所属部门</th>
                <th>岗位</th>
                <th>平台角色</th>
                <th>账号状态</th>
                <th>Skill 授权</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {filtered.slice(first, first + size).map((member) => (
                <tr key={member.id}>
                  <td>
                    <div className="permission-member-name">
                      <span>{member.name.slice(0, 1)}</span>
                      <div>
                        <strong title={member.account + " · " + member.id}>
                          {member.name}
                        </strong>
                        {member.employeeNo && (
                          <small>{member.employeeNo}</small>
                        )}
                      </div>
                    </div>
                  </td>
                  <td>
                    {member.departmentId
                      ? (directory.byId.get(member.departmentId)?.name ??
                        "部门暂不可用")
                      : "未分配"}
                  </td>
                  <td>
                    {member.posts?.length
                      ? member.posts.map((post) => (
                          <div
                            key={post.postId}
                            title={post.postCode + " · " + post.postId}
                          >
                            {post.postName}
                          </div>
                        ))
                      : "未分配"}
                  </td>
                  <td>
                    {member.role === "1" ? (
                      <span className="permission-role-badge">平台管理员</span>
                    ) : member.role === "0" ? (
                      "普通员工"
                    ) : (
                      "—"
                    )}
                  </td>
                  <td>
                    <span
                      className={
                        "permission-account-status " +
                        ((member.accountStatus ?? member.status) === "0"
                          ? "admin-green"
                          : "admin-muted")
                      }
                    >
                      <i />
                      {(member.accountStatus ?? member.status) === "0"
                        ? "已启用"
                        : "已停用"}
                    </span>
                  </td>
                  <td>
                    {member.skillCount ? (
                      <button
                        className="admin-link"
                        onClick={() => onMember?.(member)}
                      >
                        {member.skillCount} 项
                      </button>
                    ) : (
                      "—"
                    )}
                  </td>
                  <td>
                    <button
                      className="admin-link"
                      disabled={value !== undefined && !member.appUserId}
                      onClick={() => onMember?.(member)}
                    >
                      配置权限
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {!filtered.length && (
            <p className="admin-empty">
              {result.users.length ? "没有找到匹配的成员" : "暂无同步成员"}
            </p>
          )}
        </div>
        <div className="admin-pagination">
          <span>
            共 {filtered.length} 人，显示 {filtered.length ? first + 1 : 0}–
            {Math.min(first + size, filtered.length)} 人
          </span>
          <div>
            <select
              aria-label="每页人数"
              value={size}
              onChange={(e) => {
                setSize(Number(e.target.value));
                setPage(0);
              }}
            >
              {[10, 20, 50].map((n) => (
                <option key={n} value={n}>
                  {n} 条 / 页
                </option>
              ))}
            </select>
            <button
              aria-label="上一页"
              disabled={!current}
              onClick={() => setPage(current - 1)}
            >
              <ChevronLeft size={13} />
            </button>
            {Array.from(
              { length: Math.min(pages, 5) },
              (_, i) =>
                Math.min(Math.max(current - 2, 0), Math.max(pages - 5, 0)) + i,
            ).map((n) => (
              <button
                className={current === n ? "current" : ""}
                key={n}
                aria-label={"第 " + (n + 1) + " 页"}
                aria-current={current === n ? "page" : undefined}
                onClick={() => setPage(n)}
              >
                {n + 1}
              </button>
            ))}
            <button
              aria-label="下一页"
              disabled={current + 1 >= pages}
              onClick={() => setPage(current + 1)}
            >
              <ChevronRight size={13} />
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}
