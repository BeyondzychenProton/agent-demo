import { test, expect } from "@playwright/test";
test("正式消息入口HTML-only、禁止态、完成态及迟到响应", async ({ page }) => {
  let reads = 0;
  await page.route("**/api/sessions/*/html-artifacts/*", async route => { reads++; await route.fulfill({ json: { artifactId: "0123456789abcdef0123456789abcdef", title: "模拟趋势", summary: "这是受控测试数据", html: "<p>local</p>", sha256: "a".repeat(64), bytes: 12 } }); });
  await page.goto("/tests/fixtures/html-artifact.html");
  await expect(page.getByText("模拟趋势")).toBeVisible();
  expect(reads).toBe(1);
  for (const mode of [{ item: { partial: true, completion: "streaming" } }, { item: { completion: "incomplete" } }, { inProcess: true }, { entry: { details: { text: { bytes: 1000, encoding: "text" } } } }, { enabled: false }]) {
    await page.evaluate(mode => (window as any).showArtifact({ ...mode, key: JSON.stringify(mode) }), mode);
    await expect(page.getByText("模拟趋势")).toHaveCount(0);
    await page.waitForTimeout(100); expect(reads).toBe(1);
  }
  await page.evaluate(() => (window as any).showArtifact({ key: "completed-again" }));
  await expect(page.getByText("模拟趋势")).toBeVisible(); expect(reads).toBe(2);
});
test("长正文必须完整读取全部分页后才激活HTML", async ({ page }) => {
  let reads = 0, pages = 0, release: () => void = () => {};
  const secondPage = new Promise<void>(resolve => { release = resolve; });
  await page.route("**/api/sessions/*/html-artifacts/*", route => { reads++; return route.fulfill({ json: { artifactId: "0123456789abcdef0123456789abcdef", title: "完整长文可视化", summary: "模拟", html: "<p>full</p>", sha256: "a".repeat(64), bytes: 11 } }); });
  await page.route("**/api/v2/threads/test-session/items/answer/content?*", async route => {
    pages++;
    if (new URL(route.request().url()).searchParams.get("cursor") === "0") await route.fulfill({ json: { blocks: ['完整回答\n\n::html-artifact{id="'], nextCursor: "1" } });
    else { await secondPage; await route.fulfill({ json: { blocks: ['0123456789abcdef0123456789abcdef"}'], nextCursor: null } }); }
  });
  await page.goto("/tests/fixtures/html-artifact.html?preview");
  await expect(page.getByRole("button", { name: "加载完整回答及可视化" })).toBeVisible(); expect(reads).toBe(0);
  await page.getByRole("button", { name: "加载完整回答及可视化" }).click(); await expect.poll(() => pages).toBe(2); expect(reads).toBe(0);
  release(); await expect(page.getByText("完整长文可视化")).toBeVisible(); expect(reads).toBe(1);
  await expect(page.getByText("::html-artifact{", { exact: false })).toHaveCount(0);
});
test("同一AST混排Markdown/OpenUI/HTML，切到重写版本不读取产物", async ({ page }) => {
  let reads = 0;
  const ref = '::html-artifact{id="0123456789abcdef0123456789abcdef"}';
  await page.route("**/api/sessions/*/html-artifacts/*", route => { reads++; return route.fulfill({ json: { artifactId: "0123456789abcdef0123456789abcdef", title: "混排可视化", summary: "模拟", html: "<p>mix</p>", sha256: "a".repeat(64), bytes: 10 } }); });
  await page.route("**/api/v2/threads/test-session/view", route => route.fulfill({ json: { page: { items: [], nextCursor: null, hasMore: false, eventCursor: "0" }, status: { syncState: "ready", activeRun: null, execSeq: 0, inboxSeq: 0, revision: 1, pendingCount: 0 } } }));
  await page.route("**/api/v2/threads/test-session/events?*", route => route.fulfill({ contentType: "text/event-stream", body: ": isolated fixture\n\n" }));
  await page.route("**/api/threads/test-session/answers/metadata", route => route.fulfill({ json: { answer: { contentHash: "test", canRegenerate: false, versions: [{ id: "variant-1", status: "COMPLETED" }], feedback: {} } } }));
  await page.route("**/api/threads/test-session/answers/answer/variants/variant-1", route => route.fulfill({ json: { id: "variant-1", status: "COMPLETED", text: `重写版本\n\n${ref}` } }));
  await page.goto("/tests/fixtures/html-artifact.html?actions");
  await expect(page.getByText("混排可视化")).toBeVisible();
  await page.evaluate(text => (window as any).showArtifact({ openUi: true, item: { text } }), `**文字结论**\n\n${ref}\n\n\`\`\`openui-lang\nroot=Stack([TextContent("OpenUI混排内容")])\n\`\`\`\n\n<script>window.untrustedExecuted=true</script>`);
  await expect(page.getByText("文字结论", { exact: true })).toBeVisible();
  await expect(page.locator(".chat-openui").getByText("OpenUI混排内容", { exact: true })).toBeVisible();
  await expect(page.getByText("混排可视化")).toBeVisible();
  expect(await page.evaluate(() => (window as any).untrustedExecuted)).toBeUndefined();
  const originalReads = reads;
  await page.getByRole("button", { name: "下一个回答版本" }).click();
  await expect(page.getByText("重写版本", { exact: true })).toBeVisible();
  await expect(page.getByText("混排可视化")).toHaveCount(0); await expect(page.locator("iframe")).toHaveCount(0);
  expect(reads).toBe(originalReads);
});
test("撤销期间晚到正文不能挂载旧可视化", async ({ page }) => {
  let release: () => void = () => {};
  const paused = new Promise<void>(resolve => { release = resolve; });
  let reached = false;
  await page.route("**/api/sessions/*/html-artifacts/*", async route => { reached = true; await paused; await route.fulfill({ json: { artifactId: "0123456789abcdef0123456789abcdef", title: "迟到的旧内容", summary: "模拟", html: "<p>old</p>", sha256: "a".repeat(64), bytes: 10 } }).catch(() => {}); });
  await page.goto("/tests/fixtures/html-artifact.html");
  await expect.poll(() => reached).toBe(true);
  await page.evaluate(() => (window as any).showArtifact({ enabled: false }));
  release();
  await expect(page.getByText("可视化仅在获准的原会话客户端查看。")).toBeVisible();
  await expect(page.getByText("迟到的旧内容")).toHaveCount(0); await expect(page.locator("iframe")).toHaveCount(0);
});
