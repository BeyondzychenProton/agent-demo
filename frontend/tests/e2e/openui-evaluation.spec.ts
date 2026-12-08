import { test, expect } from "@playwright/test";
import { readFileSync, writeFileSync } from "node:fs";
import type { ViewItem } from "../../src/readmodel/threadStore";

// Explicit evaluation suite: requires the actual Java projection generated from synthetic provider answers.
for (const channel of ["pc", "h5"]) test(`真实模型回答经4KiB投影的浏览器展示 ${channel}`, async ({ page }) => {
  test.setTimeout(180000);
  const samples = JSON.parse(readFileSync("../ag-ui/target/openui-model-projection.json", "utf8")) as {
    id: number; category: string; bytes: number; legal: boolean; requestedUi: boolean; truncated: boolean; entry: ViewItem;
  }[];
  expect(samples).toHaveLength(60);
  const thread = `model-${channel}-${Date.now()}`; let current = samples[0].entry;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items: [current], snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, busy: false, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
  } }));
  await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
  await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {} }));
  let reads = 0;
  await page.route("**/tool-results/*", route => { reads++; return route.fulfill({ status: 410 }); });
  const report = [];
  for (const sample of samples) {
    current = sample.entry;
    await page.goto(channel === "h5" ? "/?view=h5" : "/", { waitUntil: "domcontentloaded" });
    await expect(page.getByLabel("会话消息", { exact: true })).toBeVisible();
    if (sample.requestedUi && !sample.truncated) await expect(page.locator("[data-openui-block]").first()).toBeVisible({ timeout: 15000 });
    else await expect(page.locator("[data-openui-block]")).toHaveCount(0);
    // Wait for the official Renderer to settle; an alert records a safe fallback, not a successful UI.
    await page.waitForTimeout(60);
    const displayed = await page.locator("[data-openui-block]").count() > 0
      && await page.locator("[data-openui-block] [role=alert]").count() === 0
      && (await page.locator("[data-openui-block]").allTextContents()).some(t => t.trim().length > 0);
    if (!sample.legal || sample.truncated) expect(displayed).toBe(false);
    report.push({ id: sample.id, category: sample.category, channel, bytes: sample.bytes, legal: sample.legal,
      requestedUi: sample.requestedUi, truncated: sample.truncated, displayed });
  }
  expect(reads).toBe(0);
  writeFileSync(`../ag-ui/target/openui-model-browser-${channel}.json`, JSON.stringify(report, null, 2));
  await test.info().attach(`model-${channel}`, { body: JSON.stringify(report), contentType: "application/json" });
});

test("真实模型ToolResult引用经原来源解析后在PC/H5只读展示", async ({ page }) => {
  test.setTimeout(90000);
  const rows = JSON.parse(readFileSync("../ag-ui/target/openui-toolresult-projection.json", "utf8")) as { id: number; legal: boolean; entry: ViewItem; toolResult: object }[];
  expect(rows).toHaveLength(3);
  for (const channel of ["pc", "h5"]) for (const row of rows) {
    expect(row.legal).toBe(true);
    const thread = `reference-${channel}-${row.id}`;
    await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
    await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
      page: { items: [row.entry], snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0" },
      status: { syncState: "ready", activeRun: null, busy: false, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
    } }));
    await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
    await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {} }));
    await page.route(`**/api/v2/threads/${thread}/tool-results/*`, route => route.fulfill({ json: row.toolResult }));
    await page.goto(channel === "h5" ? "/?view=h5" : "/", { waitUntil: "domcontentloaded" });
    await expect(page.getByRole("region", { name: "工具结果" }).first()).toContainText("受控工具合成条目0");
    await expect(page.getByRole("region", { name: "工具结果" }).first()).toContainText(`controlled-result-${row.id}`);
    await expect(page.locator("[data-openui-block] [role=alert]")).toHaveCount(0);
  }
});
