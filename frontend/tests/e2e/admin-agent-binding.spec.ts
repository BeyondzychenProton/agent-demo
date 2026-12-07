import { test, expect, type Page } from "@playwright/test";

async function openAgent(page: Page) {
  await page.goto("/");
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await page.getByRole("button", { name: "Agent 管理", exact: true }).click();
  await expect(page.getByRole("checkbox", { name: "first", exact: true })).toBeChecked();
}

test("两名管理员的旧页面不能覆盖新绑定，冲突后保留选择直到显式刷新", async ({ context, page }) => {
  let revision = 0;
  let names = ["first"];
  const writes: { expectedRevision: string; bindings: { name: string; versionId: string }[] }[] = [];
  const skills = ["first", "second"].map((name, index) => ({ name, description: name, versionId: String(index + 1),
    status: "0", visibleScope: "0", platformVersion: "1.0.0", versionNo: "1" }));
  await context.route("**/api/auth/me", route => route.fulfill({ json: { userId: 1, name: "管理员", admin: true } }));
  await context.route("**/api/v2/threads**", route => route.fulfill({ json: { items: [], threads: [], total: 0,
    page: { items: [], eventCursor: "0", hasMore: false }, status: { syncState: "ready", pendingCount: 0 } } }));
  await context.route("**/api/admin/permissions", route => route.fulfill({ json: { revision: "1", directory: { users: [], departments: [] }, accounts: [], rules: [], skills: [] } }));
  await context.route("**/api/admin/skills/options", route => route.fulfill({ json: skills.map(skill => ({ ...skill,
    currentVersionId: skill.versionId, versions: [{ id: skill.versionId, platformVersion: "1.0.0", versionNo: "1" }] })) }));
  await context.route("**/api/admin/agents/session-chat**", async route => {
    if (route.request().method() === "PUT") {
      const body = route.request().postDataJSON(); writes.push(body);
      if (body.expectedRevision !== String(revision)) return route.fulfill({ status: 409, json: { error: "绑定配置已更新" } });
      names = body.bindings.map((binding: { name: string }) => binding.name); revision++;
      return route.fulfill({ status: 204 });
    }
    return route.fulfill({ json: { agentId: "session-chat", revision: String(revision), skills: skills.filter(skill => names.includes(skill.name)) } });
  });
  const secondPage = await context.newPage();
  await openAgent(page); await openAgent(secondPage);
  await page.getByRole("checkbox", { name: "second", exact: true }).check();
  await page.getByRole("button", { name: "保存固定版本" }).click();
  await expect(page.getByRole("status")).toContainText("固定版本已保存");
  await secondPage.getByRole("checkbox", { name: "first", exact: true }).uncheck();
  await secondPage.getByRole("button", { name: "保存固定版本" }).click();
  await expect(secondPage.getByRole("status")).toContainText("本页选择已保留");
  await expect(secondPage.getByRole("checkbox", { name: "first", exact: true })).not.toBeChecked();
  await expect(secondPage.getByRole("checkbox", { name: "second", exact: true })).not.toBeChecked();
  await expect(secondPage.getByRole("button", { name: "保存固定版本" })).toBeDisabled();
  expect(writes.map(write => write.expectedRevision)).toEqual(["0", "0"]);
  expect(names).toEqual(["first", "second"]);
  await secondPage.getByRole("button", { name: "刷新", exact: true }).click();
  await expect(secondPage.getByRole("checkbox", { name: "second", exact: true })).toBeChecked();
  await expect(secondPage.getByRole("button", { name: "保存固定版本" })).toBeEnabled();
  await secondPage.close();
});

test("保存遇到服务故障时保留草稿并允许重试", async ({ page }) => {
  await page.route("**/api/auth/me", route => route.fulfill({ json: { userId: 1, name: "管理员", admin: true } }));
  await page.route("**/api/v2/threads**", route => route.fulfill({ json: { items: [], threads: [], total: 0,
    page: { items: [], eventCursor: "0", hasMore: false }, status: { syncState: "ready", pendingCount: 0 } } }));
  await page.route("**/api/admin/permissions", route => route.fulfill({ json: { revision: "1", directory: { users: [], departments: [] }, accounts: [], rules: [], skills: [] } }));
  await page.route("**/api/admin/skills/options", route => route.fulfill({ json: [{ name: "first", description: "说明", currentVersionId: "1", versions: [{ id: "1", platformVersion: "1.0.0", versionNo: "1" }] }] }));
  await page.route("**/api/admin/agents/session-chat**", route => route.request().method() === "PUT"
    ? route.fulfill({ status: 503, json: { error: "暂时无法保存" } })
    : route.fulfill({ json: { revision: "7", skills: [{ name: "first", description: "说明", status: "0", visibleScope: "0", versionId: "1", platformVersion: "1.0.0", versionNo: "1" }] } }));
  await openAgent(page);
  await page.getByRole("checkbox", { name: "first", exact: true }).uncheck();
  await page.getByRole("button", { name: "保存固定版本" }).click();
  await expect(page.getByRole("status")).toHaveText("暂时无法保存");
  await expect(page.getByRole("checkbox", { name: "first", exact: true })).not.toBeChecked();
  await expect(page.getByRole("button", { name: "保存固定版本" })).toBeEnabled();
});
