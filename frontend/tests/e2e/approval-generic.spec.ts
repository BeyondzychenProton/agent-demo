import { test, expect, type Page } from "@playwright/test";
import { presentation } from "./approval-fixture";

async function mount(page: Page, legacy = false, failFirstAnswer = false) {
  const thread = `generic-${Date.now()}`;
  let done = false;
  const submitted: Record<string, unknown>[] = [];
  const frozen = presentation({ "收件人": "fictional@example.test", "主题": "通用审批验收", "数量": "0", "通知": "false", "新增字段": "真实新值" });
  const item = () => ({ itemId: "call", orderKey: 1, contentVersion: done ? 2 : 1, details: {}, item: {
    kind: "tool-card", toolCallId: "call", turnId: "turn", runId: "run", name: "mail_send", displayTitle: "mail_send", status: done ? "completed" : "suspended",
    arguments: { to: "fictional@example.test", subject: "通用审批验收", count: 0, notify: false, extra: "真实新值" },
    hitl: { requestId: "call", canRespond: !done, interactionStatus: done ? "approved" : "pending", askPrompt: "发送邮件",
      presentation: legacy ? undefined : frozen, payload: { approvalSummary: { "收件人": "fictional@example.test" } } },
  } });
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route("**/api/**", route => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/auth/me") return route.fulfill({ json: { userId: 1, name: "受控测试用户", admin: true } });
    if (path.endsWith("/view")) return route.fulfill({ json: { page: { items: [item()], eventCursor: "0", hasMore: false }, status: { syncState: "ready", pendingCount: done ? 0 : 1, revision: done ? 2 : 1 } } });
    if (path.endsWith("/interactions")) return route.fulfill({ json: { items: done ? [] : [item()] } });
    if (path.endsWith("/events")) return route.fulfill({ contentType: "text/event-stream", body: `event: item\ndata: ${JSON.stringify({ cursor: "1", item: item() })}\n\n` });
    if (path.endsWith("/answer")) {
      submitted.push(route.request().postDataJSON());
      if (failFirstAnswer && submitted.length === 1) return route.fulfill({ status: 503, json: { error: "暂不可用" } });
      return route.fulfill({ json: { status: "queued" } });
    }
    return route.fulfill({ json: { items: [], threads: [], skills: [] } });
  });
  await page.goto("/");
  const card = page.getByRole("region", { name: "审批", exact: true });
  await expect(card).toContainText("fictional@example.test");
  return { card, submitted, complete: () => { done = true; } };
}

test("非会议摘要共用卡片，刷新保留字段且 completed 不误报业务成功", async ({ page }) => {
  const f = await mount(page);
  await expect(f.card).toContainText("通用审批验收"); await expect(f.card).toContainText("false"); await expect(f.card).toContainText("0");
  await expect(f.card).toContainText("真实新值"); await expect(f.card).not.toContainText("取消会议");
  await page.reload(); await expect(f.card).toContainText("真实新值");
  await f.card.getByRole("button", { name: "确认执行", exact: true }).click();
  expect(f.submitted).toEqual([{ decision: "approve", action: "approve" }]);
  await expect(f.card).not.toContainText("答复已接收");
  await expect(f.card.getByRole("button", { name: "核对当前状态", exact: true })).toHaveCount(0);
  f.complete();
  await expect(f.card).toContainText("调用已结束，结果见记录"); await expect(f.card).not.toContainText("发送成功");
});
for (const [label, action] of [["修改信息", "modify"], ["放弃本次操作", "abandon"]] as const) {
  test(`${label}保留拒绝动作，修改需填写后提交`, async ({ page }) => {
    const f = await mount(page); await f.card.getByRole("button", { name: label, exact: true }).click();
    if (action === "modify") {
      expect(f.submitted).toEqual([]);
      await expect(f.card.getByRole("textbox", { name: "修改要求" })).toBeFocused();
      await expect(f.card.getByRole("button", { name: "提交修改" })).toBeDisabled();
      await f.card.getByRole("textbox", { name: "修改要求" }).fill("请修改会议时间");
      await f.card.getByRole("button", { name: "返回审批" }).click();
      expect(f.submitted).toEqual([]);
      await f.card.getByRole("button", { name: label, exact: true }).click();
      await expect(f.card.getByRole("textbox", { name: "修改要求" })).toHaveValue("请修改会议时间");
      await f.card.getByRole("button", { name: "提交修改" }).click();
    }
    expect(f.submitted).toEqual([{ decision: "reject", action, ...(action === "modify" ? { reason: "请修改会议时间" } : {}) }]);
  });
}
test("移除执行详情后，提交异常仍可核对状态并重试同一决定", async ({ page }) => {
  const f = await mount(page, false, true);
  await f.card.getByRole("button", { name: "修改信息", exact: true }).click();
  await f.card.getByRole("textbox", { name: "修改要求" }).fill("请改为明天");
  await f.card.getByRole("button", { name: "提交修改" }).click();
  await expect(f.card).toContainText("暂时无法确认提交结果");
  await expect(f.card.getByText("查看执行详情", { exact: true })).toHaveCount(0);
  await expect(f.card.locator("pre")).toHaveCount(0);
  await f.card.getByRole("button", { name: "核对当前状态", exact: true }).click();
  expect(f.submitted).toEqual([{ decision: "reject", action: "modify", reason: "请改为明天" }]);
  await f.card.getByRole("button", { name: "重试同一提交", exact: true }).click();
  await expect(f.card).not.toContainText("答复已接收");
  await expect(f.card.getByRole("button", { name: "核对当前状态", exact: true })).toHaveCount(0);
  expect(f.submitted).toEqual([{ decision: "reject", action: "modify", reason: "请改为明天" }, { decision: "reject", action: "modify", reason: "请改为明天" }]);
});

test("旧摘要正常展示业务信息，不展示来源标记与执行详情", async ({ page }) => {
  const f = await mount(page, true);
  await expect(f.card.getByText("根据历史调用与查询事实还原", { exact: true })).toHaveCount(0);
  await expect(f.card.getByText("查看执行详情", { exact: true })).toHaveCount(0);
  await expect(f.card.locator("pre")).toHaveCount(0);
  await expect(f.card.getByRole("button", { name: "确认执行", exact: true })).toBeEnabled();
  await expect(f.card).not.toContainText("取消会议");
});
test("窄屏深色卡片保持字段与操作可用", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.addInitScript(() => localStorage.setItem("haizhuo.user-theme", "dark"));
  const f = await mount(page);
  await expect(page.locator(".chat-main")).toHaveCSS("background-color", "rgb(25, 28, 35)");
  await expect(f.card.getByRole("button", { name: "修改信息" })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/approval-generic-mobile.png", fullPage: true });
});

test("真实隔离后端生成快照，修改动作拒绝原工具并可刷新恢复", async ({ page }) => {
  const thread = `approval-live-${Date.now()}`;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/"); const input = page.getByRole("textbox", { name: "消息", exact: true });
  await input.fill("请写入审批测试笔记"); await input.press("Enter");
  const card = page.getByRole("region", { name: "审批", exact: true });
  await expect(card.getByText("notes/联调.md", { exact: true })).toBeVisible({ timeout: 30000 });
  await expect(card.getByText("根据历史调用与查询事实还原")).toHaveCount(0);
  await page.reload(); await expect(card.getByRole("button", { name: "修改信息" })).toBeVisible();
  await page.screenshot({ path: "test-results/approval-snapshot-desktop.png", fullPage: true });
  await card.getByRole("button", { name: "修改信息" }).click();
  await card.getByRole("textbox", { name: "修改要求" }).fill("请把记录内容改成新的联调记录");
  await card.getByRole("button", { name: "提交修改" }).click();
  await expect(card).toContainText("本次操作未执行", { timeout: 30000 });
  await expect(input).toBeEnabled({ timeout: 30000 });
});
