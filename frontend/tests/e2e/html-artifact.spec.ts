import { test, expect } from "@playwright/test";
test("正式消息入口HTML-only、禁止态、完成态及迟到响应", async ({ page }) => {
  let reads = 0;
  await page.route("**/api/sessions/*/html-artifacts/*", async route => { reads++; await route.fulfill({ json: { artifactId: "0123456789abcdef0123456789abcdef", title: "模拟趋势", summary: "这是受控测试数据", html: "<p>local</p>", sha256: "a".repeat(64), bytes: 12 } }); });
  await page.goto("/tests/fixtures/html-artifact.html");
  await expect(page.getByText("模拟趋势")).toBeVisible();
  expect(reads).toBe(1);
  for (const mode of [{ item: { partial: true, completion: "streaming" } }, { item: { completion: "incomplete" } }, { inProcess: true }, { entry: { details: { text: { bytes: 1000, encoding: "text" } } } }, { enabled: false }]) {
    await page.evaluate(mode => (window as any).showArtifact({ ...mode, key: JSON.stringify(mode) }), mode);
    await expect(page.getByText("模拟趋势")).toHaveCount(0);
    await page.waitForTimeout(100); expect(reads).toBe(1);
  }
  await page.evaluate(() => (window as any).showArtifact({ key: "completed-again" }));
  await expect(page.getByText("模拟趋势")).toBeVisible(); expect(reads).toBe(2);
});
