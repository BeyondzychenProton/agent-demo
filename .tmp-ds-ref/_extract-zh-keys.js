const fs = require("fs");
const s = fs.readFileSync("./.tmp-ds-ref/packages_client_ui-chat_src_client_locale.ts", "utf8");
const start = s.indexOf("export const zh = {");
const end = s.indexOf("export const en =");
const block = s.slice(start, end);
const want = [
  "message.stepProcess.done.",
  "message.stepProcess.joinTwo",
  "message.stepProcess.comma",
  "message.stepProcess.sharedPrefix",
  "message.stepProcess.more",
  "message.turnProcess.",
  "duration.",
  "message.stopped",
];
for (const line of block.split("\n")) {
  const t = line.trim();
  if (want.some((k) => t.includes("'" + k) || t.includes('"' + k))) console.log(t);
}
