import { test, expect } from "@playwright/test";
test("双层预览本地计算、主题不重置、尺寸边界及撤销卸载", async ({ page }) => {
  let reads = 0;
  const html = '<input id="n" type="number" value="3"><output id="out">6</output><script>n.oninput=()=>out.textContent=Number(n.value)*2</script>';
  await page.route("**/api/sessions/*/html-artifacts/*", async route => { reads++; await route.fulfill({ json: { artifactId: "0123456789abcdef0123456789abcdef", title: "本地计算器", summary: "模拟", html, sha256: "a".repeat(64), bytes: html.length } }); });
  await page.goto("/tests/fixtures/html-artifact.html");
  const inner = page.frameLocator('iframe[title="本地计算器"]').frameLocator("iframe");
  await expect(inner.locator("#n")).toHaveValue("3");
  await inner.locator("#n").fill("11"); await expect(inner.locator("#out")).toHaveText("22");
  await page.evaluate(() => document.documentElement.style.setProperty("--foreground", "rgb(20, 30, 40)"));
  await expect.poll(() => inner.locator("body").evaluate(body => getComputedStyle(body).color)).toBe("rgb(20, 30, 40)");
  await expect(inner.locator("#n")).toHaveValue("11"); expect(reads).toBe(1);
  const height = await page.locator('iframe[title="本地计算器"]').evaluate(frame => frame.getBoundingClientRect().height);
  expect(height).toBeGreaterThanOrEqual(120); expect(height).toBeLessThanOrEqual(1200);
  await page.evaluate(() => (window as any).showArtifact({ enabled: false }));
  await expect(page.locator("iframe")).toHaveCount(0);
});
