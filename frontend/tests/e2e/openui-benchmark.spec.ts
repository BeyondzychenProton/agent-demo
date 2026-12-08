import { test, expect, type Page } from "@playwright/test";
import { writeFileSync } from "node:fs";
import { build } from "esbuild";

test.use({ trace: "off", screenshot: "off" });
const source = 'root = Stack([text,button])\n$qty=5\ntext=TextContent("采购计划合计：" + ($qty*20))\nbutton=Button("增加数量",Action([@Set($qty,$qty+1)]))';
const stats = (values: number[]) => { const s = [...values].sort((a,b) => a-b); return { n: s.length, p50Ms: s[Math.ceil(s.length*.5)-1], p95Ms: s[Math.ceil(s.length*.95)-1], rawMs: values }; };
async function setup(page: Page) {
  const id = "benchmark";
  await page.addInitScript(thread => sessionStorage.setItem("session-chat.active-thread", thread), id);
  await page.route(`**/api/v2/threads/${id}/view*`, route => route.fulfill({ json: {
    page: { items: [{ itemId: "answer", orderKey: 20, contentVersion: 1, details: {}, item: { kind: "message", role: "assistant", messageId: "answer", turnId: "turn", runId: "run",
      text: `受控采购计划。\n\n\`\`\`openui-lang\n${source}\n\`\`\``, purpose: "final", completion: "completed", partial: false } }], snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, busy: false, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
  } }));
  await page.route(`**/api/v2/threads/${id}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
  await page.route(`**/api/threads/${id}/answers/metadata`, route => route.fulfill({ json: {} }));
}
async function firstUi(page: Page) {
  const start = performance.now(); await page.goto("/", { waitUntil: "domcontentloaded" });
  await expect(page.getByText("采购计划合计：100", { exact: true })).toBeVisible();
  return performance.now() - start;
}
test("生产资产冷30热100首见及真实浏览器官方解析100次", async ({ browser, page }) => {
  test.setTimeout(300000);
  const cold: number[] = [], warm: number[] = [];
  for (let i=0; i<30; i++) {
    const context = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const next = await context.newPage(); await setup(next); cold.push(await firstUi(next)); await context.close();
  }
  await setup(page); await firstUi(page);
  for (let i=0; i<100; i++) warm.push(await firstUi(page));
  const bundle = await build({ stdin: { contents: `import {checkProgram} from './src/components/openui/policy.ts'; import {governedLibrary} from './src/components/openui/sharedCatalog.ts'; import {createStreamingParser} from '@openuidev/react-lang'; globalThis.openuiMeasure=(source)=>{const schema=governedLibrary().toJSONSchema(), times=[];for(let i=0;i<100;i++){const t=performance.now();checkProgram(source);createStreamingParser(schema).set(source,true);times.push(performance.now()-t)}return times};`, resolveDir: process.cwd(), loader: "ts" }, bundle: true, write: false, format: "iife", minify: true, define: { "process.env.NODE_ENV": '"production"' } });
  await page.addScriptTag({ content: bundle.outputFiles[0].text });
  const parsing = await page.evaluate(program => (globalThis as unknown as { openuiMeasure(s: string): number[] }).openuiMeasure(program), source);
  const report = { browser: browser.version(), userAgent: await page.evaluate(() => navigator.userAgent),
    cpuThrottling: "none", networkThrottling: "none", sourceBytes: Buffer.byteLength(source), cold: stats(cold), warm: stats(warm), admissionAndOfficialParser: stats(parsing) };
  expect(report.admissionAndOfficialParser.p95Ms).toBeLessThanOrEqual(16);
  await page.getByRole("button", { name: "增加数量" }).click(); await expect(page.getByText("采购计划合计：120", { exact: true })).toBeVisible();
  writeFileSync("../ag-ui/target/openui-browser-benchmark.json", JSON.stringify(report, null, 2));
  await test.info().attach("performance", { body: JSON.stringify(report), contentType: "application/json" });
});
