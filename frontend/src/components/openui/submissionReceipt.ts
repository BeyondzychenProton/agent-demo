export interface SubmissionSpec {
  format: 1;
  fields: { key: string; label: string; choices?: { value: string; label: string }[] }[];
}
export interface SubmissionReceipt {
  format: 1; action: string; totalFields: number;
  fields: { label: string; value: string }[];
}
const clip = (value: string, max: number) => Array.from(value).length > max ? Array.from(value).slice(0, max).join("") + "…" : value;

/** 只读取当前表单的标签和选项说明，不读取其他表单的填写值。 */
export function submissionSpec(root: unknown, formName?: string, form?: Record<string, unknown>): SubmissionSpec {
  const fields: SubmissionSpec["fields"] = [];
  const visit = (node: any, active = false, depth = 0) => {
    if (!node || depth > 32 || fields.length >= 16) return;
    if (Array.isArray(node)) { node.forEach(child => visit(child, active, depth + 1)); return; }
    if (node.type !== "element" || !node.props) return;
    const p = node.props;
    if (node.typeName === "Form") active = p.name === formName;
    if (active && node.typeName === "FormControl" && p.input?.type === "element") {
      const input = p.input.props, key = input?.name;
      if (typeof key === "string" && /^[A-Za-z][A-Za-z0-9_-]{0,63}$/.test(key) && typeof p.label === "string" && !fields.some(field => field.key === key)) {
        const selected = Array.isArray(form?.[key]) ? form[key] as unknown[] : [form?.[key]];
        const choices = Array.isArray(input.items) ? input.items.slice(0, 32).flatMap((item: any) => {
          const option = item?.props;
          const code = p.input.typeName === "CheckBoxGroup" && input.allowOther ? option?.name : option?.value;
          return typeof code === "string" && selected.some(value => String(value) === code) && typeof (option.label ?? option.title) === "string"
            ? [{ value: clip(code, 80), label: clip(option.label ?? option.title, 80) }] : [];
        }) : undefined;
        fields.push({ key, label: clip(p.label, 64), ...(choices?.length ? { choices } : {}) });
      }
    }
    for (const value of Object.values(p)) if (value && typeof value === "object") visit(value, active, depth + 1);
  };
  visit(root);
  const spec: SubmissionSpec = { format: 1, fields };
  while (new TextEncoder().encode(JSON.stringify(spec)).length > 8192 && fields.length) fields.pop();
  return spec;
}

/** 发送中回执使用相同的原始正文；服务端会从正文重新计算权威展示值。 */
export function localSubmissionReceipt(text: string, spec?: SubmissionSpec): SubmissionReceipt | undefined {
  if (!spec || spec.format !== 1) return;
  const split = text.lastIndexOf("\n\n{");
  if (split < 1) return;
  try {
    const data = JSON.parse(text.slice(split + 2));
    const fields: SubmissionReceipt["fields"] = [];
    const valueText = (value: unknown, choices?: SubmissionSpec["fields"][number]["choices"]): string => {
      if (value === null || value === undefined || value === "") return "未填写";
      if (typeof value === "boolean") return value ? "是" : "否";
      if (Array.isArray(value)) return value.length ? value.map(v => valueText(v, choices)).join("、") : "未选择";
      if (typeof value === "object") {
        const range = value as Record<string, unknown>;
        if ("from" in range || "to" in range) return `${valueText(range.from)} → ${valueText(range.to)}`;
        return `已提交 ${Object.keys(value).length} 项内容`;
      }
      return choices?.find(choice => choice.value === String(value))?.label ?? String(value);
    };
    let totalFields = 0;
    for (const [group, values] of Object.entries(data)) {
      if (!["form", "context"].includes(group)) continue;
      const entries = values && typeof values === "object" && !Array.isArray(values) ? Object.entries(values) : [["", values]];
      for (const [key, value] of entries) {
        totalFields++;
        if (fields.length >= 16) continue;
        const descriptor = group === "form" ? spec.fields.find(field => field.key === key) : undefined;
        fields.push({ label: descriptor?.label || `${group === "form" ? "条件" : "附带条件"}${totalFields}`, value: clip(valueText(value, descriptor?.choices), 160) });
      }
    }
    if (!totalFields) return;
    const receipt: SubmissionReceipt = { format: 1, action: clip(text.slice(0, split), 160), totalFields, fields };
    while (new TextEncoder().encode(JSON.stringify(receipt)).length > 4096 && receipt.fields.length) receipt.fields.pop();
    return receipt;
  } catch { return; }
}

/** 异常格式降回原消息，不猜测普通 JSON 的来源。 */
export function validSubmissionReceipt(value: unknown): value is SubmissionReceipt {
  if (!value || typeof value !== "object") return false;
  const r = value as SubmissionReceipt;
  return r.format === 1 && typeof r.action === "string" && r.action.length <= 321
    && Number.isInteger(r.totalFields) && r.totalFields > 0 && r.totalFields <= 200
    && Array.isArray(r.fields) && r.fields.length <= 16 && r.fields.length <= r.totalFields
    && r.fields.every(f => f && typeof f.label === "string" && f.label.length <= 129 && typeof f.value === "string" && f.value.length <= 321);
}
