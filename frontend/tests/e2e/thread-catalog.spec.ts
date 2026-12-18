import { expect, test, type Page } from "@playwright/test";

async function openCatalog(page: Page, active: string) {
  const threads = Array.from({ length: 24 }, (_, index) => ({
    id: `catalog-${index}`, name: `对话${index}`, agentId: "chat", archived: false,
    createdAt: "2026-01-01T00:00:00Z", updatedAt: new Date(Date.UTC(2026, 0, 24 - index)).toISOString(),
  }));
  const calls = { lists: 0, pins: 0 };
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), active);
  await page.route("**/agui/run/threads?*", route => {
    calls.lists++;
    const more = new URL(route.request().url()).searchParams.get("cursor") === "second";
    return route.fulfill({ json: { threads: more ? threads.slice(20) : threads.slice(0, 20), nextCursor: more ? null : "second" } });
  });
  await page.route("**/api/chat/sidebar", route => {
    calls.pins++;
    return route.fulfill({ json: { pinned: ["catalog-1"] } });
  });
  await page.goto("/");
  const sidebar = page.getByRole("complementary", { name: "会话列表", exact: true });
  const rows = sidebar.locator(".chat-thread-title");
  await expect(rows).toHaveCount(20);
  await expect(rows.first()).toHaveText("对话1");
  return { calls, sidebar, rows };
}

test("滚动接近底部自动翻页，返回会话保留分页、置顶、选中项和滚动位置", async ({ page }) => {
  const { calls, sidebar, rows } = await openCatalog(page, "catalog-22");
  const scroll = sidebar.locator('[data-slot="scroll-area-viewport"]');
  expect(calls.lists).toBe(1);
  await scroll.evaluate(el => { el.scrollTop = el.scrollHeight - el.clientHeight - 50; });
  await expect(rows).toHaveCount(24);
  await expect(sidebar.getByRole("button", { name: "加载更多" })).toHaveCount(0);
  const top = await scroll.evaluate(el => { el.scrollTop = 250; return el.scrollTop; });
  expect(top).toBeGreaterThan(0);
  const pins = calls.pins;
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await page.getByRole("button", { name: "返回会话" }).click();
  await expect(sidebar).toBeVisible();
  expect(await rows.count()).toBe(24);
  await expect(rows.nth(22)).toHaveAttribute("aria-current", "true");
  await expect(page.getByRole("button", { name: "修改会话名称" })).toHaveText("对话22");
  expect(await scroll.evaluate(el => el.scrollTop)).toBe(top);
  expect(calls).toEqual({ lists: 2, pins });
});

test("H5 历史滚动翻页失败保留已有行，手动重试一次后到末页停止", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 760 });
  let pages = 0;
  const threads = Array.from({ length: 20 }, (_, i) => ({ id: "mobile-" + i, name: "历史" + i,
    agentId: "chat", updatedAt: "2026-01-01T00:00:00Z", createdAt: "2026-01-01T00:00:00Z" }));
  await page.route("**/agui/run/threads?*", route => {
    if (!new URL(route.request().url()).searchParams.has("cursor"))
      return route.fulfill({ json: { threads, nextCursor: "more" } });
    if (++pages === 1) return route.fulfill({ status: 503 });
    return route.fulfill({ json: { threads: [{ ...threads[0], id: "last" }], nextCursor: null } });
  });
  await page.goto("/?view=h5");
  await page.getByRole("button", { name: "历史", exact: true }).click();
  const list = page.locator(".h5-history-list");
  const rows = list.locator(".h5-thread");
  await expect(rows).toHaveCount(20);
  await list.evaluate(el => { el.scrollTop = el.scrollHeight; });
  const retry = list.getByRole("button", { name: "加载失败，点击重试" });
  await expect(retry).toBeVisible();
  await expect(rows).toHaveCount(20);
  expect(pages).toBe(1);
  await retry.click();
  await expect(rows).toHaveCount(21);
  await list.evaluate(el => { el.scrollTop = el.scrollHeight; });
  await expect(retry).toHaveCount(0);
  expect(pages).toBe(2);
});

test("搜索时只过滤已加载的对话，过期游标由用户点击重新加载首页", async ({ page }) => {
  const { calls, sidebar, rows } = await openCatalog(page, "catalog-8");
  let expired = 0;
  await page.route("**/agui/run/threads?*cursor=*", route => {
    expired++;
    return route.fulfill({ status: 400 });
  });
  await sidebar.getByRole("button", { name: "搜索对话" }).click();
  const search = sidebar.getByRole("searchbox");
  await search.fill("对话17");
  await expect(rows).toHaveCount(1);
  await search.press("Escape");
  await expect(rows).toHaveCount(20);
  expect(expired).toBe(0);
  await sidebar.locator('[data-slot="scroll-area-viewport"]').evaluate(el => { el.scrollTop = el.scrollHeight; });
  await sidebar.getByRole("button", { name: "分页已过期，点击重新加载列表" }).click();
  await expect.poll(() => calls.lists).toBe(2);
  await expect(rows).toHaveCount(20);
  expect(expired).toBe(1);
});

test("已有会话被接收后只在非置顶组内前移，保留标题和列表节点", async ({ page }) => {
  await page.route("**/api/sessions/catalog-8/turns", route => route.fulfill({
    json: { commandId: route.request().postDataJSON().request_id, turnId: "turn", status: "queued" },
  }));
  const { calls, rows } = await openCatalog(page, "catalog-8");
  const before = { ...calls };
  const original = await rows.nth(8).elementHandle();
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("继续追问");
  await input.press("Enter");
  await expect(rows.nth(1)).toHaveText("对话8");
  await expect(rows.first()).toHaveText("对话1");
  expect(await rows.nth(1).evaluate((el, old) => el === old, original)).toBe(true);
  await expect(rows.nth(1)).toHaveAttribute("aria-current", "true");
  expect(calls).toEqual(before);
});

test("新会话提交后只插入一次，慢速回答直到结束都不重拉列表或置顶", async ({ page }) => {
  const calls = { lists: 0, pins: 0 };
  page.on("request", request => {
    const path = new URL(request.url()).pathname;
    if (request.method() === "GET" && path === "/agui/run/threads") calls.lists++;
    if (path === "/api/chat/sidebar") calls.pins++;
  });
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), "catalog-new-" + Date.now());
  await page.goto("/");
  const rows = page.locator(".chat-thread-title");
  await expect(rows.first()).toBeVisible();
  const initial = await rows.count();
  expect(calls.lists).toBe(1);
  const before = { ...calls };
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await page.getByRole("button", { name: "返回会话" }).click();
  await expect(rows).toHaveCount(initial);
  expect(calls).toEqual(before);
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("慢速验证新对话");
  await input.press("Enter");
  const active = page.locator('.chat-thread-title[aria-current="true"]');
  await expect(active).toHaveText("慢速验证新对话");
  const node = await active.elementHandle();
  await expect(page.getByLabel("会话消息").getByText("完成。", { exact: false })).toBeVisible({ timeout: 20000 });
  await expect(rows).toHaveCount(initial + 1);
  expect(await active.evaluate((el, old) => el === old, node)).toBe(true);
  expect(calls).toEqual(before);
});
