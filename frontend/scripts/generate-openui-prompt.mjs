import { readFile, writeFile, mkdir } from "node:fs/promises";
import { meetingPrompt } from "../src/components/openui/catalog.ts";
import { sharedPrompt } from "../src/components/openui/sharedCatalog.ts";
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
const assets = [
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
