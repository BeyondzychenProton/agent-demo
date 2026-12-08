import { test, expect, type Page } from "@playwright/test";
import type { ApprovalDisplayConfig } from "../../src/components/mcpApi";

async function mount(page: Page, failure?: 409 | 503, approvalDisplay: ApprovalDisplayConfig | null = null) {
  const service = { id: "1", providerKey: "mantianxing", displayName: "会议服务", description: "", ownerName: "",
    enabled: true, configured: true, controlVersion: 0, health: "HEALTHY", discoveredCount: 1, openCount: 1,
    transport: "HTTP", lastLatencyMs: null, lastCheckedAt: null, lastSuccessAt: null, updatedAt: null,
    instance: { id: "test", startedAt: "" } };
  let tool = { id: "2", toolKey: "room.reserve", description: "预约会议室", write: true, approvalPolicy: "ASK",
    enabled: true, serviceEnabled: true, present: true, controlVersion: 0,
    loadedInCurrentInstance: true, definitionChanged: false, approvalDisplay, inputSchema: { type: "object", properties: { to: { type: "string", title: "目标" }, subject: { type: "string" } } } };
  const writes: unknown[] = [];
  let operations: unknown[] = [];
  await page.route("**/api/auth/me", r => r.fulfill({ json: { userId: 1, name: "管理员", admin: true } }));
  await page.route("**/api/v2/threads**", r => r.fulfill({ json: { items: [], threads: [], total: 0,
    page: { items: [], eventCursor: "0", hasMore: false }, status: { syncState: "ready", pendingCount: 0 } } }));
  await page.route("**/api/admin/permissions", r => r.fulfill({ json: { revision: "1", directory: { users: [], departments: [] }, accounts: [], rules: [], skills: [] } }));
  await page.route("**/api/admin/mcp/services**", async route => {
    const url = new URL(route.request().url());
    if (url.pathname.endsWith("/approval-display")) {
      const body = route.request().postDataJSON(); writes.push(body);
      if (failure) return route.fulfill({ status: failure, json: { code: "MCP_VERSION_CONFLICT", message: "保存失败" } });
      tool = { ...tool, approvalDisplay: body.approvalDisplay, controlVersion: tool.controlVersion + 1 };
      return route.fulfill({ json: tool });
    }
    if (url.pathname.endsWith("/approval-policy")) {
      const body = route.request().postDataJSON(); writes.push(body);
      if (failure) return route.fulfill({ status: failure, json: { code: "MCP_VERSION_CONFLICT", message: "保存失败" } });
      tool = { ...tool, approvalPolicy: body.approvalPolicy, controlVersion: 1 };
      operations = [{ id: "1", action: "TOOL_APPROVAL_POLICY_CHANGED", result: "SUCCESS", actorName: "管理员",
        detail: { toolKey: tool.toolKey, before: "ASK", after: "AUTO" }, createdAt: "2026-12-04T10:00:00+08:00" }];
      return route.fulfill({ json: tool });
    }
    if (url.pathname.endsWith("/tools/2")) return route.fulfill({ json: tool });
    if (url.pathname.endsWith("/tools")) return route.fulfill({ json: { items: [tool], total: 1, page: 1, size: 20 } });
    if (url.pathname.endsWith("/operations")) return route.fulfill({ json: { items: operations, total: operations.length, page: 1, size: 20 } });
    if (url.pathname.endsWith("/1")) return route.fulfill({ json: service });
    return route.fulfill({ json: { items: [service], total: 1, page: 1, size: 20, counts: { all: 1, enabled: 1, disabled: 0 } } });
  });
  await page.goto("/");
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await page.getByRole("button", { name: "MCP 管理", exact: true }).click();
  await page.getByRole("button", { name: "详情", exact: true }).click();
  await page.getByRole("button", { name: "room.reserve", exact: true }).click();
  return writes;
}

test("默认自动展示无需填写或保存，展开查看不会产生配置写入", async ({ page }) => {
  const writes = await mount(page);
  const dialog = page.getByRole("dialog", { name: "工具详情" });
  await expect(dialog.getByText("当前使用默认自动展示，无需填写或保存展示配置。", { exact: true })).toBeVisible();
  await expect(dialog.getByText(/无需逐个 Skill 配置/)).toBeVisible();
  await expect(dialog.getByLabel("审批操作名称")).toBeHidden();
  await expect(dialog.getByRole("button", { name: "保存展示配置" })).toBeHidden();
  await dialog.screenshot({ path: "test-results/approval-auto-default.png" });
  const advanced = dialog.locator("summary");
  await advanced.click();
  await expect(dialog.getByLabel("审批操作名称")).toHaveValue("");
  await expect(dialog.getByRole("button", { name: "保存展示配置" })).toBeDisabled();
  await expect(dialog.getByLabel("审批展示预览").locator("dt")).toHaveText(["目标", "subject"]);
  await advanced.click();
  await dialog.getByRole("button", { name: "关闭", exact: true }).click();
  expect(writes).toEqual([]);
});

test("已有自定义配置仍默认收起，可查看并保存恢复自动展示", async ({ page }) => {
  const writes = await mount(page, undefined, { schemaVersion: 1, operationName: "已有操作名称", impactText: "已有提示",
    fields: [{ path: "/to", label: "收件人", hideWhenEmpty: true }] });
  const dialog = page.getByRole("dialog", { name: "工具详情" });
  await expect(dialog.getByText(/当前使用自定义展示设置/)).toBeVisible();
  await expect(dialog.getByLabel("审批操作名称")).toBeHidden();
  await dialog.locator("summary").click();
  await expect(dialog.getByLabel("审批操作名称")).toHaveValue("已有操作名称");
  await dialog.getByRole("button", { name: "恢复默认展示" }).click();
  await dialog.getByRole("button", { name: "保存展示配置" }).click();
  await expect(dialog.getByText(/当前使用默认自动展示/)).toBeVisible();
  await dialog.getByRole("button", { name: "关闭", exact: true }).click();
  await page.getByRole("button", { name: "room.reserve", exact: true }).click();
  await expect(dialog.getByLabel("审批操作名称")).toBeHidden();
  await expect(dialog.getByText(/当前使用默认自动展示/)).toBeVisible();
  expect(writes).toEqual([{ expectedVersion: 0, approvalDisplay: null }]);
});

test("管理员保存审批设置后列表与变更记录同步，读写属性保持独立", async ({ page }) => {
  const writes = await mount(page);
  const dialog = page.getByRole("dialog", { name: "工具详情" });
  await expect(dialog.getByText(/按写操作处理/)).toBeVisible();
  await dialog.getByRole("radio", { name: /无需审批/ }).check();
  await dialog.getByRole("button", { name: "保存审批设置" }).click();
  await expect(dialog.getByText("审批设置已保存", { exact: true })).toBeVisible();
  expect(writes).toEqual([{ approvalPolicy: "AUTO", expectedVersion: 0 }]);
  await dialog.getByRole("button", { name: "关闭", exact: true }).click();
  const row = page.getByRole("row", { name: /room.reserve/ });
  await expect(row.getByText("无需审批", { exact: true })).toBeVisible();
  await expect(row.getByRole("switch")).toHaveAttribute("aria-checked", "true");
  await page.getByRole("button", { name: "变更记录", exact: true }).click();
  await expect(page.getByText("调用审批：需要审批 → 无需审批", { exact: true })).toBeVisible();
});

for (const status of [409, 503] as const) {
  test(`保存返回${status}时保留选择，冲突须显式重新加载`, async ({ page }) => {
    const writes = await mount(page, status);
    const dialog = page.getByRole("dialog", { name: "工具详情" });
    await dialog.getByRole("radio", { name: /无需审批/ }).check();
    await dialog.getByRole("button", { name: "保存审批设置" }).click();
    await expect(dialog.getByRole("alert")).toBeVisible();
    await expect(dialog.getByRole("radio", { name: /无需审批/ })).toBeChecked();
    expect(writes).toHaveLength(1);
    if (status === 409) {
      await expect(dialog.getByRole("button", { name: "保存审批设置" })).toBeDisabled();
      await dialog.getByRole("button", { name: "重新加载当前设置" }).click();
      await expect(dialog.getByRole("radio", { name: /^需要审批/ })).toBeChecked();
    }
  });
}

test("管理员编辑共享展示名称与顺序、预览并可恢复默认", async ({ page }) => {
  const writes = await mount(page);
  const dialog = page.getByRole("dialog", { name: "工具详情" });
  await dialog.getByText("高级展示设置（可选）", { exact: true }).click();
  await dialog.getByLabel("审批操作名称").fill("发送测试邮件");
  await dialog.locator("summary").click();
  await expect(dialog.locator("summary")).toContainText("有未保存更改");
  await dialog.locator("summary").click();
  await expect(dialog.getByLabel("审批操作名称")).toHaveValue("发送测试邮件");
  await dialog.getByLabel("审批影响提示").fill("收件人将收到邮件");
  await dialog.getByLabel("字段名称 to", { exact: true }).fill("收件人");
  await dialog.getByRole("button", { name: "上移字段 subject", exact: true }).click();
  const preview = dialog.getByLabel("审批展示预览");
  await expect(preview).toContainText("发送测试邮件"); await expect(preview).toContainText("收件人将收到邮件");
  await expect(preview.locator("dt")).toHaveText(["subject", "收件人"]);
  await page.screenshot({ path: "test-results/approval-display-admin.png", fullPage: true });
  await dialog.getByRole("button", { name: "保存展示配置" }).click();
  expect(writes).toMatchObject([{ expectedVersion: 0, approvalDisplay: { schemaVersion: 1, operationName: "发送测试邮件", fields: [{ path: "/subject" }, { path: "/to", label: "收件人" }] } }]);
  await dialog.getByRole("button", { name: "恢复默认展示" }).click();
  await dialog.getByRole("button", { name: "保存展示配置" }).click();
  expect(writes[1]).toEqual({ expectedVersion: 1, approvalDisplay: null });
});
for (const status of [409, 503] as const) {
  test(`展示配置保存${status}时保留草稿`, async ({ page }) => {
    await mount(page, status); const dialog = page.getByRole("dialog", { name: "工具详情" });
    await dialog.getByText("高级展示设置（可选）", { exact: true }).click();
    await dialog.getByLabel("审批操作名称").fill("未保存草稿");
    await dialog.getByRole("button", { name: "保存展示配置" }).click();
    await expect(dialog.getByRole("alert")).toBeVisible(); await expect(dialog.getByLabel("审批操作名称")).toHaveValue("未保存草稿");
    if (status === 409) await expect(dialog.getByRole("button", { name: "保存展示配置" })).toBeDisabled();
  });
}
