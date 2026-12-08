import { test, expect, type Page } from "@playwright/test";
import type { ViewItem } from "../../src/readmodel/threadStore";

const placeholder = "向海豚提问，或按@调用技能";
async function toggle(page: Page, target: "深色" | "浅色") {
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: `切换${target}模式` }).click();
}

test("齿轮切换主题保留会话和草稿，刷新恢复，菜单/分享/登录跟随主题，管理端保持原样", async ({ page, context }) => {
  test.setTimeout(90000);
  await page.setViewportSize({ width: 1440, height: 900 });
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  const thread = `theme-${Date.now()}`, title = `讨论深色界面${Date.now()}`;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/");
  const input = page.getByPlaceholder(placeholder);
  await input.fill(title); await input.press("Enter");
  await expect(page.getByRole("button", { name: "重新生成回答", exact: true })).toBeVisible({ timeout: 30000 });
  await input.fill("这份草稿在切换后继续编辑");
  let submissions = 0;
  page.on("request", request => { if (request.method() === "POST" && request.url().endsWith("/turns")) submissions++; });
  await toggle(page, "深色");
  await expect(input).toHaveValue("这份草稿在切换后继续编辑");
  await expect(page.getByLabel("会话消息").getByText(title, { exact: true })).toBeVisible();
  await expect(page.locator(".chat-main")).toHaveCSS("background-color", "rgb(25, 28, 35)");
  await expect(page.getByRole("button", { name: "发送消息" })).toHaveCSS("background-color", "rgb(73, 104, 244)");
  expect(await page.evaluate(() => sessionStorage.getItem("session-chat.active-thread"))).toBe(thread);
  expect(submissions).toBe(0);
  await page.getByRole("button", { name: "账户菜单" }).click();
  const account = page.getByRole("menu", { name: "账户操作" });
  await expect(account).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await expect(page.getByRole("menuitem", { name: "切换浅色模式" })).toBeInViewport();
  await page.screenshot({ path: "test-results/chat-dark-menu.png", fullPage: true });
  await account.press("Escape");
  await page.reload();
  await expect(page.locator(".chat-main")).toHaveCSS("background-color", "rgb(25, 28, 35)");
  const row = page.locator(".chat-thread-title").filter({ hasText: title });
  await row.click({ button: "right" });
  await expect(page.locator(".chat-thread-menu")).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await page.getByRole("menuitem", { name: "重命名", exact: true }).click();
  await expect(page.getByRole("dialog", { name: "重命名对话", exact: true })).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await page.getByRole("button", { name: "取消", exact: true }).click();
  await row.click({ button: "right" });
  await page.getByRole("menuitem", { name: "分享", exact: true }).click();
  await expect(page.locator(".chat-share-toast")).toHaveCSS("background-color", "rgb(35, 40, 50)", { timeout: 30000 });
  await expect(page.getByText("对话链接已复制", { exact: true })).toBeVisible();
  await page.screenshot({ path: "test-results/chat-dark-share.png", fullPage: true });
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await expect(page.locator(".admin-app")).toBeVisible();
  expect(await page.locator(".admin-app").evaluate(element => getComputedStyle(element).colorScheme)).toBe("normal");
  await page.getByRole("button", { name: "返回会话" }).click();
  await expect(page.locator(".chat-main")).toHaveCSS("background-color", "rgb(25, 28, 35)");
  await toggle(page, "浅色");
  await expect(page.locator(".chat-main")).toHaveCSS("background-color", "rgb(247, 249, 252)");
  expect(await page.evaluate(() => localStorage.getItem("haizhuo.user-theme"))).toBe("light");
  await toggle(page, "深色");
  await page.route("**/api/auth/logout", route => route.fulfill({ status: 204 }));
  await page.route("**/api/auth/captcha**", route => route.fulfill({ json: { id: "test", expiresInSeconds: 120, image: "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='160' height='48'%3E%3Crect width='160' height='48' fill='%23f2f5fb'/%3E%3Ctext x='20' y='32' fill='%234564bc' font-size='26'%3EABCDE%3C/text%3E%3C/svg%3E" } }));
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "退出登录" }).click();
  await expect(page.getByRole("form", { name: "账号登录" })).toBeVisible();
  await expect(page.locator(".login-card")).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await page.screenshot({ path: "test-results/login-dark.png", fullPage: true });
  await page.goto("/?view=h5");
  await expect(page.locator(".h5-shell")).toBeVisible();
  expect(await page.locator(".h5-shell").evaluate(element => getComputedStyle(element).colorScheme)).toBe("normal");
});

test("深色审批与技能列表可操作，Markdown表格和代码在两种主题可读", async ({ page }) => {
  test.setTimeout(90000);
  await page.setViewportSize({ width: 1440, height: 1000 });
  const thread = `theme-content-${Date.now()}`;
  await page.addInitScript(id => {
    sessionStorage.setItem("session-chat.active-thread", id);
    localStorage.setItem("haizhuo.user-theme", "dark");
  }, thread);
  await page.route("**/api/chat/skills", route => route.fulfill({ json: [{ name: "meeting-booking", description: "安排会议", contentHash: "test" }] }));
  await page.goto("/");
  const input = page.getByPlaceholder(placeholder);
  await input.fill("@meet");
  await expect(page.getByRole("option")).toBeVisible();
  await expect(page.locator(".chat-skill-picker")).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await input.press("Escape"); await input.fill("请写入审批测试笔记"); await input.press("Enter");
  const dialog = page.getByRole("region", { name: "审批", exact: true });
  await expect(dialog.getByRole("button", { name: "确认执行", exact: true })).toBeEnabled({ timeout: 30000 });
  await expect(dialog).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await page.screenshot({ path: "test-results/chat-dark-approval.png", fullPage: true });
  await dialog.getByRole("button", { name: "放弃本次操作", exact: true }).click();
  await expect(dialog).toContainText("本次操作未执行", { timeout: 30000 });
  await expect(page.getByRole("button", { name: "重新生成回答", exact: true })).toBeVisible({ timeout: 30000 });
  // 复用真实会话响应，仅替换回答正文以覆盖富文本渲染。
  await page.route(`**/api/v2/threads/${thread}/view`, async route => {
    const response = await route.fetch(); const body = await response.json();
    for (const entry of body.page.items as ViewItem[]) {
      if (entry.item.kind === "message" && entry.item.role === "assistant") {
        entry.item.text = "### 会议安排\n\n请确认 `meeting_id`，查看[使用说明](https://example.com)。\n\n> 时间采用北京时间。\n\n| 会议室 | 容量 |\n| --- | --- |\n| A会议室 | 8人 |\n\n```javascript\nconst room = 'A会议室';\nconsole.log(room);\n```";
      }
    }
    await route.fulfill({ response, json: body });
  });
  await page.reload();
  await expect(page.getByRole("table")).toBeVisible();
  const code = page.locator(".chat-transcript pre").first();
  await expect(code).toBeVisible();
  const token = code.locator('span[style*="--shiki-dark"]').filter({ hasText: "console." }).first();
  await expect(token).toHaveCSS("color", "rgb(225, 228, 232)");
  await page.screenshot({ path: "test-results/chat-dark-content.png", fullPage: true });
  await toggle(page, "浅色");
  await expect(token).toHaveCSS("color", "rgb(36, 41, 46)");
  await expect(page.getByRole("button", { name: "发送消息" })).toHaveCSS("background-color", "rgb(73, 104, 244)");
  await page.screenshot({ path: "test-results/chat-light-content.png", fullPage: true });
});
