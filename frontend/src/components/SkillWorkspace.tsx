import { useEffect, useRef, useState } from "react";
import { ArrowLeft, Box } from "lucide-react";
import { apiFetch } from "@/auth/api";
import { SkillCatalog } from "./SkillCatalog";
import { SkillImportModal } from "./SkillImportModal";
import { SkillDialog } from "./SkillDialog";
import { SkillChanges } from "./SkillChanges";
import {
  packageRequest,
  postJson,
  skillDate,
  type PackageView,
} from "./skillPackages";
import "./skillWorkspace.css";

type Route = {
  kind: "list" | "import" | "detail" | "version" | "changes";
  id: string;
  draft?: boolean;
};
function readRoute(): Route {
  const p = new URLSearchParams(location.search);
  if (p.has("changes")) return { kind: "changes", id: "" };
  if (p.get("import") && p.get("import") !== "new")
    return { kind: "import", id: p.get("import")! };
  if (p.get("skill"))
    return {
      kind: "detail",
      id: p.get("skill")!,
      draft: p.get("draft") === "1",
    };
  if (p.get("version")) return { kind: "version", id: p.get("version")! };
  return { kind: "list", id: "" };
}

export function SkillWorkspace() {
  const [route, setRoute] = useState<Route>(readRoute);
  const [view, setView] = useState<PackageView | null>(null);
  const [importOpen, setImportOpen] = useState(
    () => new URLSearchParams(location.search).get("import") === "new",
  );
  const [uploadError, setUploadError] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [publishOpen, setPublishOpen] = useState(false);
  const [restoreView, setRestoreView] = useState<PackageView | null>(null);
  const [restoredRevision, setRestoredRevision] = useState<string | null>(null);
  const [sourceOpen, setSourceOpen] = useState(false);
  const [sourcePath, setSourcePath] = useState("");
  const [sourceText, setSourceText] = useState("");
  const [sourceError, setSourceError] = useState("");
  const uploadKey = useRef<{ file: File; key: string } | null>(null);
  const cache = useRef<PackageView | null>(null);

  function go(next: Route, data: PackageView | null = null) {
    const url = new URL(location.href);
    for (const key of ["import", "version", "draft", "skill", "changes"])
      url.searchParams.delete(key);
    if (next.kind === "import") url.searchParams.set("import", next.id);
    if (next.kind === "detail") {
      url.searchParams.set("skill", next.id);
      if (next.draft) url.searchParams.set("draft", "1");
    }
    if (next.kind === "version") url.searchParams.set("version", next.id);
    if (next.kind === "changes") url.searchParams.set("changes", "1");
    history.pushState(null, "", url.pathname + url.search + url.hash);
    cache.current = data;
    setView(data);
    setError("");
    setRoute(next);
  }
  const close = () => {
    setPublishOpen(false);
    setRestoredRevision(null);
    go({ kind: "list", id: "" });
  };
  useEffect(() => {
    const listener = () => {
      cache.current = null;
      setView(null);
      setError("");
      setRestoredRevision(null);
      setRoute(readRoute());
    };
    window.addEventListener("popstate", listener);
    return () => window.removeEventListener("popstate", listener);
  }, []);
  useEffect(() => {
    if (route.kind === "list" || route.kind === "changes") return;
    let active = true;
    const url =
      route.kind === "import"
        ? `/api/admin/skill-packages/imports/${route.id}`
        : route.kind === "version"
          ? `/api/admin/skill-packages/versions/${route.id}`
          : `/api/admin/skill-packages/${encodeURIComponent(route.id)}/detail?draft=${Boolean(route.draft)}`;
    const result = cache.current
      ? Promise.resolve(cache.current)
      : packageRequest<PackageView>(url);
    void result
      .then((data) => {
        if (!active) return;
        setView(data);
        if (
          route.kind === "import" &&
          data.archive.archived &&
          restoredRevision !== data.archive.revision
        )
          setRestoreView(data);
      })
      .catch((error: unknown) => {
        if (active)
          setError(error instanceof Error ? error.message : "读取详情失败");
      });
    return () => {
      active = false;
    };
  }, [route]);

  async function upload(file: File) {
    setBusy(true);
    setUploadError("");
    // 同一文件重试复用幂等键，换文件才建立新的导入批次。
    if (uploadKey.current?.file !== file)
      uploadKey.current = { file, key: crypto.randomUUID() };
    const body = new FormData();
    body.set("file", file);
    try {
      const data = await packageRequest<PackageView>(
        "/api/admin/skill-packages",
        {
          method: "POST",
          headers: { "Idempotency-Key": uploadKey.current.key },
          body,
        },
      );
      if (data.archive.archived) setRestoreView(data);
      else {
        setImportOpen(false);
        go({ kind: "import", id: data.importId! }, data);
      }
    } catch (error) {
      setUploadError(error instanceof Error ? error.message : "导入失败");
    } finally {
      setBusy(false);
    }
  }

  async function commit(publish: boolean) {
    if (!view || busy) return;
    setBusy(true);
    setError("");
    try {
      // 预览确认才写入草稿；归档恢复确认绑定具体归档版本，避免恢复过期状态。
      const data =
        view.state === "PREVIEW"
          ? await packageRequest<PackageView>(
              `/api/admin/skill-packages/imports/${view.importId}/commit`,
              postJson({
                revision: view.revision,
                restoreArchived: restoredRevision === view.archive.revision,
                archiveRevision: view.archive.revision,
                publish,
              }),
            )
          : await packageRequest<PackageView>(
              `/api/admin/skill-packages/versions/${view.versionId}/publish`,
              postJson({ revision: view.revision }),
            );
      setPublishOpen(false);
      if (publish) go({ kind: "version", id: data.versionId! }, data);
      else close();
    } catch (error) {
      setPublishOpen(false);
      setError(error instanceof Error ? error.message : "提交失败");
    } finally {
      setBusy(false);
    }
  }

  useEffect(() => {
    if (!sourceOpen || !view || !sourcePath) return;
    let active = true;
    setSourceText("");
    setSourceError("");
    void (async () => {
      let url: string;
      if (view.versionId) {
        const detail = await packageRequest<{
          files: { id: string; path: string }[];
        }>(`/api/admin/skill-versions/${view.versionId}`);
        const file = detail.files.find((file) => file.path === sourcePath);
        if (!file) throw new Error("文件不存在");
        url = `/api/admin/skill-versions/${view.versionId}/files/${file.id}`;
      } else
        url = `/api/admin/skill-packages/imports/${view.importId}/source?path=${encodeURIComponent(sourcePath)}`;
      const response = await apiFetch(url);
      if (!response.ok) throw new Error("读取原文失败");
      const text = await response.text();
      if (active) setSourceText(text);
    })().catch((error: unknown) => {
      if (active)
        setSourceError(error instanceof Error ? error.message : "读取原文失败");
    });
    return () => {
      active = false;
    };
  }, [sourceOpen, sourcePath, view]);

  const pending = view?.state === "PREVIEW" || view?.state === "DRAFT";
  return (
    <>
      {route.kind === "list" ? (
        <SkillCatalog
          onEdit={async (name, draft) =>
            go({ kind: "detail", id: name, draft })
          }
          onImport={() => {
            setUploadError("");
            setImportOpen(true);
          }}
          onChanges={() => go({ kind: "changes", id: "" })}
        />
      ) : route.kind === "changes" ? (
        <SkillChanges onClose={close} />
      ) : (
        <div className="skill-detailview">
          <header className="skill-page-heading">
            <div className="skill-title-line">
              <button
                aria-label="返回列表"
                className="cap-secondary skill-back"
                disabled={busy}
                onClick={close}
              >
                <ArrowLeft size={16} />
              </button>
              <span className="skill-detail-icon">
                <Box size={24} />
              </span>
              <div>
                <h2>
                  {view?.displayName || "Skill 详情"}{" "}
                  {view && (
                    <span
                      className={pending ? "skill-label purple" : "skill-label"}
                    >
                      {pending
                        ? view.state === "PREVIEW"
                          ? "待确认导入"
                          : "草稿"
                        : view.status === "0"
                          ? "已启用"
                          : "已停用"}
                    </span>
                  )}
                </h2>
                <p>
                  {view?.name} /{" "}
                  {view?.currentPlatformVersion
                    ? `当前生效 ${view.currentPlatformVersion}`
                    : "尚未发布"}{" "}
                  / 负责人 {view?.ownerName || "—"}
                </p>
              </div>
            </div>
            {!pending && view && (
              <button
                className="cap-secondary"
                onClick={() => {
                  setUploadError("");
                  setImportOpen(true);
                }}
              >
                导入新版本
              </button>
            )}
          </header>
          {error && (
            <p role="alert" className="cap-error skill-error">
              {error}
            </p>
          )}
          {!view ? (
            <p className="admin-empty">
              {error ? "暂时无法读取详情" : "正在读取详情…"}
            </p>
          ) : (
            <>
              <section className="admin-card skill-detail-card">
                <header>
                  <h3>Skill 详情</h3>
                  <span
                    className={`skill-label ${pending ? "purple" : "green"}`}
                  >
                    {pending
                      ? view.state === "PREVIEW"
                        ? "待确认导入"
                        : "待发布草稿"
                      : "已发布"}
                  </span>
                </header>
                <dl className="skill-meta">
                  <div>
                    <dt>Skill 名称</dt>
                    <dd>{view.displayName}</dd>
                  </div>
                  <div>
                    <dt>Skill 标识</dt>
                    <dd>{view.name}</dd>
                  </div>
                  <div>
                    <dt>源包版本</dt>
                    <dd>{view.packageVersion || "未声明"}</dd>
                  </div>
                  <div>
                    <dt>当前发布版本</dt>
                    <dd>{view.currentPlatformVersion || "尚未发布"}</dd>
                  </div>
                  <div>
                    <dt>入口文件</dt>
                    <dd>
                      {view.files.find((f) => /(^|\/)SKILL\.md$/i.test(f.path))
                        ?.path ||
                        view.files[0]?.path ||
                        "—"}
                    </dd>
                  </div>
                  <div>
                    <dt>包内文件</dt>
                    <dd>
                      {view.files.length} 个{" "}
                      <button
                        className="cap-secondary skill-source-button"
                        disabled={!view.files.length}
                        onClick={() => {
                          setSourcePath(
                            view.files.find((f) =>
                              /(^|\/)SKILL\.md$/i.test(f.path),
                            )?.path ||
                              view.files[0]?.path ||
                              "",
                          );
                          setSourceOpen(true);
                        }}
                      >
                        查看原文
                      </button>
                    </dd>
                  </div>
                </dl>
                <p className="skill-description">{view.description}</p>
              </section>
              <section className="admin-card skill-detail-card">
                <header>
                  <h3>工具绑定</h3>
                  <span className="skill-label">{view.tools.length} 项</span>
                </header>
                <div className="admin-table-scroll">
                  <table className="skill-tool-table">
                    <thead>
                      <tr>
                        <th>工具</th>
                        <th>操作性质</th>
                        <th>描述</th>
                        <th>关联状态</th>
                      </tr>
                    </thead>
                    <tbody>
                      {view.tools.map((tool) => (
                        <tr key={tool.sourceKey}>
                          <td>
                            <strong>{tool.toolKey || tool.sourceKey}</strong>
                            <small>
                              {tool.providerName ||
                                tool.providerKey ||
                                "尚未关联"}
                            </small>
                            <small className="skill-mono">
                              {tool.sourceKey}
                            </small>
                          </td>
                          <td>
                            <span
                              className={`skill-label ${tool.write === null ? "" : tool.write ? "amber" : "purple"}`}
                            >
                              {tool.write === null
                                ? "待确认"
                                : tool.write
                                  ? "写入"
                                  : "只读"}
                            </span>
                          </td>
                          <td>{tool.description || "暂无描述"}</td>
                          <td>
                            <span
                              className={`skill-label ${tool.matched && tool.available ? "green" : "amber"}`}
                            >
                              {!tool.matched
                                ? "未匹配"
                                : tool.available
                                  ? "已关联"
                                  : "不可用"}
                            </span>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
                {!view.tools.length && (
                  <p className="admin-empty">包内未声明工具引用</p>
                )}
              </section>
              {pending && (
                <footer className="admin-card skill-preview-footer">
                  <span>
                    {view.state === "PREVIEW"
                      ? "识别完成，尚未保存"
                      : "草稿已保存，待确认发布"}
                  </span>
                  <div>
                    <button
                      className="cap-secondary"
                      disabled={busy}
                      onClick={() =>
                        view.state === "PREVIEW" ? void commit(false) : close()
                      }
                    >
                      返回列表
                    </button>
                    <button
                      className="cap-primary"
                      disabled={busy}
                      onClick={() => setPublishOpen(true)}
                    >
                      发布
                    </button>
                  </div>
                </footer>
              )}
            </>
          )}
        </div>
      )}
      {importOpen && (
        <SkillImportModal
          busy={busy}
          error={uploadError}
          onClose={() => setImportOpen(false)}
          onConfirm={upload}
        />
      )}
      {restoreView && (
        <SkillDialog
          title="恢复后继续导入？"
          onClose={() => {
            setRestoreView(null);
            if (route.kind === "import") close();
          }}
          footer={
            <>
              <button
                className="cap-secondary"
                onClick={() => {
                  setRestoreView(null);
                  if (route.kind === "import") close();
                }}
              >
                返回上传
              </button>
              <button
                className="cap-primary"
                onClick={() => {
                  const data = restoreView;
                  setRestoredRevision(data.archive.revision);
                  setRestoreView(null);
                  setImportOpen(false);
                  if (route.kind !== "import")
                    go({ kind: "import", id: data.importId! }, data);
                }}
              >
                恢复并继续
              </button>
            </>
          }
        >
          <p>
            「{restoreView.displayName}
            」已有删除记录。继续后可预览当前选择的包。
          </p>
          <dl className="skill-restore-meta">
            <dt>Skill 标识</dt>
            <dd>{restoreView.name}</dd>
            <dt>归档版本</dt>
            <dd>{restoreView.currentPlatformVersion || "尚未发布"}</dd>
            <dt>删除时间</dt>
            <dd>{skillDate(restoreView.archive.archivedAt)}</dd>
            <dt>删除人</dt>
            <dd>{restoreView.archive.actorName || "—"}</dd>
          </dl>
          <p>
            保存草稿或发布后，才会提交恢复和导入内容。取消操作不恢复，历史记录保留。
          </p>
        </SkillDialog>
      )}
      {publishOpen && view && (
        <SkillDialog
          title="发布新版本"
          busy={busy}
          onClose={() => setPublishOpen(false)}
          footer={
            <>
              <button
                className="cap-secondary"
                disabled={busy}
                onClick={() => setPublishOpen(false)}
              >
                取消
              </button>
              <button
                className="cap-primary"
                disabled={busy}
                onClick={() => void commit(true)}
              >
                {busy ? "发布中…" : "确认发布"}
              </button>
            </>
          }
        >
          <p>
            确认发布「{view.displayName}」？
            {view.currentPlatformVersion
              ? "发布后更新当前发布版本。"
              : "首次发布后可在列表启用。"}
          </p>
          <dl className="skill-restore-meta">
            <dt>当前发布版本</dt>
            <dd>{view.currentPlatformVersion || "尚未发布"}</dd>
            <dt>新版本</dt>
            <dd>{view.nextPlatformVersion}</dd>
          </dl>
        </SkillDialog>
      )}
      {sourceOpen && view && (
        <SkillDialog
          drawer
          title="导入包原文"
          onClose={() => setSourceOpen(false)}
          footer={
            <button
              className="cap-secondary"
              onClick={() => setSourceOpen(false)}
            >
              关闭
            </button>
          }
        >
          <p>只读查看包内文件</p>
          <div className="skill-file-tabs" role="tablist" aria-label="包内文件">
            {view.files.map((file) => (
              <button
                role="tab"
                aria-selected={sourcePath === file.path}
                key={file.path}
                className={`cap-secondary ${sourcePath === file.path ? "active" : ""}`}
                onClick={() => setSourcePath(file.path)}
              >
                {file.path}
              </button>
            ))}
          </div>
          {sourceError ? (
            <p role="alert" className="cap-error">
              {sourceError}
            </p>
          ) : (
            <pre className="skill-json">{sourceText || "正在读取原文…"}</pre>
          )}
        </SkillDialog>
      )}
    </>
  );
}
