import { test, expect } from "@playwright/test";
import type { ChatItem } from "../../src/types/chat";

test("思考过程默认收起，手动展开后逐段显示，正文到达后可一键回看", async ({ page }, testInfo) => {
  const thread = `thought-${Date.now()}`;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("思考流验证：我明天有哪些会议？");
  await input.press("Enter");
  const thought = page.locator('[data-variant="think"]');
  const toggle = page.locator('[data-live] [data-process-activity="thinking"]');
  await expect(toggle).toHaveAttribute("aria-expanded", "false", { timeout: 10000 });
  await expect(toggle).toHaveAccessibleName("正在思考");
  await expect(thought).toHaveCount(0);
  await toggle.click();
  await expect(thought).toHaveText("先核对日期和时区。", { timeout: 10000 });
  await expect(thought).toHaveText("先核对日期和时区。再查看当天的会议安排。");
  await expect(page.getByText("明天上午有一场会议。")).toHaveCount(0);
  await page.screenshot({ path: testInfo.outputPath("thinking-stream.png") });
  await expect(page.getByText("明天上午有一场会议。", { exact: true })).toBeVisible();
  await expect(thought).toBeHidden();
  await page.getByRole("button", { name: "思考过程", exact: true }).click();
  await expect(thought).toBeVisible();
  await expect(page.getByLabel("回答操作", { exact: true })).toHaveCount(1);
  await page.reload();
  await expect(page.getByRole("button", { name: "思考过程", exact: true })).toHaveAttribute("aria-expanded", "false");
  await page.getByRole("button", { name: "思考过程", exact: true }).click();
  await expect(thought).toHaveText("先核对日期和时区。再查看当天的会议安排。");
  await expect(page.getByText("明天上午有一场会议。", { exact: true })).toBeVisible();
});

test("后端增量分类归入过程，执行中无操作栏，完成与刷新后只有最终回答可评价", async ({ page }) => {
  const thread = `narration-${Date.now()}`;
  const preamble = "我先看下预约流程和当前时间。";
  const final = "查到参会人了，请补充会议时长。";
  const entry = (item: ChatItem, orderKey: number) => ({
    itemId: item.kind === "message" ? item.messageId : item.toolCallId,
    orderKey, contentVersion: 1, item, details: {},
  });
  const items = [
    entry({ kind: "message", messageId: "user", turnId: "turn", runId: "run", role: "user", text: "帮我预约会议" }, 1),
    entry({ kind: "message", messageId: "preamble", turnId: "turn", runId: "run", role: "assistant", purpose: "commentary", completion: "completed", text: preamble, partial: false }, 2),
    entry({ kind: "tool-card", toolCallId: "tool", turnId: "turn", runId: "run", name: "get_current_time", displayTitle: "查询时间", status: "completed" }, 3),
    entry({ kind: "message", messageId: "final", turnId: "turn", runId: "run", role: "assistant", purpose: "final", completion: "completed", text: final, partial: false }, 4),
  ];
  let completed = false;
  let release!: () => void;
  const toolReady = new Promise<void>(resolve => { release = resolve; });
  const status = () => ({ syncState: "ready", activeRun: completed ? null : "run", execSeq: 4, inboxSeq: 1, revision: 1, pendingCount: 0 });
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items: completed ? items : [items[0], { ...items[1], item: { ...items[1]!.item, purpose: "unconfirmed" } }], snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0", projectionUpdatedAt: 1 },
    status: status(),
  } }));
  await page.route(`**/api/v2/threads/${thread}/events*`, async route => {
    await toolReady;
    const events = items.slice(1).map(item => `event: item\ndata: ${JSON.stringify({ cursor: "4", item: { ...item, contentVersion: 2 } })}\n\n`).join("");
    await route.fulfill({ contentType: "text/event-stream", body: `${events}event: status\ndata: ${JSON.stringify(status())}\n\n` });
  });
  await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {
    final: { contentHash: "final-hash", canRegenerate: false, versions: [], feedback: {} },
  } }));
  await page.goto("/");
  await expect(page.getByText(preamble, { exact: true })).toBeVisible();
  await expect(page.getByText("正在执行", { exact: true })).toHaveCount(0);
  await expect(page.getByLabel("回答操作", { exact: true })).toHaveCount(0);
  completed = true;
  release();
  await expect(page.getByText(final, { exact: true })).toBeVisible();
  await expect(page.getByText(preamble, { exact: true })).toHaveCount(0);
  await expect(page.getByLabel("回答操作", { exact: true })).toHaveCount(1);
  const process = page.locator("[data-step-process]");
  const header = process.locator(".dsh-turn-process");
  await expect(header).toHaveAttribute("aria-expanded", "false");
  await header.click();
  await process.getByRole("button", { name: "已调用工具", exact: true }).click();
  await expect(process.getByText(preamble, { exact: true })).toBeVisible();
  await expect(process.getByLabel("回答操作", { exact: true })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "复制回答", exact: true })).toHaveCount(1);
  await page.reload();
  await expect(page.getByText(final, { exact: true })).toBeVisible();
  await expect(page.getByText(preamble, { exact: true })).toHaveCount(0);
  await expect(page.getByLabel("回答操作", { exact: true })).toHaveCount(1);
});

test("真实日志经过工具调用后明确区分说明与最终回答，刷新和回答接口保持一致", async ({ page }) => {
  const thread = `narration-real-${Date.now()}`;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("过程说明验证：帮我预约会议"); await input.press("Enter");
  await expect(page.getByRole("button", { name: "重新生成回答", exact: true })).toBeVisible({ timeout: 30000 });
  const response = await page.request.get(`/api/v2/threads/${thread}/view`);
  const data = await response.json();
  const messages = data.page.items.map((entry: { item: ChatItem }) => entry.item).filter((item: ChatItem) => item.kind === "message" && item.role === "assistant");
  expect(messages.map((item: { purpose: string }) => item.purpose)).toEqual(["commentary", "final"]);
  expect(messages.map((item: { completion: string }) => item.completion)).toEqual(["completed", "completed"]);
  expect(data.page.items.find((entry: { item: ChatItem }) => entry.item.kind === "tool-card").item.status).toBe("completed");
  await expect(page.getByLabel("回答操作", { exact: true })).toHaveCount(1);
  const preamble = messages[0].messageId;
  expect((await page.request.get(`/api/threads/${thread}/answers/${preamble}/variants/original`)).status()).toBe(400);
  expect((await page.request.put(`/api/threads/${thread}/answers/${preamble}/feedback`, { data: { version_key: "original", rating: "up", reason: "", expected_revision: 0 } })).status()).toBe(400);
  await page.locator(".dsh-turn-process").click();
  await page.locator("[data-step-process]").getByRole("button", { name: "已调用工具", exact: true }).click();
  await expect(page.locator("[data-step-process]").getByText("我先看下预约流程和当前时间。", { exact: true })).toBeVisible();
  await expect(page.locator("[data-step-process]").getByLabel("回答操作", { exact: true })).toHaveCount(0);
  await page.reload();
  await expect(page.getByText("查到参会人了，请补充会议时长。", { exact: true })).toBeVisible();
  await expect(page.getByLabel("回答操作", { exact: true })).toHaveCount(1);
});

for (const sample of [
  { name: "执行中默认折叠过程说明", purpose: "commentary", completion: "completed", actions: 0, process: 1, live: true },
  { name: "分页中单独一条过程说明", purpose: "commentary", completion: "completed", actions: 0, process: 1 },
  { name: "已经落定但未确认用途的消息", purpose: "unconfirmed", completion: "completed", actions: 0, process: 0 },
  { name: "不完整的最终输出", purpose: "final", completion: "incomplete", actions: 0, process: 0 },
  { name: "缺少分类的旧消息", purpose: undefined, completion: undefined, actions: 0, process: 0 },
] as const) {
  test(`${sample.name}不会靠位置获得回答操作`, async ({ page }) => {
    const thread = `classification-${Date.now()}`;
    await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
    await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
      page: { items: [{ itemId: "message:single", orderKey: 1, contentVersion: 1, details: {}, item: {
        kind: "message", messageId: "single", turnId: "turn", runId: "run", role: "assistant", text: "测试消息", partial: false,
        purpose: sample.purpose, completion: sample.completion,
      } }], snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0", projectionUpdatedAt: 1 },
      status: { syncState: "ready", activeRun: "live" in sample ? "run" : null, execSeq: 1, inboxSeq: 0, revision: 1, pendingCount: 0 },
    } }));
    await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
    await page.goto("/");
    await expect(page.getByPlaceholder("向海豚提问，或按@调用技能")).toBeVisible();
    await expect(page.getByLabel("回答操作", { exact: true })).toHaveCount(sample.actions);
    await expect(page.locator("[data-step-process]")).toHaveCount(sample.process);
    if ("live" in sample) {
      const toggle = page.locator("[data-live] [data-process-activity]");
      await expect(toggle).toHaveAttribute("aria-expanded", "false");
      await expect(page.getByText("测试消息")).toBeHidden();
      await toggle.click();
      await expect(page.getByText("测试消息")).toBeVisible();
    }
    if (!sample.process) await expect(page.getByText("测试消息", { exact: true })).toBeVisible();
    if (sample.completion === "incomplete") await expect(page.getByText("本次输出未完成。", { exact: true })).toBeVisible();
  });
}
