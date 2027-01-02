import { test, expect, type Page, type Locator } from "@playwright/test";
import { checkProgram } from "../../src/components/openui/policy";

// 真实宿主、官方 Renderer 和 CSS；仅替换读模型响应，不调用模型或业务写工具。
async function fixture(page: Page, source: string, theme: string, h5 = false) {
  expect(checkProgram(source).ok, source).toBe(true);
  const thread = `portals-${Date.now()}-${Math.random()}`;
  await page.addInitScript(({ thread, theme }) => {
    sessionStorage.setItem("session-chat.active-thread", thread);
    localStorage.setItem("haizhuo.user-theme", theme);
  }, { thread, theme });
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: {
    generationEnabled: true, generationMode: "on-demand", renderEnabled: true,
    interactionEnabled: true, openUrlEnabled: false, uiVersion: "chat-ui-v1", policyRevision: "portal-test",
  } }));
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items: [{ itemId: "answer", orderKey: 20, contentVersion: 1, details: {}, item: {
      kind: "message", role: "assistant", messageId: "answer", turnId: "turn", runId: "run",
      text: `组件样式回归。\n\n\`\`\`openui-lang\n${source}\n\`\`\``, purpose: "final", completion: "completed", partial: false,
    } }], snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
  } }));
  // 静态样本没有后续事件。保持请求挂起，避免短响应触发反复断线重连和布局变化。
  await page.route(`**/api/v2/threads/${thread}/events*`, () => {});
  await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {} }));
  const writes: string[] = [];
  await page.route("**/cards/*/responses", route => { writes.push(route.request().url()); return route.abort(); });
  await page.route("**/api/sessions/*/turns", route => { writes.push(route.request().url()); return route.abort(); });
  await page.goto(h5 ? "/?view=h5" : "/");
  await expect(page.locator("html")).toHaveAttribute("data-user-theme", theme);
  await page.locator("[data-openui-block]").waitFor({ state: "visible" });
  return writes;
}

test("H5窄屏下拉和日历继承移动端配色且不越出视口", async ({ page }, info) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const writes = await fixture(page, 'root=Form("mobile",buttons,[day,choice])\nday=FormControl("日期",DatePicker("day","range"))\nchoice=FormControl("时长",Select("duration",[SelectItem("30","30 分钟"),SelectItem("60","60 分钟")],"请选择"))\nbuttons=Buttons([Button("继续",Action([@ToAssistant("继续")]))])', "light", true);
  await page.getByRole("combobox").click();
  const popup = page.getByRole("listbox");
  await styledPopup(popup, page);
  for (const token of ["--border", "--primary"]) {
    expect(await popup.evaluate((el, token) => getComputedStyle(el).getPropertyValue(token).trim(), token))
      .toBe(await page.locator(".h5-shell").evaluate((el, token) => getComputedStyle(el).getPropertyValue(token).trim(), token));
  }
  await page.getByRole("option", { name: "60 分钟", exact: true }).click();
  await page.locator(".openui-date-picker-renderer-floating-input-container").click();
  await styledPopup(page.locator(".openui-date-picker-renderer-floating-menu"), page, false);
  await info.attach("mobile-calendar", { body: await page.screenshot(), contentType: "image/png" });
  expect(writes).toEqual([]);
});

async function styledPopup(popup: Locator, page: Page, ownTheme = true) {
  await expect(popup).toBeVisible();
  if (ownTheme) await expect(popup).toHaveClass(/openui-theme-portal-/);
  const style = await popup.evaluate(el => {
    const s = getComputedStyle(el), r = el.getBoundingClientRect();
    return { background: s.backgroundColor, foreground: s.getPropertyValue("--openui-foreground").trim(),
      radius: parseFloat(s.borderRadius), x: r.x, y: r.y, right: r.right, bottom: r.bottom, width: r.width, height: r.height };
  });
  expect(style.foreground).not.toBe("");
  expect(style.foreground).toBe(await page.locator(".chat-openui").evaluate(el => getComputedStyle(el).getPropertyValue("--openui-foreground").trim()));
  expect(style.background).not.toMatch(/^(transparent|rgba\(0, 0, 0, 0\))$/);
  expect(style.radius).toBeGreaterThan(0);
  expect(style.width).toBeGreaterThan(50); expect(style.height).toBeGreaterThan(20);
  const viewport = page.viewportSize()!;
  expect(style.x).toBeGreaterThanOrEqual(-1); expect(style.y).toBeGreaterThanOrEqual(-1);
  expect(style.right).toBeLessThanOrEqual(viewport.width + 1); expect(style.bottom).toBeLessThanOrEqual(viewport.height + 1);
}

async function unobscured(target: Locator) {
  await expect(target).toBeVisible();
  // 长选项列表会将当前选中项滚入视口；先按真实可滚动区域显示目标，再检查命中。
  await target.scrollIntoViewIfNeeded();
  await expect.poll(() => target.evaluate(el => {
    const r = el.getBoundingClientRect(), hit = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2);
    return !!hit && el.contains(hit);
  })).toBe(true);
}

for (const theme of ["light", "dark"]) {
  for (const mode of ["single", "range"]) test(`${theme} 日期${mode}与年月下拉的弹层样式和布局`, async ({ page }, info) => {
    await page.clock.setFixedTime(new Date("2026-12-09T04:00:00Z"));
    const writes = await fixture(page, `root=Form("schedule",buttons,[day,note])
day=FormControl("计划日期",DatePicker("day","${mode}",{required:true}))
note=FormControl("备注",Input("note","后续字段"))
buttons=Buttons([Button("提交",Action([@ToAssistant("继续")]))])`, theme);
    const input = page.locator(".openui-date-picker-renderer-floating-input-container");
    const note = page.getByPlaceholder("后续字段");
    const before = await note.boundingBox();
    await input.click();
    const floating = page.locator(".openui-date-picker-renderer-floating-content");
    await expect(floating).toHaveClass(/openui-theme-portal-/);
    expect(await floating.evaluate(el => Number(getComputedStyle(el).zIndex))).toBeGreaterThanOrEqual(40);
    await styledPopup(page.locator(".openui-date-picker-renderer-floating-menu"), page, false);
    const day = page.getByRole("button", { name: /December 15th, 2026/ });
    const size = await day.boundingBox();
    expect(size!.width).toBeGreaterThanOrEqual(28); expect(size!.height).toBeGreaterThanOrEqual(28);
    await unobscured(day);
    expect((await note.boundingBox())!.y).toBeCloseTo(before!.y, 0);
    await info.attach("calendar", { body: await page.screenshot(), contentType: "image/png" });

    const month = page.locator(".openui-calendar-select-trigger").nth(0);
    const year = page.locator(".openui-calendar-select-trigger").nth(1);
    await month.click();
    await styledPopup(page.getByRole("listbox"), page, false);
    await unobscured(page.getByRole("option", { name: "January", exact: true }));
    expect(await page.locator(".openui-date-picker-renderer-floating-menu").evaluate(el => el.scrollTop)).toBe(0);
    await page.getByRole("option", { name: "January", exact: true }).click();
    await expect(month).toContainText("January");
    await expect(page.getByRole("listbox")).toHaveCount(0);
    await expect(month).toBeFocused();
    await year.click();
    await styledPopup(page.getByRole("listbox"), page, false);
    await unobscured(page.getByRole("option", { name: "2027", exact: true }));
    await page.getByRole("option", { name: "2027", exact: true }).click();
    await expect(year).toContainText("2027");
    await page.getByRole("button", { name: /January 15th, 2027/ }).click();
    if (mode === "range") await page.getByRole("button", { name: /January 17th, 2027/ }).click();
    await expect(input).toContainText("15");
    if (mode === "range") await expect(input).toContainText("17");
    // Compact cards put the input centre beneath the floating calendar. Click its
    // visible right edge to exercise a real outside click without forcing through the popup.
    const noteSize = await note.boundingBox();
    await note.click({ position: { x: noteSize!.width - 12, y: noteSize!.height / 2 } });
    await expect(floating).toHaveCount(0);
    expect(writes).toEqual([]);
  });

  test(`${theme} Select弹层继承主题且选项可点击`, async ({ page }) => {
    const writes = await fixture(page, 'root=Form("options",buttons,[choice])\nchoice=FormControl("时长",Select("duration",[SelectItem("30","30 分钟"),SelectItem("60","60 分钟")],"请选择"))\nbuttons=Buttons([Button("继续",Action([@ToAssistant("继续")]))])', theme);
    await page.getByRole("combobox").click();
    await styledPopup(page.getByRole("listbox"), page);
    const option = page.getByRole("option", { name: "60 分钟", exact: true });
    expect(await option.evaluate(el => parseFloat(getComputedStyle(el).paddingLeft))).toBeGreaterThan(0);
    await unobscured(option); await option.click();
    await expect(page.getByRole("combobox")).toContainText("60 分钟");
    expect(writes).toEqual([]);
  });

  for (const chart of ["BarChart", "PieChart"]) test(`${theme} ${chart}悬浮提示继承主题并位于视口内`, async ({ page }, info) => {
    const source = chart === "PieChart" ? 'root=PieChart(["甲","乙"],[30,70])' : 'root=BarChart(["甲","乙"],[Series("数量",[30,70])])';
    const writes = await fixture(page, source, theme);
    const plot = page.locator(chart === "PieChart" ? ".openui-pie-chart-container svg" : ".openui-bar-chart-container svg").first();
    await expect(plot).toBeVisible();
    if (chart === "PieChart") await plot.locator("path").first().hover();
    else { const r = await plot.boundingBox(); await page.mouse.move(r!.x + r!.width * 0.4, r!.y + r!.height * 0.5); }
    const tooltip = page.locator(".openui-portal-tooltip");
    await expect(tooltip).toHaveClass(/openui-theme-portal-/);
    await styledPopup(tooltip.locator(".openui-chart-tooltip"), page, false);
    await expect(tooltip).toContainText(chart === "PieChart" ? /甲|乙/ : "数量");
    await info.attach("chart-tooltip", { body: await page.screenshot(), contentType: "image/png" });
    await page.mouse.move(5, 5); await expect(tooltip).toHaveCount(0);
    expect(writes).toEqual([]);
  });

  test(`${theme} 截断卡片悬浮提示继承主题且不改变卡片布局`, async ({ page }, info) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    const title = "这是用于验证截断悬浮提示的很长很长的卡片标题".repeat(5);
    const source = `root=SnippetCardBlock([a,b])\na=SnippetCardItem("a",IconText(Icon("info"),"neutral","md","${title}","卡片说明"),Text("text","12"))\nb=SnippetCardItem("b",IconText(Icon("info"),"neutral","md","短标题"),Text("text","34"))`;
    const writes = await fixture(page, source, theme);
    const card = page.locator(".openui-value-card").first();
    await expect(card).toBeVisible();
    const before = await card.boundingBox();
    await card.locator(".openui-value-card__lhs").hover();
    const tooltip = page.locator(".openui-tooltip-content");
    await styledPopup(tooltip, page); await expect(tooltip).toContainText(title);
    const after = await card.boundingBox();
    expect(after!.height).toBeCloseTo(before!.height, 0); expect(after!.width).toBeCloseTo(before!.width, 0);
    await info.attach("card-tooltip", { body: await page.screenshot(), contentType: "image/png" });
    await page.getByRole("textbox", { name: "消息", exact: true }).hover();
    // Radix 在离开触发器后才注册悬浮缓冲区监听，补上自然移动的后续 pointermove。
    await page.mouse.move(5, 5, { steps: 5 });
    await expect(tooltip).toBeHidden();
    expect(writes).toEqual([]);
  });
}
