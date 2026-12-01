import { useEffect, useState } from "react";
import { ArrowLeft } from "lucide-react";
import { formatPermissionTime, permissionRequest, type Change, type History } from "../permissions";
import { PermissionDrawer } from "./PermissionDrawer";
const typeLabels: Record<string, string> = {
  USER: "个人权限",
  DEPARTMENT: "部门授权",
  DIRECTORY: "通讯录更新",
};

export function PermissionHistoryDrawer({ onClose, skillName, deptName }: {
  onClose: () => void; skillName: (id: string) => string; deptName: (id: string) => string;
}) {
  const [historyType, setHistoryType] = useState("ALL");
  const [historyPage, setHistoryPage] = useState(1);
  const [history, setHistory] = useState<History | null>(null);
  const [historyError, setHistoryError] = useState("");
  const [detail, setDetail] = useState<Change | null>(null);
  useEffect(() => {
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
  }, [historyType, historyPage]);

  return (
  <PermissionDrawer
    title={detail ? "变更详情" : "变更记录"}
    subtitle={
      detail
        ? (typeLabels[detail.type] ?? detail.type) +
          " · " +
          formatPermissionTime(detail.time)
        : undefined
    }
    close={() => {
      onClose();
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
          onClick={() => onClose()}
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
  </PermissionDrawer>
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
