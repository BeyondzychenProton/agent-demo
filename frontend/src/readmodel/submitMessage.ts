import { apiFetch } from "@/auth/api";
import { getThreadStore, type Submission } from "@/readmodel/threadStore";

/** 新协议按请求核对，旧协议保留单次提交锁。 */
export async function submitMessage(threadId: string, message: string, options: {
  selectedSkill?: Submission["selectedSkill"]; retry?: boolean; retryId?: string; onStarted?: () => void;
  attachment?: Submission["attachment"];
  uiSubmission?: Submission["uiSubmission"];
} = {}): Promise<"accepted" | "uncertain" | "rejected" | "blocked"> {
  const store = getThreadStore(threadId);
  if (!message.trim()) return "blocked";
  if (store.state.status?.inputQueue && !options.retry) {
    const input = store.beginInput(message,options.selectedSkill,options.uiSubmission,options.retryId,options.attachment);
    if (!input) return "blocked";
    options.onStarted?.();
    const path = `/api/sessions/${encodeURIComponent(threadId)}/inputs`;
    try {
      let response = options.retryId ? await apiFetch(path+"/"+input.requestId,{signal:AbortSignal.timeout(15000)}) : undefined;
      if (!response || response.status === 404) {
        response = await apiFetch(path, {method:"POST",headers:{"Content-Type":"application/json","X-Chat-Operations":"v1"},
          body:JSON.stringify({request_id:input.requestId,attachmentIds:input.attachment?[input.attachment.id]:undefined,message:input.text,selected_skill:input.selectedSkill,
            ui_version:input.uiVersion,html_ui_version:input.htmlUiVersion,ui_channel:input.uiChannel,ui_submission:input.uiSubmission}),
          signal:AbortSignal.timeout(15000)});
      }
      if (response.status === 400 || response.status === 409) {
        const body = await response.json();
        store.finishInput(input,undefined,undefined,body.code === "REQUEST_CONFLICT" ? "请求编号冲突，请核对原消息" : body.error || "消息未受理",true);
        return "rejected";
      }
      if (!response.ok) throw new Error();
      const receipt = await response.json();
      if (receipt.requestId !== input.requestId || !Number.isSafeInteger(receipt.interactionRevision)) throw new Error();
      store.finishInput(input,receipt.interactionRevision,receipt.acceptedAt);
      return "accepted";
    } catch {
      store.finishInput(input,undefined,undefined,"接收结果待确认");
      return "uncertain";
    }
  }
  if (options.attachment) return "blocked";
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
    const receipt = await response.json() as { commandId?: string; turnId?: string; lastMessageTime?: number };
    if (!receipt.commandId || !receipt.turnId) throw new Error("提交回执不完整，请使用同一请求确认结果");
    store.accepted(command.requestId, receipt.commandId, receipt.turnId, receipt.lastMessageTime);
    try { sessionStorage.setItem("session-chat.active-thread", threadId); } catch { /* HTTP 回执已经确认，不因本地存储失败转为不确定。 */ }
    if (store.state.error) void store.reload(); else void store.refresh();
    return "accepted";
  } catch (error) {
    store.uncertain(command.requestId, error instanceof Error ? error.message : "接收结果待确认"); return "uncertain";
  }
}
