const FENCE = /(^|\n)(`{3,}|~{3,})[^\n]*\n[\s\S]*?\n\2[ \t]*(?=\n|$)/g;

/** 整段只是“已接收、正在等待”时不展示；真正的办理结果仍保留。 */
export function isWaitingStatus(text: string): boolean {
  const normalized = text.replace(/[*_`>#\s]+/g, "").replace(/[。．.…]+\s*$/g, "");
  return /^(任务|答复)?已接收[，,]正在等待(回复|执行结果|同步)$/.test(normalized)
    || normalized === "正在等待回复"
    || normalized === "任务已接收";
}

/** 去掉过渡状态句，不动代码块里的界面程序。 */
export function omitWaitingStatus(text: string): string {
  const fences: string[] = [];
  const masked = text.replace(FENCE, block => {
    fences.push(block);
    return `\u0000FENCE${fences.length - 1}\u0000`;
  });
  const cleaned = masked.split("\n").filter(line => {
    const plain = line.replace(/\u0000FENCE\d+\u0000/g, "").trim();
    return !plain || !isWaitingStatus(plain);
  }).join("\n").replace(/[ \t]+\n/g, "\n").replace(/\n{3,}/g, "\n\n").trim();
  return cleaned.replace(/\u0000FENCE(\d+)\u0000/g, (_, index) => fences[Number(index)] ?? "");
}

/** 气泡只显示用户看到的那句话，表单附带的 JSON 不排在下面。 */
export function visibleUserText(text: string): string {
  const split = text.indexOf("\n\n{");
  if (split <= 0) return text;
  try {
    const value = JSON.parse(text.slice(split + 2)) as { form?: unknown; context?: unknown };
    if (value && typeof value === "object"
      && (Object.prototype.hasOwnProperty.call(value, "form") || Object.prototype.hasOwnProperty.call(value, "context")))
      return text.slice(0, split);
  } catch { /* 用户自己输入的内容保持原样。 */ }
  return text;
}

export function isWaitingComponent(name: string, fields: Record<string, unknown> | undefined): boolean {
  if (!fields) return false;
  const text = typeof fields.text === "string" ? fields.text : "";
  const markdown = typeof fields.textMarkdown === "string" ? fields.textMarkdown : "";
  const title = typeof fields.title === "string" ? fields.title : "";
  const description = typeof fields.description === "string" ? fields.description : "";
  if (name === "TextContent") return isWaitingStatus(text);
  if (name === "MarkDownRenderer") return !!markdown.trim() && !omitWaitingStatus(markdown).trim();
  if (name === "Callout" || name === "TextCallout") {
    const bits = [title, description].map(part => part.trim()).filter(Boolean);
    return bits.length > 0 && bits.every(isWaitingStatus);
  }
  if (name === "Modal") return isWaitingStatus(title);
  return false;
}
