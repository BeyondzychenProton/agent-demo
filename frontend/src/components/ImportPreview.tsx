import { useEffect, useState } from "react";
import { ArrowLeft, Box } from "lucide-react";
import { apiFetch } from "@/auth/api";
import { SkillDialog } from "./SkillDialog";
import { releaseLabel } from "./skillManagement";

type Check = {
  ruleKey: string;
  level: string;
  result: string;
  message: string;
  acknowledge: boolean;
};
type Dependency = {
  sourceKey: string;
  capabilityKey: string | null;
  required: boolean;
  gate: string | null;
  targetKind: string | null;
  targetProviderKey: string | null;
  targetToolKey: string | null;
  mappingState: string | null;
  reason: string | null;
};
type ImportView = {
  id: string;
  revision: string;
  state: string;
  step: string;
  filename: string;
  sourceAvailable: boolean;
  configuration: {
    targetName: string | null;
    entryPolicy: string | null;
    contentPolicy: string | null;
    visibleScope: string | null;
    ownerDeptId: number | null;
  } | null;
  package: {
    name: string | null;
    version: string | null;
    fileCount: number;
  } | null;
  checks: Check[];
  dependencies: Dependency[];
  canConfirm: boolean;
  targetExists: boolean;
  blockers: {
    code: string;
    sourceKey: string | null;
    ruleKey: string | null;
    message: string;
  }[];
  result: {
    versionId: string;
    skillName: string;
    versionState: string;
    platformVersion: string | null;
    warnings: string[];
  } | null;
};
type VersionView = {
  id: string;
  revision: string;
  skillName: string;
  versionNo: string | null;
  packageVersion: string | null;
  platformVersion: string | null;
  state: string;
  description: string;
  content: string;
  displayName: string | null;
  files: {
    id: string;
    path: string;
    kind: string;
    byteSize: number;
    textPreviewAvailable: boolean;
  }[];
  dependencies: Dependency[];
};
type Overview = {
  item: {
    status: string | null;
    ownerName: string | null;
    ownerId: string | null;
    currentVersionId: string | null;
    platformVersion: string | null;
    versionNo: number | null;
  };
  current: VersionView | null;
};

type Failure = {
  status: number;
  message: string;
  code?: string;
  details?: Record<string, unknown>;
};

async function readFailure(response: Response): Promise<Failure> {
  try {
    const body = (await response.json()) as {
      error?: string;
      code?: string;
      details?: Record<string, unknown>;
    };
    return {
      status: response.status,
      message: body.error || `请求失败（${response.status}）`,
      code: body.code,
      details: body.details,
    };
  } catch {
    return {
      status: response.status,
      message: `请求失败（${response.status}）`,
    };
  }
}

async function requestJson<T>(input: string, init?: RequestInit): Promise<T> {
  const response = await apiFetch(input, init);
  if (!response.ok) throw await readFailure(response);
  return response.json() as Promise<T>;
}

function failureMessage(error: unknown) {
  if (
    typeof error === "object" &&
    error &&
    "message" in error &&
    typeof error.message === "string"
  )
    return error.message;
  return "请求失败";
}

function toolStatus(row: Dependency) {
  if (row.mappingState === "CONFIRMED" && row.targetKind !== "UNRESOLVED")
    return { label: "已关联", tone: "ok" as const };
  if (row.mappingState === "PENDING")
    return { label: "未匹配", tone: "warn" as const };
  return { label: "未匹配", tone: "warn" as const };
}

export function ImportPreview({
  id,
  onClose,
  onPublished,
}: {
  id: string;
  onClose: () => void;
  onPublished: (versionId: string) => void;
}) {
  const [batch, setBatch] = useState<ImportView | null>(null);
  const [version, setVersion] = useState<VersionView | null>(null);
  const [overview, setOverview] = useState<Overview | null>(null);
  const [notice, setNotice] = useState("导入预览已生成，请核对后保存或发布");
  const [busy, setBusy] = useState(false);
  const [publishOpen, setPublishOpen] = useState(false);
  const [platformVersion, setPlatformVersion] = useState("");
  const [source, setSource] = useState("");
  const [sourceOpen, setSourceOpen] = useState(false);

  useEffect(() => {
    let cancelled = false;
    void (async () => {
      try {
        const view = await requestJson<ImportView>(
          `/api/admin/skill-imports/${id}`,
        );
        if (cancelled) return;
        setBatch(view);
        if (view.result?.versionId) {
          const next = await requestJson<VersionView>(
            `/api/admin/skill-versions/${view.result.versionId}`,
          );
          if (cancelled) return;
          setVersion(next);
          setPlatformVersion(next.platformVersion || "");
          const data = await requestJson<Overview>(
            `/api/admin/skills/${encodeURIComponent(next.skillName)}/overview`,
          );
          if (!cancelled) setOverview(data);
        }
      } catch (error) {
        if (!cancelled) setNotice(failureMessage(error));
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [id]);

  async function run(action: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    try {
      await action();
    } catch (error) {
      setNotice(failureMessage(error));
    } finally {
      setBusy(false);
    }
  }

  async function showSource() {
    if (!version) return;
    const entry = version.files.find((file) => file.kind === "SKILL");
    if (!entry) {
      setNotice("此版本没有保留入口原文。");
      return;
    }
    const response = await apiFetch(
      `/api/admin/skill-versions/${version.id}/files/${entry.id}`,
    );
    if (!response.ok) throw await readFailure(response);
    setSource(await response.text());
    setSourceOpen(true);
  }

  async function confirmImport() {
    if (!batch) return;
    const next = await requestJson<ImportView>(
      `/api/admin/skill-imports/${batch.id}/confirm`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          revision: batch.revision,
          acknowledgeExisting: batch.targetExists,
          acknowledgedRuleKeys: (batch.checks || [])
            .filter((check) => check.acknowledge)
            .map((check) => check.ruleKey),
        }),
      },
    );
    setBatch(next);
    if (next.result?.versionId) {
      const draft = await requestJson<VersionView>(
        `/api/admin/skill-versions/${next.result.versionId}`,
      );
      setVersion(draft);
      setPlatformVersion(draft.platformVersion || "");
      setOverview(
        await requestJson<Overview>(
          `/api/admin/skills/${encodeURIComponent(draft.skillName)}/overview`,
        ),
      );
      setNotice("草稿已生成，可继续发布");
    }
  }

  async function publish() {
    let current = version;
    if (!current && batch && batch.state !== "CONFIRMED") {
      await confirmImport();
      return;
    }
    if (!current) return;
    const published = await requestJson<{
      platformVersion: string;
      runtimeStatus: string;
    }>(`/api/admin/skill-versions/${current.id}/publish`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        revision: current.revision,
        platformVersion,
        acknowledgedRuleKeys: [],
      }),
    });
    setPublishOpen(false);
    setNotice(
      published.runtimeStatus === "1"
        ? `已发布 ${published.platformVersion}。当前仍为停用状态，请回列表启用。`
        : `已发布 ${published.platformVersion}。`,
    );
    onPublished(current.id);
  }

  const name =
    version?.displayName ||
    version?.skillName ||
    batch?.configuration?.targetName ||
    batch?.package?.name ||
    batch?.filename ||
    "Skill";
  const skillId =
    version?.skillName ||
    batch?.configuration?.targetName ||
    batch?.package?.name ||
    "—";
  const packageVersion =
    version?.packageVersion || batch?.package?.version || "—";
  const currentRelease = overview?.current
    ? releaseLabel(overview.current)
    : "尚未发布";
  const entryFile =
    version?.files.find((file) => file.kind === "SKILL")?.path || "SKILL.md";
  const fileCount = version?.files.length ?? batch?.package?.fileCount ?? 0;
  const dependencies = version?.dependencies || batch?.dependencies || [];
  const owner =
    overview?.item.ownerName ||
    (overview?.item.ownerId ? `用户 #${overview.item.ownerId}` : "系统管理员");
  const description = version?.description || "";
  const pending = !version || version.state === "DRAFT";

  return (
    <div className="capability skill-import-preview">
      <div className="cap-detail-heading skill-preview-heading">
        <div className="skill-preview-title">
          <button
            className="cap-back"
            type="button"
            disabled={busy}
            onClick={onClose}
          >
            <ArrowLeft size={15} />
            返回列表
          </button>
          <div className="skill-preview-name">
            <span className="skill-preview-icon">
              <Box size={22} />
            </span>
            <div>
              <h2>
                {name}
                {pending && (
                  <span className="skill-pending-badge">待确认导入</span>
                )}
              </h2>
              <p>
                {skillId} / {currentRelease} / 负责人 {owner}
              </p>
            </div>
          </div>
        </div>
      </div>

      {notice && (
        <div className="skill-toast" role="status">
          {notice}
        </div>
      )}

      {!batch ? (
        <p className="admin-empty">正在读取导入预览…</p>
      ) : (
        <>
          <section className="admin-card cap-panel skill-preview-card">
            <div className="skill-tools-head">
              <h3>Skill 详情</h3>
              {pending && (
                <span className="skill-pending-chip">待确认导入</span>
              )}
            </div>
            <dl className="skill-preview-meta">
              <div>
                <dt>Skill 名称</dt>
                <dd>{name}</dd>
              </div>
              <div>
                <dt>Skill 标识</dt>
                <dd>{skillId}</dd>
              </div>
              <div>
                <dt>源包版本</dt>
                <dd>{packageVersion}</dd>
              </div>
              <div>
                <dt>当前发布版本</dt>
                <dd>{currentRelease}</dd>
              </div>
              <div>
                <dt>入口文件</dt>
                <dd>{entryFile}</dd>
              </div>
              <div>
                <dt>包内文件</dt>
                <dd>
                  {fileCount} 个{" "}
                  {version && (
                    <button
                      className="admin-link"
                      type="button"
                      disabled={busy}
                      onClick={() => void run(showSource)}
                    >
                      查看原文
                    </button>
                  )}
                </dd>
              </div>
            </dl>
            <div className="skill-preview-desc">
              <h4>描述</h4>
              <p>{description || "暂无描述"}</p>
            </div>
          </section>

          {(batch.blockers || []).map((blocker) => (
            <p
              className="cap-error"
              key={`${blocker.code}-${blocker.sourceKey || blocker.ruleKey}`}
            >
              {blocker.message}
            </p>
          ))}

          <section className="admin-card cap-panel skill-preview-card">
            <div className="skill-tools-head">
              <h3>工具信息</h3>
              <span>{dependencies.length} 项</span>
            </div>
            {dependencies.length ? (
              <div className="admin-table-scroll">
                <table className="cap-table skill-tools-table">
                  <thead>
                    <tr>
                      <th>工具</th>
                      <th>操作类型</th>
                      <th>描述</th>
                      <th>关联状态</th>
                    </tr>
                  </thead>
                  <tbody>
                    {dependencies.map((row) => {
                      const status = toolStatus(row);
                      return (
                        <tr key={row.sourceKey}>
                          <td>
                            <strong>{row.sourceKey}</strong>
                            <small>
                              {row.targetProviderKey && row.targetToolKey
                                ? `${row.targetProviderKey} / ${row.targetToolKey}`
                                : "尚未关联"}
                            </small>
                          </td>
                          <td>
                            <span
                              className={`skill-tool-tag ${row.required ? "write" : "read"}`}
                            >
                              {row.required ? "必需" : "可选"}
                            </span>
                          </td>
                          <td>{row.capabilityKey || row.reason || "—"}</td>
                          <td>
                            <span
                              className={`skill-tool-status ${status.tone}`}
                            >
                              {status.label}
                            </span>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            ) : (
              <p className="admin-empty">暂无工具信息</p>
            )}
          </section>
        </>
      )}

      <div className="skill-preview-footer">
        <span>
          {version?.state === "DRAFT"
            ? "识别完成，尚未保存"
            : batch?.state === "CONFIRMED"
              ? "已确认导入"
              : "导入预览已生成，请核对后确认"}
        </span>
        <div>
          <button
            className="cap-secondary"
            type="button"
            disabled={busy}
            onClick={onClose}
          >
            返回列表
          </button>
          {!version && batch && batch.state !== "CONFIRMED" && (
            <button
              className="cap-primary"
              type="button"
              disabled={busy || !batch.canConfirm}
              onClick={() => void run(confirmImport)}
            >
              {busy ? "处理中…" : "确认导入"}
            </button>
          )}
          {version?.state === "DRAFT" && (
            <button
              className="cap-primary"
              type="button"
              disabled={busy}
              onClick={() => setPublishOpen(true)}
            >
              发布
            </button>
          )}
        </div>
      </div>

      {sourceOpen && (
        <SkillDialog
          title="查看包原文 · 只读"
          onClose={() => setSourceOpen(false)}
        >
          <pre className="cap-source">{source}</pre>
        </SkillDialog>
      )}
      {publishOpen && (
        <SkillDialog
          title="发布新版本"
          busy={busy}
          onClose={() => setPublishOpen(false)}
          footer={
            <>
              <button
                className="cap-secondary"
                type="button"
                disabled={busy}
                onClick={() => setPublishOpen(false)}
              >
                取消
              </button>
              <button
                className="cap-primary"
                type="button"
                disabled={busy || !/^\d+\.\d+\.\d+$/.test(platformVersion)}
                onClick={() => void run(publish)}
              >
                {busy ? "处理中…" : "确认发布"}
              </button>
            </>
          }
        >
          <p>发布将更新当前生效版本；首次发布默认停用。</p>
          <div className="cap-form">
            <label>
              平台版本
              <input
                aria-label="平台版本"
                value={platformVersion}
                placeholder="1.0.0"
                disabled={busy}
                onChange={(event) => setPlatformVersion(event.target.value)}
              />
            </label>
          </div>
        </SkillDialog>
      )}
    </div>
  );
}
