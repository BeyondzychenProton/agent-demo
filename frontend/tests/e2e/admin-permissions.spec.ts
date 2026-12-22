import { test, expect } from "@playwright/test";
import type { Page } from "@playwright/test";
import type { Directory } from "../../src/components/OrganizationDirectory";
import type { PermissionSnapshot } from "../../src/components/permissions";

const baseDirectory: Directory = {
  departments: [{ id: "200", parentId: null, name: "总公司", status: "0" }, { id: "201", parentId: "200", name: "研发部", status: "0" }],
  users: [
    { id: "101", departmentId: "200", account: "alice", name: "张三", employeeNo: "HZ-001", employmentStatus: "在职", email: null, status: "0", groups: ["公司领导"], posts: [
      { postId: "9007199254740995", postCode: "DEV", postName: "研发工程师" }, { postId: "302", postCode: "LEAD", postName: "项目负责人" },
    ] },
    { id: "102", departmentId: "201", account: "bob", name: "李四", employeeNo: "HZ-002", email: null, status: "0", posts: [] },
    { id: "103", departmentId: "201", account: "carol", name: "停用成员", email: null, status: "1" },
  ],
};
function fixture(directory = structuredClone(baseDirectory)): PermissionSnapshot {
  return { revision: "1", directory, lastSyncAt: "2026-11-30T10:30:00", rules: [], skills: [
    { id: "1", name: "meeting-booking", label: "会议预订", status: "0", bound: true },
    { id: "2", name: "business-radar", label: "商情雷达", status: "0", bound: true },
  ], accounts: directory.users.map((member, i) => ({ sourceId: member.id, userId: String(i + 11), role: i === 0 ? "1" : "0", status: member.status, skills: [
    { skillId: "1", mode: "INHERIT", effective: false, source: "未授权" }, { skillId: "2", mode: "INHERIT", effective: false, source: "未授权" },
  ] })) };
}
async function mount(page: Page, snapshot = fixture()) {
  await page.route("**/api/auth/me", route => route.fulfill({ json: { userId: 1, name: "管理员", phone: "000", admin: true } }));
  await page.route("**/api/admin/permissions", route => route.fulfill({ json: snapshot }));
  await page.goto("/");
  await page.getByRole("button", { name: "账户菜单" }).click(); await page.getByRole("menuitem", { name: "管理界面" }).click();
  await expect(page.getByRole("row", { name: /张三/ })).toBeVisible();
  return snapshot;
}
test("新版通讯录展示真实字段并支持岗位名称编码大整数ID工号角色筛选", async ({ page }) => {
  await mount(page);
  const member = page.getByRole("row", { name: /张三/ });
  await expect(page.getByRole("columnheader", { name: "平台角色" })).toBeVisible();
  await expect(member.getByText("研发工程师", { exact: true })).toBeVisible();
  await expect(member.getByText("项目负责人", { exact: true })).toBeVisible();
  for (const query of ["研发工程师", "lead", "9007199254740995", "HZ-001"]) {
    await page.getByLabel("搜索成员").fill(query);
    await expect(member).toBeVisible();
    await expect(page.locator("tbody tr")).toHaveCount(1);
  }
  await page.getByLabel("搜索成员").clear();
  await page.getByLabel("筛选角色").selectOption("1");
  await expect(page.locator("tbody tr")).toHaveCount(1);
  await page.getByRole("button", { name: "重置", exact: true }).click();
  await expect(page.locator("tbody tr")).toHaveCount(3);
  await page.getByRole("button", { name: /公司领导/ }).click();
  await expect(page.locator("tbody tr")).toHaveCount(1);
  await page.getByRole("button", { name: "字段映射", exact: true }).click();
  const mapping = page.getByRole("dialog", { name: "通讯录字段映射" });
  await expect(mapping.getByText("支持一人多岗", { exact: false })).toBeVisible();
  await expect(mapping.getByText(/不按岗位名称自动推断公司领导/)).toBeVisible();
});
test("部门树只统计启用成员，列表状态筛选和刷新保持可用", async ({ page }) => {
  const data = await mount(page);
  const organization = page.locator(".admin-org");
  await expect(organization.getByRole("button", { name: "海卓云智 2 位", exact: true })).toBeVisible();
  await expect(organization.getByRole("button", { name: "总公司 2 位", exact: true })).toBeVisible();
  await expect(organization.getByRole("button", { name: "研发部 1 位", exact: true })).toBeVisible();
  await page.getByLabel("筛选状态").selectOption("0");
  await expect(page.getByRole("row", { name: /停用成员/ })).toHaveCount(0);
  await organization.getByRole("button", { name: "总公司 2 位", exact: true }).click();
  await page.getByLabel("筛选状态").selectOption("1");
  await expect(page.getByRole("row", { name: /停用成员/ })).toBeVisible();
  data.accounts[1].status = "1";
  await page.getByRole("button", { name: "刷新通讯录" }).click();
  await expect(organization.getByRole("button", { name: "海卓云智 1 位", exact: true })).toBeVisible();
  await expect(page.getByLabel("筛选状态")).toHaveValue("1");
  await organization.getByRole("button", { name: "收起总公司" }).click();
  await expect(organization.getByRole("button", { name: /研发部/ })).toHaveCount(0);
});
test("配置权限可留空变更原因并提交个人授权与角色状态", async ({ page }) => {
  const data = await mount(page);
  let saved: Record<string, unknown> | null = null;
  await page.route("**/api/admin/permissions/users/11", async route => {
    saved = route.request().postDataJSON() as Record<string, unknown>;
    data.revision = "2"; data.accounts[0].skills[0] = { skillId: "1", mode: "GRANT", effective: true, source: "个人授权" };
    await route.fulfill({ status: 200, body: "" });
  });
  await page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "配置权限" }).click();
  const drawer = page.getByRole("dialog", { name: "配置权限" });
  await expect(drawer.getByRole("button", { name: "保存权限" })).toBeEnabled();
  await expect(drawer.getByText("变更原因（选填）")).toBeVisible();
  await expect(drawer.getByText("研发工程师、项目负责人")).toBeVisible();
  await expect(drawer.getByLabel("业务数据范围")).toBeDisabled();
  await drawer.getByLabel("会议预订授权方式").selectOption("GRANT");
  await drawer.getByRole("button", { name: "保存权限" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "1 项" })).toBeVisible();
  expect(saved).toEqual({ expectedRevision: "1", role: "1", status: "0", overrides: { "1": "GRANT", "2": "INHERIT" }, reason: "" });
  await page.reload();
  await page.getByRole("button", { name: "账户菜单" }).click(); await page.getByRole("menuitem", { name: "管理界面" }).click();
  await expect(page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "1 项" })).toBeVisible();
});
test("撤销部门授权可留空变更原因", async ({ page }) => {
  const data = fixture();
  data.rules = [{ id: "1", skillId: "1", departmentIds: ["200"], reason: "原授权", covered: 2, effective: 1 }];
  await mount(page, data);
  await page.route("**/api/admin/permissions/rules/1/revoke", async route => {
    expect(route.request().postDataJSON()).toEqual({ expectedRevision: "1", reason: "" });
    data.rules = [];
    data.revision = "2";
    await route.fulfill({ status: 200, body: "" });
  });
  await page.getByRole("tab", { name: "部门授权", exact: true }).click();
  await page.getByRole("button", { name: "撤销", exact: true }).click();
  const drawer = page.getByRole("dialog", { name: "撤销部门授权" });
  await expect(drawer.getByRole("button", { name: "确认撤销" })).toBeEnabled();
  await expect(drawer.getByText("变更原因（选填）")).toBeVisible();
  await drawer.getByRole("button", { name: "确认撤销" }).click();
  await expect(page.getByText("部门授权已撤销")).toBeVisible();
});
test("过期配置保存失败时保留输入，不伪造成功提示或关闭抽屉", async ({ page }) => {
  await mount(page);
  await page.route("**/api/admin/permissions/users/11", route => route.fulfill({ status: 409, json: { error: "配置已被修改，请刷新后重试" } }));
  await page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "配置权限" }).click();
  const drawer = page.getByRole("dialog", { name: "配置权限" });
  await drawer.getByLabel("商情雷达授权方式").selectOption("DENY");
  await drawer.getByLabel("变更原因", { exact: true }).fill("暂时排除");
  await drawer.getByRole("button", { name: "保存权限" }).click();
  await expect(drawer.getByRole("alert")).toHaveText("配置已被修改，请刷新后重试");
  await expect(drawer.getByLabel("变更原因", { exact: true })).toHaveValue("暂时排除");
  await expect(drawer.getByLabel("商情雷达授权方式")).toHaveValue("DENY");
  await expect(page.getByText("权限已保存，变更已记录")).toHaveCount(0);
});
test("部门授权调用后端预览再保存，变更记录使用抽屉和前后对比", async ({ page }) => {
  const data = await mount(page);
  let previewCalls = 0, saveCalls = 0;
  await page.route("**/api/admin/permissions/rules/preview", route => {
    previewCalls++;
    expect(route.request().postDataJSON().departmentIds).toEqual(["200"]);
    return route.fulfill({ json: { added: 1, existing: 0, removed: 0, skipped: 1, members: [
      { id: "101", name: "张三", departmentId: "200", before: false, after: true, result: "新增授权" },
      { id: "103", name: "停用成员", departmentId: "201", before: false, after: false, result: "跳过：账号停用" },
    ] } });
  });
  await page.route("**/api/admin/permissions/rules", async route => {
    saveCalls++; const body = route.request().postDataJSON();
    data.rules = [{ id: "1", skillId: body.skillId, departmentIds: body.departmentIds, reason: body.reason, covered: 2, effective: 1 }]; data.revision = "2";
    await route.fulfill({ status: 200, body: "" });
  });
  await page.getByRole("tab", { name: "部门授权", exact: true }).click();
  await page.getByRole("button", { name: "新增部门授权", exact: true }).click();
  const drawer = page.getByRole("dialog", { name: "新增部门授权" });
  await drawer.getByLabel("选择 Skill").selectOption({ label: "会议预订" });
  await drawer.locator(".permission-select").click();
  await drawer.getByLabel("总公司", { exact: true }).check();
  await drawer.getByRole("button", { name: "预览授权" }).click();
  await expect(drawer.getByText("跳过：账号停用")).toBeVisible();
  expect(previewCalls).toBe(1); expect(saveCalls).toBe(0);
  await drawer.getByRole("button", { name: "确认保存" }).click();
  await expect(page.getByText("1 / 2 人")).toBeVisible();
  expect(saveCalls).toBe(1);
  await page.route("**/api/admin/permissions/history?**", route => route.fulfill({ json: { total: 1, page: 1, size: 20, items: [
    { id: "p-1", type: "USER", action: "更新个人权限", target: "张三", actor: "真实操作者", time: "2026-11-30T10:30:00", reason: "暂时排除", before: { role: "0", status: "0", overrides: {} }, after: { role: "0", status: "0", overrides: { "1": "DENY" } } },
  ] } }));
  await page.getByRole("button", { name: "变更记录", exact: true }).click();
  const history = page.getByRole("dialog", { name: "变更记录" });
  await history.getByLabel("变更类型").selectOption("USER");
  await expect(history.getByText("真实操作者 · 暂时排除")).toBeVisible();
  await history.getByRole("button", { name: "查看详情" }).click();
  const detail = page.getByRole("dialog", { name: "变更详情" });
  await expect(detail.getByRole("cell", { name: "跟随部门", exact: true })).toBeVisible();
  await expect(detail.getByRole("cell", { name: "个人排除", exact: true })).toBeVisible();
  await detail.getByRole("button", { name: "返回变更记录" }).click();
  await expect(history.getByLabel("变更类型")).toHaveValue("USER");
});
test("取消个人配置不会提交，读取失败可重试且不使用浏览器演示配置", async ({ page }) => {
  const data = fixture(); let failReads = true, writes = 0;
  await page.route("**/api/auth/me", route => route.fulfill({ json: { userId: 1, name: "管理员", phone: "000", admin: true } }));
  await page.route("**/api/admin/permissions", route => { return failReads ? route.fulfill({ status: 503, json: { error: "数据库暂时不可用" } }) : route.fulfill({ json: data }); });
  await page.route("**/api/admin/permissions/users/*", route => { writes++; return route.fulfill({ status: 200, body: "" }); });
  await page.goto("/"); await page.getByRole("button", { name: "账户菜单" }).click(); await page.getByRole("menuitem", { name: "管理界面" }).click();
  await expect(page.getByText("数据库暂时不可用")).toBeVisible();
  failReads = false;
  await page.getByRole("button", { name: "重新加载" }).click();
  await page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "配置权限" }).click();
  await page.getByRole("dialog", { name: "配置权限" }).getByRole("button", { name: "取消" }).click();
  expect(writes).toBe(0);
});

test("关闭重开抽屉重置未保存草稿和历史筛选", async ({ page }) => {
  await mount(page);
  const open = () => page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "配置权限" }).click();
  await open();
  let drawer = page.getByRole("dialog", { name: "配置权限" });
  await drawer.getByLabel("商情雷达授权方式").selectOption("DENY");
  await drawer.getByLabel("变更原因", { exact: true }).fill("未保存的原因");
  await drawer.getByRole("button", { name: "取消" }).click();
  await open();
  drawer = page.getByRole("dialog", { name: "配置权限" });
  await expect(drawer.getByLabel("变更原因", { exact: true })).toHaveValue("");
  await expect(drawer.getByLabel("商情雷达授权方式")).toHaveValue("INHERIT");
  await drawer.getByRole("button", { name: "取消" }).click();
  await page.route("**/api/admin/permissions/history?**", route => route.fulfill({ json: { total: 0, page: 1, size: 20, items: [] } }));
  await page.getByRole("button", { name: "变更记录", exact: true }).click();
  await page.getByLabel("变更类型").selectOption("USER");
  await page.getByRole("dialog").getByRole("button", { name: "关闭", exact: true }).first().click();
  await page.getByRole("button", { name: "变更记录", exact: true }).click();
  await expect(page.getByLabel("变更类型")).toHaveValue("ALL");
});

test("保存后的新快照不会被较慢的旧刷新覆盖", async ({ page }) => {
  const data = await mount(page);
  let release: (() => void) | undefined;
  let started: (() => void) | undefined;
  const oldStarted = new Promise<void>(resolve => { started = resolve; });
  const oldResponse = structuredClone(data);
  let first = true;
  await page.route("**/api/admin/permissions", async route => {
    if (first) {
      first = false; started?.();
      await new Promise<void>(resolve => { release = resolve; });
      await route.fulfill({ json: oldResponse });
    } else await route.fulfill({ json: data });
  });
  await page.getByRole("button", { name: "刷新通讯录" }).click();
  await oldStarted;
  await page.route("**/api/admin/permissions/users/11", async route => {
    data.revision = "2";
    data.accounts[0].skills[0] = { skillId: "1", mode: "GRANT", effective: true, source: "个人授权" };
    await route.fulfill({ status: 200, body: "" });
  });
  await page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "配置权限" }).click();
  const drawer = page.getByRole("dialog", { name: "配置权限" });
  await drawer.getByLabel("会议预订授权方式").selectOption("GRANT");
  await drawer.getByLabel("变更原因", { exact: true }).fill("新配置");
  await drawer.getByRole("button", { name: "保存权限" }).click();
  await expect(drawer).toHaveCount(0);
  await expect(page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "1 项" })).toBeVisible();
  const oldFinished = page.waitForResponse(response => response.url().endsWith("/api/admin/permissions"));
  release?.();
  await oldFinished;
  await expect(page.getByRole("row", { name: /张三/ }).getByRole("button", { name: "1 项" })).toBeVisible();
});
