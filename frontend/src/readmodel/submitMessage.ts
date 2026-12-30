import { apiFetch, AuthExpiredError } from "@/auth/api";
import { getThreadStore, type Submission } from "@/readmodel/threadStore";

/** 输入框与 UI 共用同步提交锁；网络不确定时重试原请求。 */
export async function submitMessage(threadId: string, message: string, options: {
  selectedSkill?: Submission["selectedSkill"]; retry?: boolean; onStarted?: () => void;
  attachmentIds?: readonly string[];
  workReference?: string;
  uiSubmission?: Submission["uiSubmission"];
} = {}): Promise<"accepted" | "uncertain" | "rejected" | "blocked"> {
  const store = getThreadStore(threadId);
  if (!message.trim()) return "blocked";
  const command = options.retry ? store.retrySubmission() : store.beginSubmission(message, options.selectedSkill, options.uiSubmission, options.attachmentIds, options.workReference);
  if (!command) return "blocked";
  options.onStarted?.();
  try {
    const response = await apiFetch(`/api/sessions/${encodeURIComponent(threadId)}/turns`, {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ request_id: command.requestId, message: command.text, attachment_ids: command.attachmentIds, work_reference: command.workReference, selected_skill: command.selectedSkill, ui_version: command.uiVersion, html_ui_version: command.htmlUiVersion, ui_channel: command.uiChannel, ui_submission: command.uiSubmission }),
      signal: AbortSignal.timeout(15000),
    });
    if (!store.current) return "blocked";
    if (response.status === 400 || response.status === 409) {
      const body = await response.json().catch(() => ({}));
      if (body.error === "ATTACHMENT_MISMATCH" || /同一|已有请求|commandId|request_id|Idempotency key already used/.test(body.error ?? "")) {
        store.uncertain(command.requestId, "输入与原请求冲突，请核对原请求状态，勿更换请求重复提交");
        if (store.current) await store.refresh();
      } else store.rejected(command.requestId, command.workReference ? "未接收引用提问，请回原会话核对成果版本和权限后重新引用。" : command.attachmentIds
        ? "消息未被接收，请重新选择附件后发送" : "消息未被接收，请修改后重新发送");
      return store.outcome(command.requestId);
    }
    if (!response.ok) throw new Error("尚未确认任务接收结果，请使用同一请求重试");
    const receipt = await response.json() as { commandId?: string; turnId?: string; status?: string; error?: string; lastMessageTime?: number };
    if (receipt.commandId !== command.requestId || !receipt.turnId || !receipt.status)
      throw new Error("提交回执不完整，请核对原请求");
    if (["rejected", "failed", "cancelled"].includes(receipt.status)) {
      const reason = receipt.status === "rejected" ? "任务启动被拒绝" : "本次处理未完成";
      store.rejected(command.requestId, reason + (receipt.error ? "，" + receipt.error : "") +
        (command.attachmentIds ? "。请重新选择附件后发送" : ""));
    } else if (["queued", "starting", "running", "finishing", "completed", "suspended", "waiting"].includes(receipt.status)) {
      store.accepted(command.requestId, receipt.commandId, receipt.turnId, receipt.lastMessageTime);
      try { sessionStorage.setItem("session-chat.active-thread", threadId); } catch { /* HTTP 回执已经确认，不因本地存储失败转为不确定。 */ }
    }
    else throw new Error("任务状态待核对");
    if (store.current && store.active) {
      // 重试时旧流可能尚在重连，先取得本次回执对应的有效水位。
      if (options.retry || store.state.error) void store.reload(); else void store.refresh();
    }
    return store.outcome(command.requestId);
  } catch (error) {
    if (error instanceof AuthExpiredError && store.current) throw error;
    store.uncertain(command.requestId, error instanceof Error ? error.message : "接收结果待确认");
    if (store.current && store.active) void store.refresh();
    return store.outcome(command.requestId);
  }
}
