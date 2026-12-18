import { test, expect } from "@playwright/test";

for (const [theme, width] of [["dark", 400], ["light", 1280]] as const) {
  test("PC 四轮同名成品、按轮下载与失效状态 " + theme, async ({ page }) => {
    await page.setViewportSize({ width, height: 840 });
    await page.addInitScript(theme => localStorage.setItem("haizhuo.user-theme", theme), theme);
    await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({
      json: { files: { uploadEnabled: false, downloadEnabled: true } },
    }));
    const prompts = ["两份表按部门汇总", "增加占比", "统计原始笔数", "按部门合并"];
    const items = prompts.flatMap((text, index) => (index === 3 ? ["user"] : ["user", "assistant"]).map((role, n) => ({
      itemId: index + role, contentVersion: 1, details: {}, orderKey: 2 * index + n,
      item: { kind: "message", role, turnId: "t" + index, runId: "r" + index, messageId: index + role,
        text: n ? "已核验" : text, partial: false },
    })));
    await page.route("**/api/v2/threads/*/view", route => route.fulfill({ json: {
      page: { items, hasMore: false, eventCursor: "0" }, status: { syncState: "ready", activeRun: null,
        revision: 65, pendingCount: 0, execSeq: 65, inboxSeq: 65, commands: [] },
    } }));
    const files = prompts.map((_, index) => ({ file_id: "id" + index, turn_id: "t" + index,
      name: "报告.xlsx", size: 60, expires_at: index === 2 ? "2020-01-01T00:00:00Z" : "2099-12-01T00:00:00Z" }));
    let unavailable = true;
    await page.route("**/api/sessions/*/files", route => unavailable ? route.fulfill({ status: 503 })
      : route.fulfill({ json: [...files, files[0]] }));
    const downloads: string[] = [];
    await page.route("**/api/sessions/*/files/*", route => {
      downloads.push(route.request().url().split("/").at(-1)!);
      return route.fulfill({ body: "synthetic" });
    });
    await page.goto("/");
    const refresh = page.getByRole("button", { name: "刷新文件列表" });
    await expect(refresh).toBeVisible();
    unavailable = false;
    await refresh.click();
    const cards = page.getByRole("button", { name: /报告.xlsx/ });
    await expect(cards).toHaveCount(4);
    await expect(cards.nth(2)).toBeDisabled();
    await expect(page.locator('input[type="file"]')).toHaveCount(0);
    for (const text of prompts) await expect(page.getByLabel("会话消息").getByText(text, { exact: true })).toHaveCount(1);
    for (const index of [0, 1, 3]) {
      const download = page.waitForEvent("download");
      await cards.nth(index).click();
      expect((await download).suggestedFilename()).toBe("报告.xlsx");
    }
    expect(downloads).toEqual(["id0", "id1", "id3"]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  });
}

test("上传乱序、失败重试、移除和启动拒绝", async ({ page }) => {
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: { files: { uploadEnabled: true } } }));
  let uploads = 0;
  await page.route("**/api/sessions/*/files", async route => {
    const index = ++uploads;
    const first = route.request().postDataBuffer()!.includes("first-file");
    if (first) await new Promise(resolve => setTimeout(resolve, 300));
    if (!first && index <= 2) return route.fulfill({ status: 409 });
    return route.fulfill({ json: { file_id: first ? "first" : "second" } });
  });
  const sends: string[][] = [];
  await page.route("**/api/sessions/*/turns", route => {
    const body = route.request().postDataJSON();
    sends.push(body.attachment_ids);
    return route.fulfill({ json: { commandId: body.request_id, turnId: "t", status: "rejected", error: "拒绝测试" } });
  });
  await page.goto("/");
  const input = page.locator('input[type="file"]');
  const file = (content: string) => ({ name: "同名.xlsx", mimeType: "application/octet-stream", buffer: Buffer.from(content) });
  await input.setInputFiles(Array.from({ length: 6 }, () => file("one")));
  await expect(page.getByText("每条消息最多 5 份文件")).toBeVisible();
  expect(uploads).toBe(0);
  await input.setInputFiles([file("first-file"), file("second-file")]);
  await expect(page.getByTitle("同名.xlsx")).toHaveText(["1. 同名.xlsx", "2. 同名.xlsx"]);
  await page.getByPlaceholder("向海豚提问，或按@调用技能").fill("统计");
  const send = page.getByRole("button", { name: "发送消息", exact: true });
  await expect(send).toBeDisabled();
  await page.getByRole("button", { name: /数量超限，重试/ }).click();
  await expect(send).toBeEnabled();
  expect(uploads).toBe(3);
  await input.setInputFiles(file("first-file"));
  await page.getByLabel("移除附件 3").click();
  await expect(page.getByTitle("同名.xlsx")).toHaveText(["1. 同名.xlsx", "2. 同名.xlsx"]);
  await send.click();
  await expect(page.getByText(/任务启动被拒绝.*拒绝测试/)).toBeVisible();
  expect(sends).toEqual([["first", "second"]]);
});

test("提交已接收但断线，刷新从命令定位同一轮，不重传也不重复回显", async ({ page }) => {
  let received = "", uploads = 0, posts = 0;
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: { files: { uploadEnabled: true } } }));
  await page.route("**/api/sessions/*/files", route => {
    uploads++;
    return route.fulfill({ json: { file_id: "a" } });
  });
  await page.route("**/api/sessions/*/turns", route => {
    received = route.request().postDataJSON().request_id;
    posts++;
    return route.abort();
  });
  const prompt = "只处理一次";
  let visible = false;
  await page.route("**/api/v2/threads/*/view", route => route.fulfill({ json: {
    unregistered: !visible, page: { items: visible ? [{ itemId: "m", orderKey: 1, contentVersion: 1, details: {},
      item: { kind: "message", messageId: "m", role: "user", turnId: "turn", runId: "run", text: prompt } }] : [],
      hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", busy: false, revision: visible ? 1 : 0, pendingCount: 0, activeRun: null,
      commands: visible ? [{ commandId: received, status: "completed", turnId: "turn" }] : [] },
  } }));
  await page.goto("/");
  await page.locator('input[type="file"]').setInputFiles({ name: "测试.xlsx", mimeType: "application/octet-stream", buffer: Buffer.from("sample") });
  await page.getByPlaceholder("向海豚提问，或按@调用技能").fill(prompt);
  await page.getByLabel("发送消息", { exact: true }).click();
  await expect(page.getByText("重试同一请求")).toBeVisible();
  visible = true;
  await page.reload();
  await expect(page.getByLabel("会话消息").getByText(prompt, { exact: true })).toHaveCount(1);
  await expect(page.getByText("重试同一请求")).toHaveCount(0);
  expect([uploads, posts]).toEqual([1, 1]);
  await page.goto("/?view=h5");
  await expect(page.getByPlaceholder("发消息…")).toBeVisible();
  await expect(page.locator('input[type="file"]')).toHaveCount(0);
});

test("扩展格式只按当前能力开放，HTML 不进入上传选择", async ({ page }) => {
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: { files: {
    uploadEnabled: true, downloadEnabled: true, inputFormats: ["xlsx", "md", "csv", "docx", "pdf", "txt", "html"],
  } } }));
  const names: string[] = [];
  await page.route("**/api/sessions/*/files", route => {
    if (route.request().method() === "GET") return route.fulfill({ json: [] });
    names.push("file");
    return route.fulfill({ json: { file_id: "x" + names.length } });
  });
  await page.goto("/");
  const picker = page.locator('input[type="file"]');
  await expect(picker).toHaveAttribute("accept", ".xlsx,.csv,.docx,.pdf,.txt,.md");
  await picker.setInputFiles(["md", "csv", "docx", "pdf", "txt"].map(ext => ({
    name: "示例." + ext, mimeType: "application/octet-stream", buffer: Buffer.from("mock"),
  })));
  await expect(page.getByText("已上传", { exact: true })).toHaveCount(5);
  expect(names).toHaveLength(5);
});
