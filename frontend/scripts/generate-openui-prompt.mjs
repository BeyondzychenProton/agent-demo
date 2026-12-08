import { createHash } from "node:crypto";
import { readFile, writeFile, mkdir } from "node:fs/promises";
import { meetingPrompt } from "../src/components/openui/catalog.ts";
import { sharedPrompt, governedPrompt, governedPromptR2, governedPromptR3 } from "../src/components/openui/sharedCatalog.ts";
import { build } from "esbuild";
import postcss from "postcss";
import { fileURLToPath } from "node:url";

// 与浏览器复用同一组件 schema，生成的资源随后端一起发布。
const css = await build({ entryPoints: [fileURLToPath(import.meta.resolve("@openuidev/react-ui/components.css"))],
  bundle: true, write: false, minify: true, loader: { ".woff": "dataurl", ".woff2": "dataurl", ".ttf": "dataurl", ".svg": "dataurl" } });
const root = postcss.parse(css.outputFiles[0].text);
const scope = ':where(.chat-openui, [class*="openui-theme-portal-"])';
root.walkRules(rule => {
  if (rule.parent?.type === "atrule" && /keyframes$/i.test(rule.parent.name)) return;
  rule.selectors = rule.selectors.flatMap(selector => [":root", "body", "html"].includes(selector)
    ? [scope] : [`${scope} ${selector}`, `${scope}:is(${selector})`]);
});
const catalog = governedPrompt().replace(/\r\n/g, "\n").trimEnd() + "\n";
const catalogR2 = governedPromptR2().replace(/\r\n/g, "\n").trimEnd() + "\n";
const catalogR3 = governedPromptR3().replace(/\r\n/g, "\n").trimEnd() + "\n";
const bootstrap = "你可以按用户意图自主选择Markdown或Web UI。UI有助于完成意图时，可调用平台只读load_ui_catalog获取固定规范；普通问答直接Markdown。准确使用顶层openui-lang围栏，外围保留可读正文；规范加载失败直接Markdown。旧目录仅为历史资料，本轮自主判断。目录加载不是业务操作，不可用ToolResult引用；真实业务结果、Skill/MCP权限、原choice与HITL规则保持。\n";
const sha = value => createHash("sha256").update(value, "utf8").digest("hex");
const assets = [
  ["../../ag-ui/src/main/resources/openui/catalogs/chat-ui-v1/r1.txt", catalog],
  ["../../ag-ui/src/main/resources/openui/catalogs/chat-ui-v1/r2.txt", catalogR2],
  ["../../ag-ui/src/main/resources/openui/catalogs/chat-ui-v1/r3.txt", catalogR3],
  ["../../ag-ui/src/main/resources/openui/chat-ui-bootstrap-v1.txt", bootstrap],
  ["../../ag-ui/src/main/resources/openui/catalog-manifest.json", JSON.stringify({ format: 1, catalogs: [{ uiVersion: "chat-ui-v1", catalogRevision: "r3", sha256: sha(catalogR3), resource: "/openui/catalogs/chat-ui-v1/r3.txt" }, { uiVersion: "chat-ui-v1", catalogRevision: "r2", sha256: sha(catalogR2), resource: "/openui/catalogs/chat-ui-v1/r2.txt" }, { uiVersion: "chat-ui-v1", catalogRevision: "r1", sha256: sha(catalog), resource: "/openui/catalogs/chat-ui-v1/r1.txt" }], bootstrapSha256: sha(bootstrap), dependencies: { "react-lang": "1.0.0", "lang-core": "1.0.0", "react-ui": "0.18.0", "react-headless": "0.18.0" } }, null, 2) + "\n"],
  ["../../ag-ui/src/main/resources/openui/meeting-v1.txt", meetingPrompt() + "\n"],
  ["../../ag-ui/src/main/resources/openui/chat-ui-v1.txt", sharedPrompt() + "\n"],
  ["../src/components/openui/official.css", "/* Generated from @openuidev/react-ui@0.18.0 (MIT); scoped to the chat UI. */\n" + root.toString().trimEnd() + "\n"],
];
for (const [path, content] of assets) {
  const target = new URL(path, import.meta.url);
  const normalized = content.replace(/\r\n/g, "\n");
  if (process.argv.includes("--check")) {
    if ((await readFile(target, "utf8")).replace(/\r\n/g, "\n") !== normalized) throw new Error("OpenUI 目录或样式资产已过期，请运行 npm run openui:prompt");
  } else {
    await mkdir(new URL(".", target), { recursive: true }); await writeFile(target, normalized, "utf8");
  }
}
