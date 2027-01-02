import type { ActionEvent } from "@openuidev/react-lang";
import { submissionSpec, type SubmissionSpec } from "./submissionReceipt";
import { choiceAnswer, choiceComponent } from "./choiceDraft";

/** Check pure JSON and size before serialization; never traverse prototypes or cyclic data. */
export function boundedJson(value: unknown): void {
  checkedJson(value);
}

/** Official calendar values are converted only at the form boundary; context remains pure JSON. */
function checkedJson(value: unknown, calendarFields = false): unknown {
  const seen = new Set<object>(); let fields = 0, chars = 0;
  const visit = (v: unknown, depth: number): unknown => {
    if (depth > 8 || ++fields > 200) throw new Error("提交结构过长");
    if (calendarFields && v === undefined) return null;
    if (calendarFields && v instanceof Date && Object.getPrototypeOf(v) === Date.prototype && !Object.keys(v).length) {
      if (!Number.isFinite(Date.prototype.getTime.call(v))) throw new Error("日期无效");
      const year = Date.prototype.getFullYear.call(v);
      if (year < 1 || year > 9999) throw new Error("日期超出支持范围");
      // DatePicker selects calendar days, not instants: preserve the browser's selected day without UTC shifts.
      v = `${String(year).padStart(4, "0")}-${String(Date.prototype.getMonth.call(v) + 1).padStart(2, "0")}-${String(Date.prototype.getDate.call(v)).padStart(2, "0")}`;
    }
    if (v === null || typeof v === "boolean") return v;
    if (typeof v === "number" && Number.isFinite(v)) return v;
    if (typeof v === "string") { chars += v.length; if (chars > 8000) throw new Error("提交内容过长"); return v; }
    if (typeof v !== "object" || seen.has(v) || (!Array.isArray(v) && Object.getPrototypeOf(v) !== Object.prototype && Object.getPrototypeOf(v) !== null)) throw new Error("提交结构不受支持");
    if (Array.isArray(v) && v.length > 200) throw new Error("提交结构过长");
    seen.add(v);
    const result: unknown[] | Record<string, unknown> = Array.isArray(v) ? [] : {};
    for (const key of Object.keys(v)) {
      if (["__proto__", "constructor", "prototype"].includes(key) || !Object.getOwnPropertyDescriptor(v, key)?.hasOwnProperty("value")) throw new Error("提交结构不受支持");
      chars += key.length; Reflect.set(result, key, visit(Object.getOwnPropertyDescriptor(v, key)!.value, depth + 1));
    }
    seen.delete(v);
    return result;
  };
  return visit(value, 0);
}

/** 只发送用户显式提交的表单与 context，其他本地状态仍留在浏览器。 */
export function actionValues(event: ActionEvent) {
  const submitted: Record<string, unknown> = {};
  if (event.params?.context !== undefined) submitted.context = event.params.context;
  const form = event.formName ? event.formState?.[event.formName] : undefined;
  if (form && typeof form === "object" && !Array.isArray(form)) {
    submitted.form = checkedJson(Object.fromEntries(Object.entries(form).map(([key, field]) => {
      if (!field || typeof field !== "object" || !("componentType" in field && "value" in field)) return [key, field];
      return [key, field.componentType === choiceComponent ? choiceAnswer(field.value) : field.value];
    })), true);
  }
  boundedJson(submitted);
  return submitted;
}

export function actionMessage(event: ActionEvent): string {
  const message = event.humanFriendlyMessage?.trim();
  if (!message) throw new Error("当前操作没有可提交的说明");
  const submitted = actionValues(event);
  const text = Object.keys(submitted).length ? `${message}\n\n${JSON.stringify(submitted, null, 2)}` : message;
  if (text.length > 8000 || new TextEncoder().encode(text).length > 32768) throw new Error("提交内容过长，请减少表单内容后重试");
  return text;
}

export async function dispatchAction(event: ActionEvent, host: {
  send: (message: string, spec?: SubmissionSpec) => Promise<void>; openUrl: (url: string) => void; root?: unknown;
}) {
  if (event.type === "continue_conversation") {
    const message = actionMessage(event), split = message.lastIndexOf("\n\n{");
    const form = split >= 0 ? JSON.parse(message.slice(split + 2)).form : undefined;
    return host.send(message, submissionSpec(host.root, event.formName, form));
  }
  if (event.type === "open_url") {
    throw new Error("界面外链暂未开放");
  }
  throw new Error("当前页面不支持此操作");
}
