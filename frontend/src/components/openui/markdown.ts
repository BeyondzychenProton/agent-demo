import { unified } from "unified";
import remarkParse from "remark-parse";
import { readableArtifacts } from "../htmlui/artifactDirective.ts";

export const UI_NOTICE = "交互或可视化内容仅在原会话中查看。";
/** Only root code nodes are active. Offsets preserve all surrounding Markdown verbatim. */
export function activeUiBlocks(text: string) {
  return unified().use(remarkParse).parse(text).children.flatMap(node => {
    if (node.type !== "code" || node.lang !== "openui-lang" || node.position?.start.column !== 1) return [];
    const start = node.position.start.offset!, end = node.position.end.offset!;
    const lines = text.slice(start, end).trimEnd().split(/\r?\n/);
    const fence = /^(`{3,}|~{3,})/.exec(lines[0] ?? "")?.[1];
    const closed = !!fence && lines.length > 1 && new RegExp(`^${fence[0]}{${fence.length},}[ \\t]*$`).test(lines[lines.length - 1]!);
    return [{ start, end, closed, source: node.value }];
  });
}
export function readableMarkdown(text: string): string {
  for (const block of activeUiBlocks(text).reverse()) text = text.slice(0, block.start) + UI_NOTICE + text.slice(block.end);
  return readableArtifacts(text);
}
