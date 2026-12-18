import { expect, test } from "@playwright/test";

// 首次提交时不预置 active-thread，确保刷新靠应用自己找回原请求。
test("新会话首次发送附件未到达服务端，刷新后重试原请求且不重传", async ({ page }) => {
  const requests: { url: string; body: { request_id: string; attachment_ids: string[] } }[] = [];
  const uploads: string[] = [];
  const selected: string[] = [];
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({
    json: { files: { uploadEnabled: true, downloadEnabled: true } },
  }));
  await page.route("**/api/sessions/*/files", async route => {
    if (route.request().method() === "GET") return route.fulfill({ json: [] });
    const file_id = "00000000-0000-4000-8000-" + String(uploads.length + 1).padStart(12, "0");
    const payload = route.request().postDataBuffer()?.toString("utf8");
    const ordinal = payload?.match(/synthetic-([12])/)?.[1];
    if (!ordinal) throw new Error("未收到合成附件");
    selected[Number(ordinal) - 1] = file_id;
    uploads.push(file_id);
    return route.fulfill({ json: { file_id, name: "部门明细.xlsx", size: 12 } });
  });
  await page.route("**/api/sessions/*/turns", route => {
    const body = route.request().postDataJSON();
    requests.push({ url: route.request().url(), body });
    if (requests.length === 1) return route.abort("connectionfailed");
    return route.fulfill({ json: { commandId: body.request_id, turnId: "original-turn", status: "queued" } });
  });
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await expect(input).toBeVisible();
  // 拦截上传接口，只验证桌面状态恢复。真实文件校验由后端用例覆盖。
  await page.locator('input[type="file"]').first().setInputFiles([1, 2].map(n => ({
    name: "部门明细.xlsx", mimeType: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    buffer: Buffer.from("synthetic-" + n),
  })), { timeout: 5000 });
  await expect.poll(() => uploads.length).toBe(2);
  await input.fill("两份表按部门汇总");
  await page.getByRole("button", { name: "发送消息", exact: true }).click();
  const retry = page.getByRole("button", { name: "重试同一请求" });
  await expect(retry).toBeVisible();
  await page.reload();
  await expect(retry).toBeVisible();
  expect(requests).toHaveLength(1);
  await retry.click();
  await expect.poll(() => requests.length).toBe(2);
  expect(requests[0].body.request_id).toBeTruthy();
  expect(requests[0].body.attachment_ids).toHaveLength(2);
  expect(requests[0].body.attachment_ids).toEqual(selected);
  expect(new Set(requests[0].body.attachment_ids)).toEqual(new Set(uploads));
  expect(requests[1]).toEqual(requests[0]);
  expect(uploads).toHaveLength(2);
  await expect(page.getByLabel("会话消息").getByText("两份表按部门汇总", { exact: true })).toHaveCount(1);
});
