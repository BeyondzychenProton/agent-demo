import { test, expect } from "@playwright/test";
import { writeFile } from "node:fs/promises";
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
test("多帧预算、连续尺寸和重复挂载有界，宿主继续响应", async ({ page, browser }) => {
  const html = '<p>bounded sample</p><script>addEventListener("message",e=>{if(e.data?.type==="theme"){for(let i=0;i<300;i++)parent.postMessage({type:"size",token:e.data.token,height:i%2?999999:-99999},"*")}})</script>';
  let reads = 0;
  await page.route("**/api/sessions/*/html-artifacts/*", async route => { reads++; await route.fulfill({ json: { artifactId: "0123456789abcdef0123456789abcdef", title: "压力样本", summary: "有限300条尺寸消息", html, sha256: "a".repeat(64), bytes: html.length } }); });
  await page.setViewportSize({ width: 1200, height: 2000 });
  await page.goto("/tests/fixtures/html-artifact.html");
  await expect(page.getByText("压力样本")).toBeVisible();
  const before = await page.evaluate(() => (performance as any).memory?.usedJSHeapSize ?? null);
  const ref = '::html-artifact{id="0123456789abcdef0123456789abcdef"}';
  await page.evaluate(text => (window as any).showArtifact({ key: "many", item: { text } }), Array(4).fill(ref).join("\n\n"));
  await expect(page.locator("iframe")).toHaveCount(2);
  const mounted = await page.locator("iframe").count();
  const latencies = await page.evaluate(async () => {
    const samples: number[] = [];
    for (let i = 0; i < 20; i++) { const start = performance.now(); await new Promise(resolve => requestAnimationFrame(resolve)); samples.push(performance.now() - start); }
    return samples;
  });
  expect(Math.max(...latencies)).toBeLessThan(2000);
  for (const frame of await page.locator("iframe").all()) {
    const h = await frame.evaluate(f => f.getBoundingClientRect().height); expect(h).toBeGreaterThanOrEqual(120); expect(h).toBeLessThanOrEqual(1200);
  }
  for (let i = 0; i < 5; i++) {
    await page.evaluate(() => (window as any).showArtifact({ enabled: false })); await expect(page.locator("iframe")).toHaveCount(0);
    await page.evaluate(i => (window as any).showArtifact({ key: `cycle-${i}` }), i); await expect(page.locator("iframe")).toHaveCount(1);
  }
  await page.evaluate(() => (window as any).showArtifact({ enabled: false })); await expect(page.locator("iframe")).toHaveCount(0);
  const after = await page.evaluate(() => (performance as any).memory?.usedJSHeapSize ?? null);
  await writeFile("../verification/generative-ui-v1/implementation/browser-resource-results.json", JSON.stringify({ browser: browser.version(), syntheticHtmlBytes: Buffer.byteLength(html), maxVisibleFrames: mounted, resizeMessagesPerInnerTheme: 300, cycles: 5, frameLatenciesMs: latencies, heapBefore: before, heapAfter: after, reads, finalMounted: 0, limitations: ["Browser heap estimate is not process RSS or hard memory limit", "No infinite loop or unbounded allocation executed", "Synthetic fixtures do not prove real-model product acceptance"] }, null, 2));
});
