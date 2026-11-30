import { useEffect, useState } from "react";
import { SkillDialog } from "./SkillDialog";
import { packageRequest, skillDate } from "./skillPackages";

type Operation = {
  id: string | number;
  skillName: string;
  versionId: string | number | null;
  action: string;
  actorName: string;
  beforeJson: string | null;
  afterJson: string | null;
  gmtCreate: string;
};
type Page = { items: Operation[]; total: number; size: number };
const actions: Record<string, string> = {
  IMPORTED: "导入 Skill 草稿",
  PUBLISHED: "发布版本",
  ENABLED: "启用 Skill",
  DISABLED: "停用 Skill",
  ARCHIVED: "删除 Skill",
  RESTORED: "恢复 Skill",
};
const format = (value: string | null) => {
  try {
    return JSON.stringify(JSON.parse(value || "null"), null, 2);
  } catch {
    return value || "暂无配置";
  }
};

export function SkillChanges({ onClose }: { onClose: () => void }) {
  const [page, setPage] = useState(1);
  const [result, setResult] = useState<Page | null>(null);
  const [error, setError] = useState("");
  const [selected, setSelected] = useState<Operation | null>(null);
  useEffect(() => {
    let active = true;
    setResult(null);
    setError("");
    void packageRequest<Page>(
      `/api/admin/skill-packages/operations?page=${page}&size=20`,
    )
      .then((value) => {
        if (active) setResult(value);
      })
      .catch((error: unknown) => {
        if (active)
          setError(error instanceof Error ? error.message : "读取变更记录失败");
      });
    return () => {
      active = false;
    };
  }, [page]);
  return (
    <div className="skill-detailview skill-changes">
      <header className="skill-page-heading">
        <div>
          <h2>变更记录</h2>
          <p>查看各 Skill 的导入、发布及启停记录。</p>
        </div>
        <button className="cap-secondary" onClick={onClose}>
          返回列表
        </button>
      </header>
      {error && (
        <p role="alert" className="cap-error">
          {error}
        </p>
      )}
      <div className="admin-card admin-table-card">
        <div className="admin-table-scroll">
          <table>
            <thead>
              <tr>
                <th>变更时间</th>
                <th>Skill 名称 / 标识</th>
                <th>变更内容</th>
                <th>操作者</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {result?.items.map((row) => (
                <tr key={row.id}>
                  <td>{skillDate(row.gmtCreate)}</td>
                  <td>
                    <strong>{row.skillName}</strong>
                  </td>
                  <td>{actions[row.action] || row.action}</td>
                  <td>{row.actorName}</td>
                  <td>
                    <button
                      className="admin-link"
                      onClick={() => setSelected(row)}
                    >
                      查看变更
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {!result && !error && <p className="admin-empty">正在读取变更记录…</p>}
        {result?.items.length === 0 && (
          <p className="admin-empty">暂无变更记录</p>
        )}
        <div className="admin-pagination">
          <span>共 {result?.total ?? 0} 条记录</span>
          <div>
            <button disabled={page === 1} onClick={() => setPage(page - 1)}>
              上一页
            </button>
            <span>{page}</span>
            <button
              disabled={!result || page * result.size >= result.total}
              onClick={() => setPage(page + 1)}
            >
              下一页
            </button>
          </div>
        </div>
      </div>
      {selected && (
        <SkillDialog
          drawer
          title="变更详情"
          onClose={() => setSelected(null)}
          footer={
            <button className="cap-secondary" onClick={() => setSelected(null)}>
              关闭
            </button>
          }
        >
          <p>
            {selected.skillName} · {actions[selected.action] || selected.action}{" "}
            · {selected.actorName}
          </p>
          <p>{skillDate(selected.gmtCreate)}</p>
          <h3>变更前</h3>
          <pre className="skill-json">{format(selected.beforeJson)}</pre>
          <h3>变更后</h3>
          <pre className="skill-json">{format(selected.afterJson)}</pre>
        </SkillDialog>
      )}
    </div>
  );
}
