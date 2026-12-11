import { useContext, useEffect, useState } from "react";
import { UiCapabilitiesContext } from "../openui/capabilities";
import { OpenUiUser } from "../openui/scope";
import { acquireArtifact, type ArtifactBody } from "./artifactReads";
import { HtmlPreview } from "./HtmlPreview";

/** 完整正式回答中的产物；能力撤销或版本卸载立即停止读取。 */
export function HtmlArtifact({ id, threadId, eligible }: { id: string; threadId: string; eligible: boolean }) {
  const caps = useContext(UiCapabilitiesContext), userId = useContext(OpenUiUser);
  const enabled = eligible && caps.htmlUi?.renderEnabled === true && caps.htmlUi.version === "html-ui-v1";
  const [error, setError] = useState(false), [retry, setRetry] = useState(0);
  const readKey = JSON.stringify([userId, threadId, id, caps.htmlUi?.policyRevision, retry]);
  const [loaded, setLoaded] = useState<{ key: string; body: ArtifactBody }>();
  useEffect(() => {
    setLoaded(undefined); setError(false);
    if (!enabled) return;
    let active = true;
    const read = acquireArtifact(userId, threadId, id);
    void read.promise.then(value => { if (active) setLoaded({ key: readKey, body: value }); }).catch(() => { if (active) setError(true); });
    return () => { active = false; read.release(); };
  }, [userId, threadId, id, enabled, caps.htmlUi?.policyRevision, retry]);
  if (!enabled) return <span className="text-sm text-muted-foreground">可视化仅在获准的原会话客户端查看。</span>;
  if (error) return <span>可视化暂不可用。<button onClick={() => setRetry(value => value + 1)}>重新读取</button></span>;
  const body = loaded?.key === readKey ? loaded.body : undefined;
  if (!body) return <span role="status">正在读取可视化…</span>;
  return <span className="block rounded border border-border p-3"><strong>{body.title}</strong><span className="block">{body.summary}</span><HtmlPreview key={readKey} html={body.html} title={body.title} /></span>;
}
