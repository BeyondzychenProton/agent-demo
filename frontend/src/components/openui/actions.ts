import type { ActionEvent } from "@openuidev/react-lang";

/** Check pure JSON and size before serialization; never traverse prototypes or cyclic data. */
export function boundedJson(value: unknown): void {
  const seen = new Set<object>(); let fields = 0, chars = 0;
  const visit = (v: unknown, depth: number): void => {
    if (depth > 8 || ++fields > 200) throw new Error("提交结构过长");
    if (v === null || typeof v === "boolean") return;
    if (typeof v === "number" && Number.isFinite(v)) return;
    if (typeof v === "string") { chars += v.length; if (chars > 8000) throw new Error("提交内容过长"); return; }
    if (typeof v !== "object" || seen.has(v) || (!Array.isArray(v) && Object.getPrototypeOf(v) !== Object.prototype && Object.getPrototypeOf(v) !== null)) throw new Error("提交结构不受支持");
    seen.add(v);
    for (const key of Object.keys(v)) {
      if (["__proto__", "constructor", "prototype"].includes(key) || !Object.getOwnPropertyDescriptor(v, key)?.hasOwnProperty("value")) throw new Error("提交结构不受支持");
      chars += key.length; visit((v as Record<string, unknown>)[key], depth + 1);
    }
    seen.delete(v);
  };
  visit(value, 0);
}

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
  boundedJson(submitted);
  const text = Object.keys(submitted).length ? `${message}\n\n${JSON.stringify(submitted, null, 2)}` : message;
  if (text.length > 8000 || new TextEncoder().encode(text).length > 32768) throw new Error("提交内容过长，请减少表单内容后重试");
  return text;
}

export async function dispatchAction(event: ActionEvent, host: {
  send: (message: string) => Promise<void>; openUrl: (url: string) => void;
}) {
  if (event.type === "continue_conversation") return host.send(actionMessage(event));
  if (event.type === "open_url") {
    throw new Error("界面外链暂未开放");
  }
  throw new Error("当前页面不支持此操作");
}
