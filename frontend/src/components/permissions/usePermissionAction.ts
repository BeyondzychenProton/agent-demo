import { useRef, useState } from "react";

/** 每个编辑抽屉独立提交；失败保留草稿，成功后交由页面刷新并关闭。 */
export function usePermissionAction(onClose: () => void, onSaved: (message: string) => Promise<void>) {
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState("");
  const locked = useRef(false);
  async function run(action: () => Promise<void>) {
    if (locked.current) return;
    locked.current = true; setBusy(true); setFormError("");
    try { await action(); }
    catch (error) { setFormError(error instanceof Error ? error.message : "操作失败，请重试"); }
    finally { locked.current = false; setBusy(false); }
  }
  async function perform(action: () => Promise<unknown>, message: string) {
    await run(async () => { await action(); await onSaved(message); onClose(); });
  }
  return { busy, formError, run, perform };
}
