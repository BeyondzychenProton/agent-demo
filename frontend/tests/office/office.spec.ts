import { test, expect } from "@playwright/test";
import { readFile } from "node:fs/promises";

test("真实 Docker 与本机脚本模型，桌面上传、刷新、四轮版本下载", async ({ page }) => {
  let listed: string[] = [];
  const downloaded: string[] = [];
  page.on("response", async response => {
    if (response.ok() && response.request().method() === "GET" && response.url().endsWith("/files")) {
      const list = await response.json().catch(() => null);
      if (Array.isArray(list)) listed = list.map(item => item.file_id);
    }
  });
  const requests: string[][] = [];
  let uploads = 0;
  page.on("request", request => {
    if (request.method() === "GET" && request.url().includes("/files/")) downloaded.push(request.url().split("/").at(-1)!);
    if (request.method() !== "POST") return;
    if (request.url().endsWith("/files")) uploads++;
    if (request.url().endsWith("/turns")) requests.push(request.postDataJSON().attachment_ids ?? []);
  });
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  const files = await Promise.all([1, 2].map(async id => ({
    name: "部门明细.xlsx", mimeType: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    buffer: await (await page.request.get("/api/test/sheet/" + id)).body(),
  })));
  await page.locator('input[type="file"]').setInputFiles(files);
  await expect(page.getByText("已上传", { exact: true })).toHaveCount(2);
  const versions: Buffer[] = [];
  const prompts = ["两份表按部门汇总，给我带柱状图的 Excel。", "给刚才的报告加一列占比。",
    "回到最初两份表，统计每个部门有几条记录，部门逆序。", "把占比和记录数合成一张表。"];
  const buttons = page.getByRole("button", { name: /汇总.xlsx.*下载/ });
  async function download(first = false) {
    const waiting = page.waitForEvent("download");
    await (first ? buttons.first() : buttons.last()).click();
    const file = await waiting;
    expect(file.suggestedFilename()).toBe("汇总.xlsx");
    const bytes = await readFile(await file.path());
    expect(bytes.subarray(0, 2).toString()).toBe("PK");
    return bytes;
  }
  for (const [index, prompt] of prompts.entries()) {
    await input.fill(prompt);
    await page.getByLabel("发送消息", { exact: true }).click();
    await expect(input).toBeEnabled({ timeout: 60000 });
    if (!index) await page.reload();
    await expect.poll(() => listed.length, { timeout: 15000 }).toBe(index + 1);
    await expect(page.getByLabel("会话消息").getByText(prompt, { exact: true })).toHaveCount(1);
    versions.push(await download());
  }
  expect(uploads).toBe(2);
  expect(requests.map(ids => ids.length)).toEqual([2, 0, 0, 0]);
  expect(new Set(downloaded)).toEqual(new Set(listed));
  const transcript = page.getByLabel("会话消息");
  await transcript.evaluate(element => element.scrollTo(0, 0));
  await expect(transcript.getByText(prompts[0]!, { exact: true })).toBeVisible();
  expect(await download(true)).toEqual(versions[0]);
  expect(new Set(versions.map(bytes => bytes.toString("base64"))).size).toBe(4);
});
