import { test, expect } from "@playwright/test";
import { writeFile } from "node:fs/promises";

test("长回答流式和刷新后都展示完整 Markdown，长提问不截断", async ({ page }) => {
  const thread = "long-markdown-" + Date.now();
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  const question = "长文排版验证" + "用户正文".repeat(390) + "提问末尾";
  await input.fill(question); await input.press("Enter");
  const list = page.getByLabel("会话消息");
  await expect(list.getByText(question, { exact: true })).toBeAttached();
  const heading = list.getByRole("heading", { name: "完整回答" });
  await expect(heading).toBeAttached({ timeout: 20000 });
  await expect(list.getByText("长文结束标识")).toHaveCount(0);
  await expect(list.getByText("长文结束标识")).toBeInViewport({ timeout: 10000 });
  for (const reload of [false, true]) {
    if (reload) await page.reload();
    await expect(list.getByText(question, { exact: true })).toBeAttached();
    await expect(heading).toHaveCount(1);
    await expect(list.getByRole("table")).toContainText("保留格式");
    await expect(list.getByText("长文结束标识")).toBeAttached();
    await expect(list.getByRole("button", { name: /展开正文|加载完整回答/ })).toHaveCount(0);
  }
});

test("上滑自动接入更早消息并保持当前阅读位置", async ({ page }) => {
  await page.addInitScript(() => sessionStorage.setItem("session-chat.active-thread", "long-history"));
  await page.goto("/");
  const list = page.getByLabel("会话消息");
  await expect(list.getByRole("button", { name: /展开正文/ })).toBeInViewport();
  const first = list.getByText("历史消息 71", { exact: true });
  const older = page.waitForResponse(response => response.url().includes("/long-history/view?before="));
  await list.hover(); await page.mouse.wheel(0, -100000);
  await older;
  await expect(first).toBeInViewport();
  await expect.poll(() => list.evaluate(el => el.scrollTop)).toBeGreaterThan(1000);
  await expect.poll(() => first.evaluate(el => Math.abs(el.getBoundingClientRect().top -
    el.closest(".chat-message-scroll")!.getBoundingClientRect().top))).toBeLessThan(30);
  await page.mouse.wheel(0, -100000);
  await expect(list.getByText("历史消息 21", { exact: true })).toBeInViewport();
});

test("窄屏连续上翻超过300条，再下滑回到最新一页", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.setViewportSize({ width: 390, height: 844 });
  const thread = "window-" + Date.now();
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/v2/threads/${thread}/view*`, route => {
    const query = new URL(route.request().url()).searchParams;
    const newer = query.has("afterOrder");
    const start = newer ? Number(query.get("afterOrder")) + 1 : Number(query.get("before") ?? query.get("beforeOrder") ?? 351) - 50;
    const items = Array.from({ length: 50 }, (_, i) => {
      const n = start + i;
      return { itemId: String(n), orderKey: n, contentVersion: n, details: {},
        item: { kind: "message", role: "user", messageId: String(n), turnId: String(n), runId: String(n), text: "窗口消息 " + n } };
    });
    return route.fulfill({ json: { page: { items, eventCursor: "0", hasMore: newer ? start < 301 : start > 1,
      nextCursor: !newer && start > 1 ? String(start) : null }, status: { syncState: "ready", pendingCount: 0 } } });
  });
  await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": ready\n\n" }));
  await page.goto("/?view=h5");
  const list = page.getByLabel("会话消息");
  const row = (n: number) => list.getByText("窗口消息 " + n, { exact: true });
  await expect(row(350)).toBeInViewport();
  for (let start = 301; start > 1; start -= 50) {
    await list.evaluate(el => { el.scrollTop = 0; });
    await expect.poll(() => list.evaluate(el => el.scrollTop)).toBeGreaterThan(1000);
    await expect(row(start)).toBeInViewport();
  }
  await list.evaluate(el => { el.scrollTop = 0; });
  await expect(row(1)).toBeInViewport();
  await list.evaluate(el => { el.scrollTop = el.scrollHeight; });
  await expect(page.getByRole("button", { name: "加载较新消息" })).toHaveCount(0);
  await expect(row(300)).toBeInViewport();
  await list.evaluate(el => { el.scrollTop = el.scrollHeight; });
  await expect(row(350)).toBeInViewport();
  expect(errors).toEqual([]);
});

test("历史窗口、长正文及诊断面板只使用同一展示流", async ({ page, request }, info) => {
  const errors: string[] = [];
  page.on("pageerror", error => errors.push(error.message));
  const urls: string[] = [];
  page.on("request", request => urls.push(request.url()));
  await page.addInitScript(() => sessionStorage.setItem("session-chat.active-thread", "long-history"));
  await page.goto("/");
  await expect(page.getByRole("button", { name: "展开正文", exact: false })).toBeVisible({ timeout: 30000 });
  const articles = page.getByLabel("会话消息").locator("article");
  expect(await articles.count()).toBeLessThan(30);
  await page.getByRole("button", { name: "展开正文", exact: false }).click();
  await expect(page.getByText("大内容以纯文本分块显示", { exact: false })).toBeVisible();
  await expect(page.getByRole("button", { name: "下一页", exact: true })).toBeVisible();
  await page.getByRole("button", { name: "下一页", exact: true }).click();
  await expect(page.getByRole("button", { name: "上一页", exact: true })).toBeVisible();
  expect(urls.filter(url => url.includes("/api/v2/threads/long-history/events")).length).toBe(1);
  expect(urls.some(url => url.includes("/agent/chat/connect"))).toBe(false);
  expect(errors).toEqual([]);
  await page.screenshot({ path: "test-results/long-history.png", fullPage: true });
  await page.getByRole("button", { name: "收起正文", exact: false }).click();
  const older = page.waitForResponse(response => response.url().includes("/long-history/view?before="));
  await page.getByRole("button", { name: "加载更早", exact: true }).click();
  expect((await (await older).json()).page.items.length).toBe(50);
  await expect(page.getByRole("button", { name: "加载更早", exact: true })).toBeEnabled();
  await page.getByLabel("会话消息").hover();
  await page.mouse.wheel(0, -100000);
  await expect(page.getByText("历史消息 21", { exact: true })).toBeVisible();
  const scrollMetrics = await page.getByLabel("会话消息").evaluate(async element => {
    const frames: number[] = []; let previous = performance.now(), maxMounted = 0;
    for (let i = 0; i < 60; i++) {
      await new Promise<void>(resolve => requestAnimationFrame(now => {
        frames.push(now - previous); previous = now; element.scrollTop += 20;
        maxMounted = Math.max(maxMounted, element.querySelectorAll("article").length); resolve();
      }));
    }
    frames.sort((a, b) => a - b);
    return { p95FrameMs: frames[56], maxMounted, framesOver50Ms: frames.filter(value => value > 50).length };
  });
  expect(scrollMetrics.maxMounted).toBeLessThan(30);
  await writeFile(info.outputPath("scroll-benchmark.json"), JSON.stringify(scrollMetrics, null, 2));
  const response = await request.get("/api/v2/threads/long-history/view");
  const body = await response.body(); expect(body.length).toBeLessThan(256 * 1024);
});

test("窄屏可发送且会话切换后旧响应不能覆盖新会话", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.addInitScript(() => sessionStorage.setItem("session-chat.active-thread", "long-history"));
  await page.route("**/api/v2/threads/long-history/view", async route => {
    await new Promise(resolve => setTimeout(resolve, 500)); await route.continue();
  });
  await page.goto("/");
  await page.getByRole("button", { name: "新建对话", exact: true }).click();
  await expect(page.getByPlaceholder("向海豚提问，或按@调用技能")).toBeVisible();
  await expect(page.getByText("发送一条消息，开始会话。", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "展开正文", exact: false })).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/mobile.png", fullPage: true });
});

test("新会话发送和审批答复跟随增量更新", async ({ page }) => {
  const thread = "browser-" + Date.now();
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await expect(input).toBeVisible({ timeout: 30000 });
  await input.fill("请写入审批测试笔记"); await input.press("Enter");
  const bar = page.getByRole("region", { name: "审批", exact: true });
  await expect(bar).toBeVisible({ timeout: 30000 });
  const reject = bar.getByRole("button", { name: "放弃本次操作", exact: true });
  await expect(reject).toBeVisible({ timeout: 30000 });
  await reject.click();
  await expect(bar).toHaveAttribute("data-state", "finished", { timeout: 30000 });
  await expect(bar.getByText("本次操作未执行", { exact: false })).toBeVisible();
  await bar.getByRole("button", { name: "收起审批结果", exact: true }).click();
  await expect(bar).toBeHidden({ timeout: 30000 });
  await expect(page.getByLabel("会话消息").getByText("完成。", { exact: false })).toBeVisible({ timeout: 30000 });
});
