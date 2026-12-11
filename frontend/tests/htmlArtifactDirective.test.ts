import { test } from "node:test";
import assert from "node:assert/strict";
import { unified } from "unified";
import remarkParse from "remark-parse";
import { artifactDirectives, readableArtifacts, remarkHtmlArtifacts, ARTIFACT_NOTICE } from "../src/components/htmlui/artifactDirective.ts";
const id = "0123456789abcdef0123456789abcdef", ref = `::html-artifact{id="${id}"}`;
test("严格顶层语法，示例/嵌套/属性/URL不执行", () => {
  assert.equal(artifactDirectives(`说明\n\n${ref}\n\n结论`).length, 1);
  for (const source of [`> ${ref}`, `- ${ref}`, `\`${ref}\``, `\`\`\`\n${ref}\n\`\`\``, `x ${ref}`, `${ref}\n继续`, ref.replace('"', "'"), ref.replace("id=", "path="), ref.replace("}", ' title="x"}'), ref.replace(id, id.toUpperCase()), ref.replace(id, "../x"), ref.replace("::", "\\::")]) {
    assert.equal(artifactDirectives(source).length, 0, source);
    assert.equal(readableArtifacts(source), source);
  }
  assert.equal(readableArtifacts(ref), ARTIFACT_NOTICE);
});
test("同一AST最多标记四件，不改变Markdown位置或代码块", async () => {
  const source = [ref, "```openui-lang\nx\n```", ref, ref, ref, ref].join("\n\n");
  const processor = unified().use(remarkParse).use(remarkHtmlArtifacts);
  const tree = await processor.run(processor.parse(source), { value: source });
  assert.equal(tree.children.filter(n => n.data?.hProperties?.["data-html-artifact"]).length, 4);
  assert.equal(tree.children.find(n => n.type === "code")?.position?.start.offset, source.indexOf("```"));
});
