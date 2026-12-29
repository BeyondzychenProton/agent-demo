import { test, expect } from "@playwright/test";

for (const mode of ["light", "dark", "h5"]) {
  test(`首字前显示思考状态，刷新后恢复，正文开始时移除（${mode}）`, async ({ page }, testInfo) => {
    const thread = "thinking-" + Date.now();
    if (mode === "h5") await page.setViewportSize({ width: 375, height: 740 });
    await page.addInitScript(({ thread, mode }) => {
      sessionStorage.setItem("session-chat.active-thread", thread);
      if (mode === "dark") localStorage.setItem("haizhuo.user-theme", "dark");
    }, { thread, mode });
    const message = { kind: "message", turnId: "turn", runId: "run", messageId: "user", role: "user", text: "帮我查一下明天的会议" };
    const command = { commandId: "command", turnId: "turn", runId: "run", status: "running", acceptedAt: Date.now() - 5000 };
    const status = { syncState: "ready", activeRun: "run", pendingCount: 0, commands: [command], busy: true };
    await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
      page: { items: [{ itemId: "user", orderKey: 1, contentVersion: 1, details: {}, item: message }], eventCursor: "0", hasMore: false },
      status,
    } }));
    let release!: () => void;
    const firstToken = new Promise<void>(resolve => { release = resolve; });
    await page.route(`**/api/v2/threads/${thread}/events*`, async route => {
      await firstToken;
      const item = { itemId: "answer", orderKey: 2, contentVersion: 1, details: {},
        item: { ...message, messageId: "answer", role: "assistant", partial: true, text: "明天有两场会议" } };
      await route.fulfill({ contentType: "text/event-stream", body: `event: item\ndata: ${JSON.stringify({ cursor: "1", item })}\n\n` });
    });
    await page.goto(mode === "h5" ? "/?view=h5" : "/");
    const transcript = page.getByLabel("会话消息");
    const thinking = transcript.getByRole("status");
    await expect(thinking).toContainText("正在思考");
    await page.reload();
    await expect(thinking).toBeInViewport();
    await expect(thinking).toContainText(/正在思考.*秒/);
    await page.screenshot({ path: testInfo.outputPath("thinking.png") });
    release();
    await expect(transcript.getByText("明天有两场会议")).toBeVisible();
    await expect(thinking).toHaveCount(0);
    if (mode === "h5") {
      await page.getByRole("button", { name: "新对话", exact: true }).click();
      await expect(page.getByText("你好，我是海卓大脑")).toBeVisible();
      await expect(thinking).toHaveCount(0);
    }
  });
}

test("提交已接收但展示流延迟时立即显示消息并禁止再次提交", async ({ page }) => {
  const thread = "submit-delay-" + Date.now();
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/sessions/${thread}/turns`, route => route.fulfill({
    contentType: "application/json", body: JSON.stringify({ commandId: route.request().postDataJSON().request_id, turnId: "turn", runId: null, status: "queued" }),
  }));
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await expect(page.getByText("发送一条消息，开始会话。", { exact: true })).toBeVisible();
  await input.fill("提交后应立即可见的消息");
  await input.press("Enter");
  await expect.soft(page.getByLabel("会话消息").getByText("提交后应立即可见的消息", { exact: true })).toBeVisible({ timeout: 1000 });
  await expect.soft(input).toBeDisabled({ timeout: 1000 });
  await expect(page.getByLabel("会话消息").getByRole("status")).toContainText("正在准备回复");
  await expect(page.getByRole("button", { name: "发送消息", exact: true })).toBeDisabled();
  await page.reload();
  await expect(page.getByLabel("会话消息").getByText("提交后应立即可见的消息", { exact: true })).toBeVisible();
  await expect(input).toBeDisabled();
});

test("真实慢速回复期间锁定直到完成且本地消息与权威消息不重复", async ({ page }) => {
  const thread = "submit-running-" + Date.now();
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("慢速验证消息"); await input.press("Enter");
  const bubble = page.getByLabel("会话消息").getByText("慢速验证消息", { exact: true });
  await expect(bubble).toBeVisible(); await expect(input).toBeDisabled();
  await page.reload();
  await expect(bubble).toHaveCount(1); await expect(input).toBeDisabled();
  await expect(page.getByLabel("会话消息").getByText("完成。", { exact: false })).toBeVisible({ timeout: 20000 });
  await expect(page.getByLabel("会话消息").getByRole("status")).toHaveCount(0);
  await expect(input).toBeEnabled({ timeout: 10000 }); await expect(bubble).toHaveCount(1);
});

test("网络结果不明时保留消息和锁且只重试同一请求", async ({ page }) => {
  const thread = "submit-unknown-" + Date.now(); const bodies: unknown[] = [];
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/sessions/${thread}/turns`, route => {
    bodies.push(route.request().postDataJSON());
    return bodies.length === 1 ? route.abort("failed") : route.fulfill({ contentType: "application/json",
      body: JSON.stringify({ commandId: route.request().postDataJSON().request_id, turnId: "same-turn", runId: null, status: "queued" }) });
  });
  await page.goto("/"); const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("网络异常测试消息"); await input.press("Enter");
  await expect(page.getByLabel("会话消息").getByText("网络异常测试消息", { exact: true })).toBeVisible();
  await expect(input).toBeDisabled();
  await expect(page.getByRole("button", { name: "重试同一请求" })).toBeVisible();
  await expect(page.getByLabel("会话消息").getByRole("status")).toHaveCount(0);
  await page.getByRole("button", { name: "重试同一请求" }).click();
  await expect.poll(() => bodies.length).toBe(2); expect(bodies[1]).toEqual(bodies[0]);
  await expect(page.getByRole("button", { name: "重试同一请求" })).toHaveCount(0);
  await expect(input).toBeDisabled();
});

test("回执缺状态或命令编号不匹配时保持待确认，直至原请求得到有效回执", async ({ page }) => {
  const ids: string[] = [];
  await page.route("**/api/sessions/*/turns", route => {
    const id = route.request().postDataJSON().request_id;
    ids.push(id);
    return route.fulfill({ json: { commandId: ids.length === 2 ? "unrelated" : id,
      turnId: "turn", status: ids.length === 1 ? undefined : "queued" } });
  });
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("核对提交回执");
  await input.press("Enter");
  const retry = page.getByRole("button", { name: "重试同一请求" });
  for (let n = 1; n <= 2; n++) {
    await expect.poll(() => ids.length).toBe(n);
    await expect(retry).toBeVisible();
    await expect(input).toBeDisabled();
    await retry.click();
  }
  await expect.poll(() => ids.length).toBe(3);
  await expect(retry).toHaveCount(0);
  expect(new Set(ids).size).toBe(1);
});

test("阅读旧历史时主动发送也能立即看到自己的消息", async ({ page }) => {
  await page.addInitScript(() => sessionStorage.setItem("session-chat.active-thread", "long-history"));
  await page.route("**/api/sessions/long-history/turns", route => route.fulfill({ contentType: "application/json",
    body: JSON.stringify({ commandId: route.request().postDataJSON().request_id, turnId: "new-turn", runId: null, status: "queued" }) }));
  await page.goto("/");
  const transcript = page.getByLabel("会话消息");
  // 等待历史窗口首次定位到长正文末尾，避免初始化滚动覆盖用户向上阅读的动作。
  await expect(transcript.getByRole("button", { name: /展开正文/ })).toBeInViewport();
  await transcript.hover(); await page.mouse.wheel(0, -100000);
  await expect(page.getByText("历史消息 71", { exact: true })).toBeVisible();
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("从旧历史发送的新消息"); await input.press("Enter");
  await expect(transcript.getByText("从旧历史发送的新消息", { exact: true })).toBeVisible();
  await expect(input).toBeDisabled();
});
