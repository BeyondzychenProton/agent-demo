import { test, expect } from "@playwright/test";

test("一键分享复制当前快照，无弹窗，重试幂等且匿名链接可查看", async ({ page, request, browser, context }) => {
  test.setTimeout(120000);
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  const id = `share-${Date.now()}`, first = `项目分享${Date.now()}`, next = `后续问题${Date.now()}`;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), id);
  await page.goto("/"); const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill(first); await input.press("Enter");
  await expect(page.getByRole("button", { name: "重新生成回答", exact: true })).toBeVisible({ timeout: 30000 });
  const share = async () => {
    await page.getByRole("complementary", { name: "会话列表", exact: true }).locator(".chat-thread-title").filter({ hasText: first }).click({ button: "right" });
    await page.getByRole("menuitem", { name: "分享", exact: true }).click();
  };
  const clipboard = () => page.evaluate(() => navigator.clipboard.readText());
  const calls: string[] = []; page.on("request", call => { if (call.url().includes(`/api/threads/${id}/share`)) calls.push(call.method()); });
  await share(); await expect(page.getByText("对话链接已复制", { exact: true })).toBeVisible();
  await expect(page.getByRole("dialog", { name: "分享对话", exact: true })).toHaveCount(0);
  const toast = page.getByRole("status").filter({ hasText: "对话链接已复制" });
  const toastBox = await toast.boundingBox();
  expect(Math.abs(toastBox!.x + toastBox!.width / 2 - page.viewportSize()!.width / 2)).toBeLessThan(2);
  await expect(toast.getByRole("button")).toHaveCount(0);
  await page.screenshot({ path: "test-results/chat-share-toast.png", fullPage: true });
  await expect(toast).toBeHidden({ timeout: 6000 });
  expect(calls).toEqual(["POST"]);
  const old = await clipboard(); expect(old).toMatch(/\/share\/[A-Za-z0-9_-]{43}\.html$/);
  const anonymous = await browser.newContext(); const viewer = await anonymous.newPage();
  expect((await viewer.goto(old))!.status()).toBe(200); await expect(viewer.getByText(first, { exact: true }).first()).toBeVisible();
  await expect(viewer.getByRole("textbox")).toHaveCount(0);
  await page.screenshot({ path: "test-results/chat-share-one-click.png", fullPage: true });
  await input.fill(next); await input.press("Enter"); await expect(input).toBeEnabled({ timeout: 30000 });
  await viewer.reload(); await expect(viewer.getByText(next, { exact: true })).toHaveCount(0);
  await share(); await expect.poll(clipboard).not.toBe(old); const updated = await clipboard();
  expect((await anonymous.request.get(old)).status()).toBe(404);
  await viewer.goto(updated); await expect(viewer.getByText(next, { exact: true })).toBeVisible();

  // 服务端已成功、浏览器却收到失败时，同一点击的重试不能再生成一条链接。
  const ids: string[] = []; let acceptedPath = "";
  await page.route(`**/api/threads/${id}/share`, async route => {
    ids.push(route.request().postDataJSON().request_id);
    const response = await route.fetch(); acceptedPath = (await response.json()).path;
    if (ids.length === 1) await route.fulfill({ status: 502, json: { error: "结果未确认，请重试" } });
    else await route.fulfill({ response });
  });
  await share(); await expect(page.getByText("结果未确认，请重试", { exact: true })).toBeVisible();
  await share(); await expect(page.getByText("对话链接已复制", { exact: true })).toBeVisible();
  expect(ids).toHaveLength(2); expect(ids[0]).toBe(ids[1]);
  expect(await clipboard()).toBe(new URL(acceptedPath, page.url()).href);
  await page.unroute(`**/api/threads/${id}/share`);

  // 剪贴板不可用时只提供复制补救，不重新发布或弹出分享管理窗口。
  await page.evaluate(() => { Object.defineProperty(navigator.clipboard, "writeText", { configurable: true, value: () => Promise.reject(new Error("denied")) }); });
  const before = calls.length; await share();
  const fallback = page.getByRole("textbox", { name: "分享链接", exact: true }); await expect(fallback).toBeVisible();
  const last = await fallback.inputValue(); await page.getByRole("button", { name: "复制链接", exact: true }).click();
  expect(calls.length - before).toBe(1);
  expect((await anonymous.request.get(last)).status()).toBe(200);
  expect((await request.delete(`/agui/run/threads/${id}`)).ok()).toBe(true);
  expect((await anonymous.request.get(last)).status()).toBe(404);
  await anonymous.close();
});
