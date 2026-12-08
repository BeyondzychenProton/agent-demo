import { test, expect } from "@playwright/test";

for (const channel of ["pc", "h5"] as const) test(`真实按需目录经原会话展示且所有Web副本无全文 ${channel}`, async ({ page, request }) => {
  if (channel === "h5") await page.setViewportSize({ width: 390, height: 844 });
  const bodies: string[] = [];
  page.on("response", async response => {
    if (response.url().includes("/api/") && !(response.headers()["content-type"] ?? "").includes("event-stream"))
      try { bodies.push(await response.text()); } catch { /* navigating cancels requests */ }
  });
  await page.goto(channel === "h5" ? "/?view=h5" : "/");
  const input = channel === "h5" ? page.getByRole("textbox", { name: "消息", exact: true }) : page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("OpenUI会议条件验证"); await page.getByRole("button", { name: "发送消息", exact: true }).click();
  await expect(page.getByRole("form")).toBeVisible({ timeout: 30000 });
  const thread = await page.evaluate(() => sessionStorage.getItem("session-chat.active-thread"));
  expect(thread).toBeTruthy();
  for (const path of [`/api/sessions/${thread}`, `/api/v2/threads/${thread}/view`]) {
    const response = await request.get(path); expect(response.ok()).toBeTruthy(); bodies.push(await response.text());
  }
  expect(bodies.join("\n")).not.toContain("Component Signatures");
  expect(bodies.join("\n")).not.toContain("specification");
  await expect(page.getByText("批准", { exact: true })).toHaveCount(0);
  await page.getByLabel(/^会议主题/).fill("按需原链路验证");
  await page.getByRole("button", { name: "查询可用时间与会议室" }).click();
  await expect(page.getByText("脚本模型测试会议室", { exact: true })).toBeVisible({ timeout: 30000 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
