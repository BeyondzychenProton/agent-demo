import { apiFetch } from "@/auth/api";
import { getThreadStore, type Submission } from "@/readmodel/threadStore";

/** 输入框与 UI 共用同步提交锁；网络不确定时重试原请求。 */
export async function submitMessage(threadId: string, message: string, options: {
  selectedSkill?: Submission["selectedSkill"]; retry?: boolean; onStarted?: () => void;
  uiSubmission?: Submission["uiSubmission"];
} = {}): Promise<"accepted" | "uncertain" | "rejected" | "blocked"> {
  const store = getThreadStore(threadId);
  if (!message.trim()) return "blocked";
  const command = options.retry ? store.retrySubmission() : store.beginSubmission(message, options.selectedSkill, options.uiSubmission);
  if (!command) return "blocked";
  options.onStarted?.();
  try {
    const response = await apiFetch(`/api/sessions/${encodeURIComponent(threadId)}/turns`, {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ request_id: command.requestId, message: command.text, selected_skill: command.selectedSkill, ui_version: command.uiVersion, html_ui_version: command.htmlUiVersion, ui_channel: command.uiChannel, ui_submission: command.uiSubmission }),
      signal: AbortSignal.timeout(15000),
    });
    if (response.status === 400 || response.status === 409) {
      store.rejected(command.requestId, "消息未被接收，请修改后重新发送"); return "rejected";
    }
    if (!response.ok) throw new Error("尚未确认任务接收结果，请使用同一请求重试");
    const receipt = await response.json() as { commandId?: string; turnId?: string };
    if (!receipt.commandId || !receipt.turnId) throw new Error("提交回执不完整，请使用同一请求确认结果");
    store.accepted(command.requestId, receipt.commandId, receipt.turnId);
    try { sessionStorage.setItem("session-chat.active-thread", threadId); } catch { /* HTTP 回执已经确认，不因本地存储失败转为不确定。 */ }
    window.dispatchEvent(new Event("thread-catalog-changed"));
    if (store.state.error) void store.reload(); else void store.refresh();
    return "accepted";
  } catch (error) {
    store.uncertain(command.requestId, error instanceof Error ? error.message : "接收结果待确认"); return "uncertain";
  }
}
