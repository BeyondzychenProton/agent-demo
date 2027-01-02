import { createHash } from "node:crypto";
import { readFile, writeFile, mkdir } from "node:fs/promises";
import { createMeetingLibrary, meetingPrompt } from "../src/components/openui/catalog.ts";
import { createSharedLibrary, sharedPrompt, governedPrompt, governedPromptR2, governedPromptR3, governedPromptR4, governedPromptR5, governedPromptR6 } from "../src/components/openui/sharedCatalog.ts";
import { openUiBootstrap } from "../src/components/openui/triggerPolicy.ts";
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
const revisions = { r6: governedPromptR6, r5: governedPromptR5, r4: governedPromptR4, r3: governedPromptR3, r2: governedPromptR2, r1: governedPrompt };
const bootstrap = openUiBootstrap();
const sha = value => createHash("sha256").update(value, "utf8").digest("hex");
const catalogs = Object.entries(revisions).map(([catalogRevision, generate]) => {
  const body = generate().replace(/\r\n/g, "\n").trimEnd() + "\n";
  return { uiVersion: "chat-ui-v1", catalogRevision, sha256: sha(body), resource: `/openui/catalogs/chat-ui-v1/${catalogRevision}.txt`, body };
});
const meeting = createMeetingLibrary(() => null, () => null);
const schemas = [false,true].map(current => createSharedLibrary(() => null,current)
  .extend({components:{add:Object.values(meeting.components)}}).toJSONSchema());
const assets = [
  ["./card-schemas.json", JSON.stringify(schemas) + "\n"],
  ...catalogs.map(({ resource, body }) => [`../../ag-ui/src/main/resources${resource}`, body]),
  ["../../ag-ui/src/main/resources/openui/chat-ui-bootstrap-v1.txt", bootstrap],
  ["../../ag-ui/src/main/resources/openui/catalog-manifest.json", JSON.stringify({ format: 1, catalogs: catalogs.map(({ body, ...entry }) => entry), bootstrapSha256: sha(bootstrap), dependencies: { "react-lang": "1.0.0", "lang-core": "1.0.0", "react-ui": "0.18.0", "react-headless": "0.18.0" } }, null, 2) + "\n"],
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
