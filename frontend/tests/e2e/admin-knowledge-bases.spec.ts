import { expect, test, type Page } from "@playwright/test";
import type { Base, Draft, Source } from "../../src/components/knowledge/api";

const root = "/api/admin/knowledge-bases";
const skill = "9007199254740995";
const account = "9007199254740997";
const snapshot = {
  revision: "1", rules: [], lastSyncAt: null,
  directory: {
    departments: [{ id: "20", name: "市场拓展部", status: "0", parentId: null },
      { id: "30", name: "技术研发部", status: "0", parentId: null }],
    users: [{ id: "81", account: "test", departmentId: "20", name: "测试员工", status: "0", posts: [] }],
  },
  accounts: [{ sourceId: "81", userId: account, role: "0", status: "0", skills: [] }],
  skills: [{ id: skill, name: "pricing", label: "销售报价", status: "0", bound: true },
    { id: "8", name: "delivery", label: "交付助手", status: "0", bound: false }],
};

function base(n: number, name: string): Base {
  return {
    id: String(100 + n), kbKey: ["product-docs", "delivery-docs", "internal-pricing", "market-research", "office-policy"][n] ?? "kb-" + n,
    name, datasetId: "rf_" + n, description: "资料说明和常见问题。", documentCount: [128, 36, 24, 58, 42][n] ?? 0,
    sourceUpdatedAt: "2026-12-17T16:15:00", refreshedAt: "2026-12-18T12:00:00", refreshFailed: false,
    sourceStatus: "AVAILABLE", revision: 1, status: n < 2 ? "ENABLED" : "PENDING", enabled: true,
    allow: { all: false, includeChildren: true, departmentIds: n === 0 ? ["20", "30"] : n === 1 ? ["30"] : [], roles: [], userIds: [] },
    exclude: { userIds: [], departmentIds: [] }, skillIds: n === 0 ? [skill] : [],
  };
}

async function mount(page: Page, count = 5) {
  await page.route("**/agui/run/info", route => route.fulfill({ json: {
    version: "2.0.0", mode: "sse", agents: { chat: { id: "chat", name: "Session Chat", capabilities: {} } },
    telemetryDisabled: true, threadEndpoints: {}, suggestions: false,
  } }));
  const names = ["产品文档知识库", "交付资料知识库", "内部定价知识库", "市场资料知识库", "企业制度知识库"];
  const rows = Array.from({ length: count }, (_, n) => base(n, names[n] ?? "资料库" + n));
  const writes: { path: string; body: any }[] = [];
  const state = { rows, writes, conflict: false, drop: false, failPreview: false, failAdopt: false };
  await page.route("**/api/**", async route => {
    const req = route.request(), url = new URL(req.url()), q = url.searchParams;
    const json = (data: unknown, status = 200) => route.fulfill({ json: data, status });
    if (url.pathname === "/api/auth/me") return json({ userId: "1", name: "管理员", phone: "000", admin: true });
    if (url.pathname === "/api/admin/permissions") return json(snapshot);
    if (!url.pathname.startsWith(root)) return json({});
    const path = url.pathname.slice(root.length);
    const size = Number(q.get("size")), current = Number(q.get("page")), start = (current - 1) * size;
    const keyword = q.get("keyword") ?? "";
    if (!path) {
      const data = state.rows.filter(r => (r.name.includes(keyword) || r.kbKey.includes(keyword))
        && ["ALL", r.status].includes(q.get("status")!));
      return json({ items: data.slice(start, start + size), page: current, size, total: data.length });
    }
    if (path === "/sources") {
      const data: Source[] = Array.from({ length: 12 }, (_, n) => ({
        ...base(n, names[n] ?? "来源库" + n), adopted: state.rows.some(r => r.datasetId === "rf_" + n),
      })).filter(r => r.name.includes(keyword));
      return json({ items: data.slice(start, start + size), page: current, size, mayHaveMore: start + size < data.length });
    }
    const body = req.postData() ? req.postDataJSON() : null;
    if (body && !path.endsWith("/preview")) writes.push({ path, body });
    if (path === "/adoptions") {
      if (state.failAdopt) return json({ error: "请刷新目录" }, 409);
      const added = body.datasetIds.map((id: string) => base(Number(id.slice(3)), "来源库" + id.slice(3)));
      state.rows.unshift(...added);
      return json(added.map((r: Base) => ({ ...r, outcome: "CREATED" })));
    }
    const item = state.rows.find(r => r.id === path.split("/")[1]);
    if (!item) return json({ error: "不存在" }, 404);
    if (path.endsWith("/preview")) {
      if (state.failPreview) return json({ error: "预览暂不可用" }, 503);
      const d: Draft = body;
      const hasAllow = !!(d.allow.all || d.allow.departmentIds.length || d.allow.userIds.length || d.allow.roles.length);
      const total = d.allow.all ? 47 : d.allow.departmentIds.length ? 12 : 0;
      return json({ revision: item.revision, total, hasAllow, invalidTargets: [],
        departments: total ? [{ departmentId: "20", name: "市场拓展部", count: total }] : [],
        lastUnbindSkillIds: item.skillIds.filter(id => !d.skillIds.includes(id)) });
    }
    if (path.endsWith("/withdraw")) {
      state.rows.splice(state.rows.indexOf(item), 1);
      return json({ id: item.id, revision: item.revision + 1 });
    }
    if (body) {
      if (state.conflict) return json({ error: "配置已变化" }, 409);
      Object.assign(item, body, { revision: item.revision + 1 });
      item.status = !item.enabled ? "DISABLED" : item.allow.all || item.allow.departmentIds.length ? "ENABLED" : "PENDING";
      if (state.drop) return route.abort();
    }
    return json({ item, invalidTargets: [] });
  });
  await page.goto("/");
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await page.getByRole("button", { name: "知识库管理" }).click();
  await expect(page.getByText("共 " + count + " 个知识库")).toBeVisible();
  return state;
}

const button = (page: Page, name: string) => page.getByRole("button", { name, exact: true });
const row = (page: Page, text: string) => page.locator(".kb-table tbody tr").filter({ hasText: text });

test("列表筛选、来源跨页选择、纳管失败保留与成功定位", async ({ page }, info) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const state = await mount(page);
  await page.screenshot({ path: info.outputPath("list.png") });
  await page.getByLabel("知识库状态").selectOption("PENDING");
  await expect(page.getByText("共 3 个知识库")).toBeVisible();
  await page.getByLabel("搜索知识库名称或标识").fill("product-docs");
  await expect(page.getByText("未找到匹配的知识库", { exact: false })).toBeVisible();
  await button(page, "清除筛选").click();
  await button(page, "从 RAGFlow 选择").click();
  await expect(button(page, "确认纳管")).toBeDisabled();
  await expect(page.getByRole("checkbox", { name: "产品文档知识库" })).toBeDisabled();
  await page.screenshot({ path: info.outputPath("sources.png") });
  await page.getByLabel("来源库5").check();
  await button(page, "下一页").click();
  await page.getByLabel("来源库10").check();
  await expect(page.getByText("已选 2 个")).toBeVisible();
  state.failAdopt = true;
  await button(page, "确认纳管").click();
  await expect(page.getByText("请刷新目录")).toBeVisible();
  await expect(page.getByLabel("来源库10")).toBeChecked();
  state.failAdopt = false;
  await button(page, "确认纳管").click();
  await expect(row(page, "来源库10")).toBeVisible();
  expect(state.writes[1].body).toEqual({ datasetIds: ["rf_5", "rf_10"] });
});

test("授权预览、人员映射、通用多选、冲突保留与丢失回执后回读", async ({ page }, info) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const state = await mount(page);
  await row(page, "内部定价").getByText("配置权限").click();
  await expect(page.getByText("尚未设置允许规则")).toBeVisible();
  await page.getByLabel("普通员工").check();
  await expect(page.getByText("当前范围内无人获得检索权限")).toBeVisible();
  await page.getByRole("button", { name: /指定部门/ }).click();
  await page.getByRole("checkbox", { name: "市场拓展部" }).check();
  await page.getByRole("button", { name: /指定部门/ }).click();
  await page.getByLabel("包含子部门").uncheck();
  await page.getByRole("button", { name: /排除人员/ }).click();
  await page.getByRole("checkbox", { name: /测试员工/ }).check();
  await page.getByRole("button", { name: /排除人员/ }).click();
  await button(page, "绑定 Skill").click();
  await page.getByRole("checkbox", { name: /销售报价/ }).check();
  await page.getByRole("checkbox", { name: /交付助手/ }).check();
  await button(page, "收起").click();
  await expect(page.getByText("预计授权 12 人")).toBeVisible();
  await page.screenshot({ path: info.outputPath("drawer.png") });
  state.conflict = true;
  await button(page, "保存配置").click();
  await expect(page.getByText("配置已变化", { exact: false })).toBeVisible();
  expect(state.writes[0].body).toEqual({
    revision: 1, allow: { all: false, includeChildren: false, departmentIds: ["20"], userIds: [], roles: ["0"] },
    exclude: { userIds: [account], departmentIds: [] }, skillIds: [skill, "8"], confirmedLastUnbindSkillIds: [],
  });
  await expect(page.getByLabel("普通员工")).toBeChecked();
  state.conflict = false;
  await button(page, "重新加载").click();
  await expect(page.getByLabel("普通员工")).not.toBeChecked();
  state.drop = true;
  await page.getByLabel("全员").check();
  await expect(page.getByText("预计授权 47 人")).toBeVisible();
  await button(page, "保存配置").click();
  await expect(page.getByText("已核实知识库配置保存成功")).toBeVisible();
  expect(state.writes).toHaveLength(2);
});

test("停用保留绑定，恢复后取消编辑不写入，最后解绑和取消纳管必须确认", async ({ page }) => {
  const state = await mount(page);
  const product = row(page, "产品文档");
  await product.getByText("停用", { exact: true }).click();
  await expect(product.getByText("已停用")).toBeVisible();
  await product.getByText("启用", { exact: true }).click();
  await expect(product.getByText("已启用")).toBeVisible();
  await product.getByText("配置权限").click();
  await button(page, "取消绑定").click();
  await button(page, "保存配置").click();
  await expect(page.getByText(/销售报价 将恢复普通检索范围/)).toBeVisible();
  await button(page, "返回编辑").click();
  await button(page, "取消").click();
  expect(state.writes).toHaveLength(2);
  await product.getByText("取消纳管").click();
  await expect(page.getByText(/销售报价 将恢复普通检索范围/)).toBeVisible();
  await button(page, "确认取消纳管").click();
  await expect(page.getByText("已取消纳管，源库和文档已保留")).toBeVisible();
  await expect(product).toHaveCount(0);
  expect(state.writes[2].body).toEqual({ revision: 3, confirmedLastUnbindSkillIds: [skill] });
});

test("预览失败时阻止提交，旧响应不能覆盖新草稿", async ({ page }) => {
  const state = await mount(page);
  state.failPreview = true;
  await row(page, "产品文档").getByText("配置权限").click();
  await expect(page.getByText(/暂无法预估/)).toBeVisible();
  await expect(button(page, "保存配置")).toBeDisabled();
  state.failPreview = false;
  await button(page, "重试").click();
  await expect(page.getByText("预计授权 12 人")).toBeVisible();
  let release!: () => void;
  const wait = new Promise<void>(resolve => { release = resolve; });
  await page.route("**/100/preview", async route => {
    if (!route.request().postDataJSON().allow.all) return route.fallback();
    await wait;
    await route.fulfill({ json: { total: 99, hasAllow: true, departments: [], invalidTargets: [], lastUnbindSkillIds: [] } });
  });
  const started = page.waitForRequest("**/100/preview");
  await page.getByLabel("全员").check();
  await started;
  await page.getByLabel("全员").uncheck();
  await expect(page.getByText("预计授权 12 人")).toBeVisible();
  const returned = page.waitForResponse("**/100/preview");
  release();
  await returned;
  await button(page, "取消绑定").click();
  await button(page, "保存配置").click();
  await button(page, "确认解绑并保存").click();
  await expect(page.getByText("知识库配置已保存")).toBeVisible();
  expect(state.writes[0].body.confirmedLastUnbindSkillIds).toEqual([skill]);
});

test("深色偏好下窄屏长名称、来源异常、末页移除和空态", async ({ page }, info) => {
  await page.addInitScript(() => localStorage.setItem("haizhuo.user-theme", "dark"));
  const state = await mount(page, 21);
  await expect(page.locator("html")).toHaveAttribute("data-user-theme", "dark");
  state.rows[20].name = "长名称".repeat(24);
  state.rows[20].refreshFailed = true;
  await page.setViewportSize({ width: 390, height: 844 });
  await button(page, "下一页").click();
  await expect(page.getByText(/刷新失败/)).toBeVisible();
  await expect(page.locator(".admin-scroll").evaluate(s => s.scrollWidth <= s.clientWidth)).resolves.toBeTruthy();
  await page.screenshot({ path: info.outputPath("narrow.png") });
  await button(page, "取消纳管").click();
  await button(page, "确认取消纳管").click();
  await expect(page.getByText("共 20 个知识库")).toBeVisible();
  state.rows = [];
  await page.getByLabel("知识库状态").selectOption("PENDING");
  await button(page, "清除筛选").click();
  await expect(page.getByText("暂无已纳管知识库")).toBeVisible();
});
