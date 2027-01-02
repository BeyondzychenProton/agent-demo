import { test, expect } from "@playwright/test";
import { directoryArchive } from "../../src/components/skillDirectory";

test("管理端 mock 流程支持导入、连接验证、依赖和未保存保护", async ({ page }) => {
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const skill = { name: "meeting", displayName: "会议预订", status: null, description: "会议室查询",
    dependenciesTracked: true, availableCount: 1, dependencyCount: 1 };
  const preview = { ...skill, importId: "7", revision: "1", state: "PREVIEW", nextPlatformVersion: "1.0.0",
    archive: { archived: false, revision: "0" }, files: [{ path: "SKILL.md", byteSize: 20 }],
    tools: [{ sourceKey: "room.search", toolKey: "room.search", description: "查询会议室", write: false,
      providerName: "会议服务", matched: true, available: true, required: true }] };
  let committed = false;
  await page.route("**/api/auth/me", route => route.fulfill({ json: { userId: 1, name: "管理员", admin: true } }));
  await page.route("**/api/admin/skills/catalog?*", route => route.fulfill({ json: {
    items: committed ? [skill] : [], total: Number(committed), counts: { draft: Number(committed) }, page: 1, size: 20 } }));
  await page.route("**/api/admin/skill-packages", route => {
    expect(route.request().method()).toBe("POST");
    expect(route.request().postDataBuffer()?.includes(Buffer.from("meeting.zip"))).toBe(true);
    return route.fulfill({ json: preview });
  });
  await page.route("**/api/admin/skill-packages/imports/7/commit", route => {
    expect(route.request().postDataJSON()).toMatchObject({ revision: "1", publish: false });
    committed = true;
    return route.fulfill({ json: { ...preview, state: "DRAFT", versionId: "8" } });
  });
  let service = { id: "1", providerKey: "meeting", displayName: "会议服务", enabled: true,
    configured: true, health: "HEALTHY", controlVersion: 0, transport: "HTTP", description: "", ownerName: "",
    instance: { id: "test", startedAt: "" }, discoveredCount: 1, openCount: 1 };
  let checks = 0;
  await page.route("**/api/admin/mcp/services**", route => {
    const path = new URL(route.request().url()).pathname;
    if (path.endsWith("/verify")) {
      const success = ++checks === 2;
      return route.fulfill({ json: { success, message: success ? "连接验证通过" : "连接失败（模拟）" } });
    }
    if (path.endsWith("/metadata")) {
      expect(route.request().postDataJSON()).toMatchObject({ expectedVersion: 0, displayName: "测试服务" });
      service = { ...service, displayName: "测试服务", controlVersion: 1 };
      return route.fulfill({ json: service });
    }
    if (path.endsWith("/1")) return route.fulfill({ json: service });
    const items = path.endsWith("/tools") ? [{ id: "2", toolKey: "room.search", present: true, enabled: true,
      serviceEnabled: true, loadedInCurrentInstance: true, approvalPolicy: "ASK" }] : [service];
    return route.fulfill({ json: { items, total: 1, page: 1, size: 20, counts: { all: 1, enabled: 1, disabled: 0 } } });
  });
  await page.goto("/");
  await button("账户菜单").click();
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await button("Skills 管理").click();
  await button("导入 Skill 包").click();
  const file = Object.assign(new File(["# Meeting"], "SKILL.md"), { webkitRelativePath: "meeting/SKILL.md" });
  const zip = await directoryArchive([file]);
  await page.locator('input[type="file"]').setInputFiles({ name: "meeting.zip", mimeType: "application/zip",
    buffer: Buffer.from(await zip.arrayBuffer()) });
  await button("确定导入").click();
  await expect(page.getByRole("row").filter({ hasText: "room.search" })).toContainText("查询会议室");
  await button("返回列表").last().click();
  await expect(button("会议预订")).toBeVisible();
  await button("MCP 管理").click();
  await button("详情").click();
  await button("重新验证连接").click();
  await expect(page.getByText("连接失败（模拟）").first()).toBeVisible();
  await button("重新验证连接").click();
  await expect(page.getByText("连接验证通过").first()).toBeVisible();
  await page.getByLabel("名称 *", { exact: true }).fill("测试服务");
  await button("关闭服务详情").click();
  await expect(page.getByRole("dialog", { name: "尚有未保存的修改" })).toBeVisible();
  await button("继续编辑").click();
  await button("保存信息").click();
  await expect(page.getByText("服务信息已保存").first()).toBeVisible();
  await button("关闭服务详情").click();
  await expect(button("测试服务")).toBeVisible();
  await button("Skills 管理").click();
  await expect(button("会议预订")).toBeVisible();
});
