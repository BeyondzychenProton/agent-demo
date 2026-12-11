import { test, expect } from "@playwright/test";

test("标题事件只更新对应会话，保留已加载列表、节点、选中项和滚动位置", async ({ page }) => {
  const threads = Array.from({ length: 40 }, (_, n) => ({ id: `title-${n}`, name: `原会话${n}`,
    agentId: "chat", createdAt: "2026-12-11T00:00:00Z", updatedAt: "2026-12-11T00:00:00Z", metadata: {} }));
  let lists = 0;
  let connections = 0;
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.addInitScript(() => sessionStorage.setItem("session-chat.active-thread", "title-0"));
  await page.route("**/agui/run/**", route => {
    const path = new URL(route.request().url()).pathname;
    if (route.request().method() === "PATCH") return route.fulfill({ json: { id: "title-0", name: "我的会议安排", titleRevision: 2 } });
    if (path === "/agui/run/threads") { lists++; return route.fulfill({ json: { threads, nextCursor: null } }); }
    return route.continue();
  });
  await page.route("**/api/**", async route => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/auth/me") return route.fulfill({ json: { userId: 1, name: "标题测试", admin: false, mustChangePassword: false } });
    if (path === "/api/chat/sidebar") return route.fulfill({ json: { pinned: [] } });
    if (path.endsWith("/view")) return route.fulfill({ json: { page: { items: [], eventCursor: "0", hasMore: false },
      status: { syncState: "ready", activeRun: "run", pendingCount: 0, revision: 0 } } });
    if (path.endsWith("/events")) {
      connections++;
      await gate;
      return route.fulfill({ contentType: "text/event-stream", body:
        'event: status\ndata: {"syncState":"ready","activeRun":null,"pendingCount":0,"revision":1}\n\n'
        + 'event: thread-title\ndata: {"id":"title-0","name":"18会议室下午3点空闲查询","titleRevision":1}\n\n' });
    }
    return route.fulfill({ json: { items: [], threads: [], skills: [], capabilities: {} } });
  });
  await page.goto("/");
  const sidebar = page.getByRole("complementary", { name: "会话列表" });
  const rows = sidebar.locator(".chat-thread-title");
  await expect(rows).toHaveCount(40);
  const first = rows.first();
  const node = await first.elementHandle();
  await expect(first).toHaveAttribute("aria-current", "true");
  const scroll = sidebar.locator('[data-slot="scroll-area-viewport"]');
  await scroll.evaluate(element => { element.scrollTop = 400; });
  const position = await scroll.evaluate(element => element.scrollTop);
  expect(position).toBeGreaterThan(0);
  const before = lists;
  release();
  await expect(page.getByRole("button", { name: "修改会话名称", exact: true })).toHaveText("18会议室下午3点空闲查询");
  await expect(first).toHaveText("18会议室下午3点空闲查询");
  await expect(rows).toHaveCount(40);
  await expect(first).toHaveAttribute("aria-current", "true");
  await expect(rows.nth(1)).toHaveText("原会话1");
  expect(await scroll.evaluate(element => element.scrollTop)).toBe(position);
  expect(await first.evaluate((element, original) => element === original, node)).toBe(true);
  expect(lists).toBe(before);
  // 模拟手动改名后重连收到旧版本事件，界面不能被旧自动标题覆盖。
  await page.getByRole("button", { name: "修改会话名称", exact: true }).click();
  await page.getByRole("textbox", { name: "会话名称", exact: true }).fill("我的会议安排");
  await page.getByRole("button", { name: "保存会话名称", exact: true }).click();
  await expect(first).toHaveText("我的会议安排");
  const previousConnections = connections;
  await expect.poll(() => connections, { timeout: 10000 }).toBeGreaterThan(previousConnections);
  await expect(first).toHaveText("我的会议安排");
  expect(lists).toBe(before);
});
