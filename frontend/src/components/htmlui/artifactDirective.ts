import { unified } from "unified";
import remarkParse from "remark-parse";
import type { Root } from "mdast";

export const ARTIFACT_NOTICE = "[可视化：仅在原会话查看]";
export const ARTIFACT_ID = /^[0-9a-f]{32}$/;
const directive = /^::html-artifact\{id="([0-9a-f]{32})"\}$/;

/** 只标记同一 Markdown AST 的顶层纯文字段落，保留 OpenUI 的原始位置。 */
export function artifactNodes(tree: Root, source?: string) {
  return tree.children.flatMap(node => {
    if (node.type !== "paragraph" || node.children.length !== 1 || node.children[0]?.type !== "text") return [];
    const raw = source === undefined ? node.children[0].value : source.slice(node.position?.start.offset, node.position?.end.offset);
    const id = directive.exec(raw)?.[1];
    return id ? [{ id, node, start: node.position?.start.offset ?? 0, end: node.position?.end.offset ?? 0 }] : [];
  });
}
export function artifactDirectives(text: string) { return artifactNodes(unified().use(remarkParse).parse(text), text); }
export function remarkHtmlArtifacts() {
  return (tree: Root, file: { value: unknown }) => {
    for (const [index, value] of artifactNodes(tree, String(file.value)).entries()) {
      if (index >= 4) continue;
      value.node.data = { ...value.node.data, hProperties: { "data-html-artifact": value.id } };
    }
  };
}
export function readableArtifacts(text: string): string {
  for (const value of artifactDirectives(text).reverse()) text = text.slice(0, value.start) + ARTIFACT_NOTICE + text.slice(value.end);
  return text;
}
