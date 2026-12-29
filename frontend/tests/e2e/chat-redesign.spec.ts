import { test, expect } from "@playwright/test";

const placeholder = "向海豚提问，或按@调用技能";
async function start(page: import("@playwright/test").Page, prefix: string) {
  const thread = prefix + "-" + Date.now();
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/"); await expect(page.getByPlaceholder(placeholder)).toBeVisible();
  return thread;
}

test("@技能可键盘选择且同请求发送结构化引用，没有附件与语音入口", async ({ page }) => {
  const skill = { name: "meeting-booking", description: "安排会议", contentHash: "pinned-version" };
  await page.route("**/api/chat/skills", route => route.fulfill({ contentType: "application/json", body: JSON.stringify([skill]) }));
  let sent: Record<string, unknown> | undefined;
  const thread = await start(page, "skills");
  await page.route(`**/api/sessions/${thread}/turns`, route => {
    sent = route.request().postDataJSON();
    return route.fulfill({ contentType: "application/json", body: JSON.stringify({ commandId: sent!.request_id, turnId: "turn", status: "queued" }) });
  });
  const input = page.getByPlaceholder(placeholder);
  await input.fill("@meet"); await expect(page.getByRole("option")).toBeVisible();
  await input.press("Enter"); await expect(page.getByRole("button", { name: "移除选定技能" })).toBeVisible();
  await input.fill("安排明天的会议"); await input.press("Enter");
  await expect.poll(() => sent).toMatchObject({ message: "安排明天的会议", selected_skill: { name: skill.name, contentHash: skill.contentHash } });
  await expect(page.getByRole("button", { name: /附件|语音|麦克风|上传/ })).toHaveCount(0);
});

test("收起审批不提交拒绝，可展开后显式拒绝", async ({ page }) => {
  let answers = 0;
  page.on("request", request => { if (request.url().endsWith("/answer")) answers++; });
  await start(page, "dialog");
  await page.getByPlaceholder(placeholder).fill("请写入审批测试笔记"); await page.getByPlaceholder(placeholder).press("Enter");
  const dialog = page.getByRole("region", { name: "审批", exact: true });
  await expect(dialog.getByRole("button", { name: "确认执行", exact: true })).toBeEnabled({ timeout: 30000 });
  await expect(page.locator("[data-copilotkit]").getByRole("status")).toHaveCount(0);
  await expect(page.getByPlaceholder(placeholder)).toBeDisabled();
  await dialog.getByRole("button", { name: "收起审批卡片" }).click();
  await expect(dialog.getByRole("button", { name: "确认执行", exact: true })).toBeHidden(); expect(answers).toBe(0);
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await dialog.getByRole("button", { name: "展开审批卡片" }).click();
  await page.reload(); await expect(dialog.getByRole("button", { name: "放弃本次操作", exact: true })).toBeVisible();
  await dialog.getByRole("button", { name: "放弃本次操作", exact: true }).click();
  await expect(dialog).toContainText("本次操作未执行", { timeout: 30000 }); expect(answers).toBe(1);
});

test("业务选择通过真实挂起接口恢复，普通聊天继续可用", async ({ page }) => {
  await start(page, "choice");
  const input = page.getByPlaceholder(placeholder);
  await input.fill("请选择方案"); await input.press("Enter");
  const dialog = page.getByRole("region", { name: "审批", exact: true });
  await expect(dialog.getByText("选择会议室", { exact: true })).toBeVisible({ timeout: 30000 });
  await expect(page.locator("[data-copilotkit]").getByRole("status")).toHaveCount(0);
  await page.screenshot({ path: "test-results/chat-redesign-confirmation.png", fullPage: true });
  const other = dialog.getByRole("textbox", { name: "选其他会议室" });
  await expect(other).toHaveAttribute("placeholder", "其他会议室，请直接输入…");
  await other.fill("临时会议室");
  await dialog.getByText("A会议室", { exact: true }).click();
  await expect(dialog.getByRole("radio", { name: "A会议室" })).toBeChecked();
  await expect(other).toHaveValue("");
  await dialog.screenshot({ path: "test-results/choice-preset-light.png" });
  const acceptedAt = page.waitForResponse(response =>
    response.request().method() === "POST" && response.url().endsWith("/choice") && response.ok()
  ).then(response => {
    expect(response.request().postDataJSON()).toEqual({ option_id: "room-a" });
    return Date.now();
  });
  await dialog.getByRole("button", { name: "确认选择", exact: true }).click();
  const selectedAt = await acceptedAt;
  await expect(dialog).toContainText("已选择", { timeout: 30000 });
  await expect(dialog).toBeHidden({ timeout: 6500 });
  expect(Date.now() - selectedAt).toBeGreaterThanOrEqual(4500);
  await expect(input).toBeEnabled({ timeout: 30000 });
});

test("业务选择点其他后直接输入，确认后提交原选项和手填内容", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("haizhuo.user-theme", "dark"));
  await start(page, "choice-other");
  const composer = page.getByPlaceholder(placeholder);
  await composer.fill("请选择方案");
  await composer.press("Enter");
  const panel = page.getByRole("region", { name: "审批", exact: true });
  const other = panel.getByRole("textbox");
  const confirm = panel.getByRole("button", { name: "确认选择" });
  const preset = panel.getByRole("radio", { name: "B会议室" });
  await panel.getByText("B会议室", { exact: true }).click();
  await other.click();
  await expect(other).toBeFocused();
  await expect(preset).toBeChecked();
  await other.fill("  ");
  await expect(preset).not.toBeChecked();
  await expect(confirm).toBeDisabled();
  await other.fill("  三楼小会议室  ");
  await panel.getByRole("button", { name: "收起审批卡片" }).click();
  await panel.getByRole("button", { name: "展开审批卡片" }).click();
  await expect(other).toHaveValue("  三楼小会议室  ");
  await panel.screenshot({ path: "test-results/choice-other-dark.png" });
  const accepted = page.waitForResponse(response => response.url().endsWith("/choice"));
  await confirm.click();
  const response = await accepted;
  expect(response.status()).toBe(202);
  expect(response.request().postDataJSON()).toEqual({ option_id: "room-c", other_text: "三楼小会议室" });
  await expect(composer).toBeEnabled({ timeout: 30000 });
});

test("业务选择分开显示问题和补充说明，提交异常保留自填内容", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("haizhuo.user-theme", "dark"));
  const question = "大概什么时候开会？";
  const detail = "（现在是周三 14:33）另外还想约谁？可回复“仅我自己”或直接告诉我参会人姓名。";
  const item = { itemId: "time", orderKey: 1, contentVersion: 1, details: {}, item: {
    kind: "tool-card", toolCallId: "time", turnId: "turn", runId: "run", name: "request_user_choice", status: "suspended",
    hitl: { requestId: "time", canRespond: true, interactionStatus: "pending", askPrompt: question + detail,
      payload: { interactionType: "choice", options: [
        { id: "today", label: "今天 15:00" }, { id: "tomorrow", label: "明天 10:00" },
        { id: "other", label: "选其他时间", requiresInput: true },
      ] } },
  } };
  await page.route("**/api/v2/threads/*/view**", route => route.fulfill({ json: {
    page: { items: [item], eventCursor: "0", hasMore: false }, status: { syncState: "ready", pendingCount: 1, revision: 1 },
  } }));
  await page.route("**/api/v2/threads/*/interactions**", route => route.fulfill({ json: { items: [item] } }));
  await page.route("**/api/threads/*/interactions/time/choice", route => route.fulfill({ status: 503, json: {} }));
  await start(page, "choice-time");
  const panel = page.getByRole("region", { name: "审批", exact: true });
  await expect(panel.getByRole("button", { name: question, exact: true })).toBeVisible();
  await expect(panel.getByText(detail, { exact: true })).toBeVisible();
  const other = panel.getByPlaceholder("其他时间，请直接输入…");
  await other.click();
  await panel.screenshot({ path: "test-results/choice-time-empty.png" });
  await other.fill("周四下午三点，仅我自己");
  await panel.screenshot({ path: "test-results/choice-time-filled.png" });
  await panel.getByRole("button", { name: "确认选择" }).click();
  await expect(panel.getByRole("button", { name: "核对当前状态" })).toBeVisible();
  await expect(other).toHaveValue("周四下午三点，仅我自己");
  await expect(other).toBeDisabled();
});

test("H5 业务选择在窄屏可输入，点都不合适不提交草稿", async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 700 });
  await page.goto("/?view=h5");
  const composer = page.getByRole("textbox", { name: "消息", exact: true });
  await composer.fill("请选择方案");
  await page.getByRole("button", { name: "发送消息" }).click();
  const panel = page.getByRole("region", { name: "审批", exact: true });
  await panel.locator(".chat-choice-custom").click({ position: { x: 16, y: 20 } });
  const other = panel.getByRole("textbox");
  await expect(other).toBeFocused();
  await other.fill("三楼小会议室");
  await expect(other).toBeInViewport();
  await expect(panel.getByRole("button", { name: "确认选择" })).toBeInViewport({ ratio: 1 });
  expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
  await panel.screenshot({ path: "test-results/choice-other-narrow.png" });
  const accepted = page.waitForResponse(response => response.url().endsWith("/choice"));
  await panel.getByRole("button", { name: "都不合适" }).click();
  const response = await accepted;
  expect(response.status()).toBe(202);
  expect(response.request().postDataJSON()).toEqual({ option_id: "__decline" });
  await expect(composer).toBeEnabled({ timeout: 30000 });
});

test("反馈持久化、重写版本切换，继续发送回到原版", async ({ page }) => {
  await start(page, "actions");
  const input = page.getByPlaceholder(placeholder);
  await input.fill("查看会议结果"); await input.press("Enter");
  const regenerate = page.getByRole("button", { name: "重新生成回答", exact: true });
  await expect(regenerate).toBeVisible({ timeout: 30000 });
  const up = page.getByRole("button", { name: "赞", exact: true });
  await up.click(); await expect(up).toHaveAttribute("aria-pressed", "true");
  await page.reload(); await expect(up).toHaveAttribute("aria-pressed", "true");
  await regenerate.click(); await expect(page.getByText("这是重新组织后的回答，操作结果保持不变。", { exact: true })).toBeVisible({ timeout: 30000 });
  await expect(page.getByText("仅重写展示，后续对话以原始回答为准。", { exact: false })).toBeVisible();
  await expect(up).toHaveAttribute("aria-pressed", "false");
  await page.getByRole("button", { name: "踩", exact: true }).click();
  await page.getByLabel("点踩原因（可选）").fill("更简洁些"); await page.getByRole("button", { name: "保存", exact: true }).click();
  await expect(page.getByText("已保存反馈", { exact: true })).toBeVisible();
  await page.reload(); await expect(page.getByText("这是重新组织后的回答，操作结果保持不变。", { exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "下一个回答版本", exact: true }).click();
  await expect(page.getByRole("button", { name: "踩", exact: true })).toHaveAttribute("aria-pressed", "true");
  await page.screenshot({ path: "test-results/chat-redesign-answer.png", fullPage: true });
  await input.fill("继续聊下一件事"); await input.press("Enter");
  await expect(page.getByText("这是重新组织后的回答，操作结果保持不变。", { exact: true })).toHaveCount(0);
  await expect(input).toBeEnabled({ timeout: 30000 });
});

test("桌面布局同轴、导航固定宽度、窄屏无横向溢出", async ({ page }) => {
  await start(page, "layout");
  for (const width of [960, 1280, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    const sidebar = await page.getByRole("complementary", { name: "会话列表", exact: true }).boundingBox();
    const transcript = await page.locator(".chat-transcript").boundingBox();
    const composer = await page.locator(".chat-composer").boundingBox();
    expect(Math.round(sidebar!.width)).toBe(268);
    const scroll = (await page.getByLabel("会话消息").boundingBox())!;
    expect(scroll.x + scroll.width).toBe(width);
    expect(Math.round(composer!.x + composer!.width / 2)).toBe((width + 268) / 2);
    expect(Math.round(composer!.width)).toBe(Math.min(823, width - 268 - 48));
    const footer = await page.locator(".chat-footer").boundingBox();
    expect(Math.abs(transcript!.y + transcript!.height - footer!.y)).toBeLessThan(2);
    expect(Math.abs(footer!.y + footer!.height - 1000)).toBeLessThan(2);
  }
  await page.screenshot({ path: "test-results/chat-redesign-desktop.png", fullPage: true });
  await page.getByRole("button", { name: "隐藏会话列表", exact: true }).click();
  expect((await page.getByLabel("会话消息").boundingBox())!.width).toBe(1920);
  expect(Math.round((await page.locator(".chat-composer").boundingBox())!.width)).toBe(823);
  await page.getByRole("button", { name: "显示会话列表", exact: true }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
