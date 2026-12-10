import { test, expect } from "@playwright/test";

const program = `root = Stack([intro, form])
intro = TextContent("补充以下信息，我会继续核验空闲时间。")
form = Form("booking", buttons, [room, duration, subject, attendees])
room = FormControl("会议室", Select("room", [SelectItem("1802", "18楼党建中心会议室（1802，10人）"), SelectItem("1805", "18楼研讨室（1805，6人）")], "请选择", {required:true}, "1802"))
duration = FormControl("会议时长", Select("duration", [SelectItem("45", "45 分钟"), SelectItem("60", "60 分钟")], "请选择", {required:true}, "45"))
subject = FormControl("会议主题", Input("subject", "例如：项目进度讨论", "text", {required:true}, "项目例会"))
attendees = FormControl("参会人", TextArea("attendees", "输入姓名，多人可用顿号分隔", 2, {}, "测试甲、测试乙"), "默认包含当前用户")
buttons = Buttons([Button("提交信息", Action([@ToAssistant("只提交测试条件，不预约会议")]))])`;

for (const scenario of [
  { theme: "light", width: 1280 }, { theme: "dark", width: 1280 },
  { theme: "light", width: 375 }, { theme: "dark", width: 320 },
]) test(`表单排版、校验、菜单及只读可读性 ${scenario.theme} ${scenario.width}`, async ({ page }, info) => {
  await page.setViewportSize({ width: scenario.width, height: 1000 });
  const thread = `form-style-${Date.now()}`;
  await page.addInitScript(({ thread, theme }) => {
    sessionStorage.setItem("session-chat.active-thread", thread);
    localStorage.setItem("haizhuo.user-theme", theme);
  }, { thread, theme: scenario.theme });
  let sends = 0;
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items: [{ itemId: "form", orderKey: 20, contentVersion: 1, details: {}, item: {
      kind: "message", role: "assistant", messageId: "form", turnId: "initial", runId: "initial",
      text: `\`\`\`openui-lang\n${program}\n\`\`\``, purpose: "final", completion: "completed", partial: false,
    } }], snapshotToken: "initial", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
  } }));
  await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
  await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {} }));
  await page.route(`**/api/sessions/${thread}/turns`, route => {
    sends++;
    return route.fulfill({ json: { commandId: route.request().postDataJSON().request_id, turnId: "next" } });
  });
  await page.goto("/");
  const form = page.getByRole("form");
  await expect(form).toBeVisible();
  const subject = page.getByRole("textbox", { name: /^会议主题/ });
  await expect(subject).toHaveValue("项目例会");
  const label = page.locator('.openui-label').filter({ hasText: "会议主题" });
  // The required marker must share the label's line, rather than creating a new grid row.
  const sameLine = await label.evaluate(element => {
    const marker = element.querySelector("span")!;
    return Math.abs(marker.getBoundingClientRect().top - element.getBoundingClientRect().top) < 5;
  });
  expect(sameLine).toBe(true);
  const bounds = await page.locator(".chat-openui").boundingBox();
  expect(bounds!.width).toBeLessThanOrEqual(600);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  const combos = page.getByRole("combobox");
  const first = await combos.nth(0).boundingBox(), second = await combos.nth(1).boundingBox();
  if (scenario.width > 560) expect(Math.abs(first!.y - second!.y)).toBeLessThan(2);
  else expect(second!.y).toBeGreaterThan(first!.y + first!.height);
  await combos.nth(1).click();
  await expect(page.getByRole("option", { name: "60 分钟" })).toBeVisible();
  await page.getByRole("option", { name: "60 分钟" }).click();
  await subject.fill("");
  const button = page.getByRole("button", { name: "提交信息", exact: true });
  await button.click();
  await expect(page.locator(".openui-hint-error")).toBeVisible();
  expect(sends).toBe(0);
  await subject.fill("表单样式验证");
  await subject.focus();
  await info.attach("editable", { body: await page.locator(".chat-openui").screenshot({ path: info.outputPath("editable.png") }), contentType: "image/png" });
  await button.click();
  await expect.poll(() => sends).toBe(1);
  await expect(button).toBeDisabled();
  await expect(subject).toHaveValue("表单样式验证");
  await expect(subject).toHaveCSS("opacity", "1");
  await expect(combos.nth(1)).toHaveCSS("opacity", "1");
  await info.attach("readonly", { body: await page.locator(".chat-openui").screenshot({ path: info.outputPath("readonly.png") }), contentType: "image/png" });
  await subject.press("Enter", { force: true });
  expect(sends).toBe(1);
});
