import type { ActionEvent } from "@openuidev/react-lang";

/** 只发送用户显式提交的表单与 context，其他本地状态仍留在浏览器。 */
export function actionMessage(event: ActionEvent): string {
  const message = event.humanFriendlyMessage?.trim();
  if (!message) throw new Error("当前操作没有可提交的说明");
  const submitted: Record<string, unknown> = {};
  if (event.params?.context !== undefined) submitted.context = event.params.context;
  const form = event.formName ? event.formState?.[event.formName] : undefined;
  if (form && typeof form === "object" && !Array.isArray(form)) {
    submitted.form = Object.fromEntries(Object.entries(form).map(([key, field]) => [key,
      field && typeof field === "object" && "componentType" in field && "value" in field ? field.value : field]));
  }
  const text = Object.keys(submitted).length ? `${message}\n\n${JSON.stringify(submitted, null, 2)}` : message;
  if (text.length > 8000) throw new Error("提交内容过长，请减少表单内容后重试");
  return text;
}

export async function dispatchAction(event: ActionEvent, host: {
  send: (message: string) => Promise<void>; openUrl: (url: string) => void;
}) {
  if (event.type === "continue_conversation") return host.send(actionMessage(event));
  if (event.type === "open_url") {
    const url = new URL(String(event.params?.url ?? ""));
    if (!["http:", "https:"].includes(url.protocol)) throw new Error("仅支持 HTTP(S) 链接");
    host.openUrl(url.href); return;
  }
  throw new Error("当前页面不支持此操作");
}
