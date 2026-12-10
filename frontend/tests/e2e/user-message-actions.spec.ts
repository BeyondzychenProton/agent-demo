import { test, expect } from "@playwright/test";

test("用户消息悬停显示复制，复制完整文本", async ({ page, context }) => {
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  const thread = "user-actions";
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route("**/api/**", route => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/auth/me") return route.fulfill({ json: { userId: 6, name: "测试用户" } });
    if (path.endsWith("/view")) return route.fulfill({ json: { page: { items: [{ itemId: "user", orderKey: 1, contentVersion: 1, details: {}, item: {
      kind: "message", messageId: "user", turnId: "t", runId: "r", role: "user", text: "测试用户消息", completion: "completed"
    } }], hasMore: false, eventCursor: "0" }, status: { syncState: "ready", pendingCount: 0, revision: 1 } } });
    if (path.endsWith("/events")) return route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" });
    return route.fulfill({ json: { items: [], threads: [], skills: [] } });
  });
  await page.goto("/");
  const message = page.locator(".chat-user-message");
  await expect(message).toContainText("测试用户消息");
  await page.mouse.move(0, 0);
  await expect(message.locator(".chat-user-actions")).toHaveCSS("opacity", "0");
  await message.hover();
  await expect(message.locator(".chat-user-actions")).toHaveCSS("opacity", "1");
  await message.getByRole("button", { name: "复制用户消息", exact: true }).click();
  await expect(message.getByRole("button", { name: "已复制用户消息", exact: true })).toBeVisible();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe("测试用户消息");
});
