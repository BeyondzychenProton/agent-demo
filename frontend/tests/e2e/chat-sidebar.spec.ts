import { test, expect, type APIRequestContext } from "@playwright/test";

async function createThread(request: APIRequestContext, id: string, text: string) {
  const accepted = await request.post(`/api/sessions/${id}/turns`, { data: { request_id: id, message: text } });
  expect(accepted.ok()).toBeTruthy();
  await expect.poll(async () => {
    const response = await request.get(`/api/v2/threads/${id}/view`);
    const view = await response.json();
    return view.status.syncState === "ready" && !view.status.busy && view.page.items.some((entry: { item: { role: string } }) => entry.item.role === "assistant");
  }, { timeout: 30000 }).toBe(true);
}

test("海豚品牌、右键菜单、置顶重命名与多选删除持久生效，分享入口可用", async ({ page, request }) => {
  test.setTimeout(90000);
  const stamp = Date.now();
  const first = `sidebar-first-${stamp}`, second = `sidebar-second-${stamp}`;
  const title = `项目进度${stamp}`, other = `差旅标准${stamp}`, renamed = `项目周报${stamp}`;
  await createThread(request, first, title); await createThread(request, second, other);
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), first);
  await page.goto("/");
  const sidebar = page.getByRole("complementary", { name: "会话列表", exact: true });
  await expect(sidebar.getByRole("heading", { name: "海豚", exact: true })).toBeVisible();
  await expect(sidebar.getByText("SHSETS AI WORKBENCH", { exact: true })).toBeVisible();
  const logo = sidebar.getByRole("img", { name: "海豚 Logo", exact: true });
  await expect(logo).toBeVisible();
  expect(await logo.evaluate(image => (image as HTMLImageElement).naturalWidth)).toBe(193);
  expect(Math.round((await sidebar.locator(".chat-brand-logo").boundingBox())!.width)).toBe(42);
  await expect(sidebar.getByRole("button", { name: "新建对话", exact: true })).toBeVisible();

  const row = () => sidebar.locator(".chat-thread-title").filter({ hasText: title });
  await row().click({ button: "right" });
  const menu = page.getByRole("menu", { name: "对话操作", exact: true });
  await expect(menu).toBeVisible();
  await expect(menu.getByRole("menuitem")).toHaveCount(5);
  await expect(menu.getByRole("menuitem", { name: "分享", exact: true })).toBeEnabled();
  await page.screenshot({ path: "test-results/chat-sidebar-context-menu.png", fullPage: true });
  await menu.getByRole("menuitem", { name: "置顶", exact: true }).click();
  await expect(sidebar.locator(".chat-thread-row").first()).toContainText(title);
  await page.reload(); await row().click({ button: "right" });
  await expect(menu.getByRole("menuitem", { name: "取消置顶", exact: true })).toBeVisible();
  await menu.getByRole("menuitem", { name: "重命名", exact: true }).click();
  const rename = page.getByRole("dialog", { name: "重命名对话", exact: true });
  await rename.getByRole("textbox", { name: "对话名称", exact: true }).fill(renamed);
  await rename.getByRole("button", { name: "保存", exact: true }).click();
  await expect(rename).toBeHidden();
  // 同名重试保持幂等，并通过独立HTTP上下文核对返回的置顶信息。
  const saved = await request.patch(`/agui/run/threads/${first}`, { data: { name: renamed } });
  expect(saved.ok()).toBeTruthy(); expect((await saved.json()).metadata.pinned).toBe(true);
  await page.reload();
  const renamedRow = sidebar.locator(".chat-thread-title").filter({ hasText: renamed });
  await expect(renamedRow).toBeVisible();
  await renamedRow.focus(); await renamedRow.press("Shift+F10");
  await expect(menu).toBeVisible(); await menu.press("Escape"); await expect(menu).toBeHidden();
  let deletes = 0; page.on("request", call => { if (call.method() === "DELETE") deletes++; });
  const controls = page.getByRole("region", { name: "会话多选操作", exact: true });
  const enterSelection = async () => {
    await renamedRow.click({ button: "right" }); await menu.getByRole("menuitem", { name: "多选", exact: true }).click();
    await expect(controls.getByText("已选0项", { exact: true })).toBeVisible();
    await expect(controls.getByRole("button", { name: "批量删除", exact: true })).toBeDisabled();
  };
  await enterSelection();
  await expect(sidebar.getByRole("checkbox")).toHaveCount(await sidebar.locator(".chat-thread-row").count());
  await expect(sidebar.getByRole("checkbox", { checked: true })).toHaveCount(0);
  await expect(sidebar.locator(".chat-thread-more")).toHaveCount(0);
  await sidebar.locator(".chat-thread-title").filter({ hasText: other }).click();
  await expect(sidebar.getByRole("checkbox", { name: `选择对话 ${other}`, exact: true })).toBeChecked();
  await expect(renamedRow).toHaveAttribute("aria-current", "true");
  await renamedRow.click({ button: "right" }); await expect(menu).toBeHidden();
  await page.keyboard.press("Escape"); await expect(controls).toBeHidden();
  await expect(sidebar.getByRole("checkbox")).toHaveCount(0); expect(deletes).toBe(0);
  await enterSelection();
  // 输入候选的 Escape 优先收起候选；下一次 Escape 才退出多选。
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("@"); await expect(page.getByRole("listbox", { name: "选择技能", exact: true })).toBeVisible();
  await input.press("Escape"); await expect(page.getByRole("listbox")).toBeHidden(); await expect(controls).toBeVisible();
  await input.press("Escape"); await expect(controls).toBeHidden(); await input.fill("");
  await enterSelection();
  await sidebar.getByRole("checkbox", { name: `选择对话 ${renamed}`, exact: true }).check();
  await controls.getByRole("button", { name: "取消多选", exact: true }).click();
  await expect(sidebar.getByRole("checkbox")).toHaveCount(0); expect(deletes).toBe(0);
  await enterSelection();
  await sidebar.getByRole("checkbox", { name: `选择对话 ${renamed}`, exact: true }).check();
  await sidebar.getByRole("checkbox", { name: `选择对话 ${other}`, exact: true }).check();
  await expect(controls.getByText("已选2项", { exact: true })).toBeVisible();
  await page.screenshot({ path: "test-results/chat-sidebar-multiselect.png", fullPage: true });
  await controls.getByRole("button", { name: "批量删除", exact: true }).click();
  const remove = page.getByRole("dialog", { name: "删除对话", exact: true });
  await remove.press("Escape"); await expect(remove).toBeHidden();
  await expect(controls.getByText("已选2项", { exact: true })).toBeVisible(); expect(deletes).toBe(0);
  await controls.getByRole("button", { name: "批量删除", exact: true }).click();
  await remove.getByRole("button", { name: "取消", exact: true }).click(); expect(deletes).toBe(0);
  await controls.getByRole("button", { name: "批量删除", exact: true }).click();
  await remove.getByRole("button", { name: "确认删除", exact: true }).click();
  await expect(remove).toBeHidden(); expect(deletes).toBe(2);
  await page.reload(); await expect(sidebar.getByText(renamed, { exact: true })).toHaveCount(0);
  await expect(sidebar.getByText(other, { exact: true })).toHaveCount(0);
  const facts = await (await request.get(`/api/v2/threads/${first}/view`)).json();
  expect(facts.page.items.length).toBeGreaterThan(0);
});
