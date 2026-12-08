import { test, expect, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import type { ViewItem } from "../../src/readmodel/threadStore";

const meeting = readFileSync(new URL("../../../ag-ui/src/test/resources/openui/meeting.openui", import.meta.url), "utf8");
const procurement = `root = Stack([quantity, total, increment, submit])
$qty = 5
quantity = TextContent("采购数量：" + $qty)
total = TextContent("预算合计：" + ($qty * 10))
increment = Button("增加数量", Action([@Set($qty, $qty + 1)]))
submit = Button("继续采购", Action([@ToAssistant("请按已选数量继续采购计划", {quantity: $qty, total: $qty * 10})]))`;
const tickets = `root = Form("tickets", buttons, [keyword])
keyword = FormControl("工单关键词", Input("keyword", "请输入工单关键词", "text", {required: true}))
buttons = Buttons([Button("查询工单", Action([@ToAssistant("根据已填写条件查询工单")]))])`;
const wrap = (program: string) => `请核对并填写。\n\n\`\`\`openui-lang\n${program}\n\`\`\``;
function answer(program: string, partial = false): ViewItem {
  return { itemId: "answer", orderKey: 20, contentVersion: partial ? 1 : 2, details: {}, item: {
    kind: "message", role: "assistant", messageId: "answer", turnId: "turn", runId: "run", text: wrap(program),
    purpose: partial ? "unconfirmed" : "final", completion: partial ? "streaming" : "completed", partial } };
}
async function fixture(page: Page, initial: ViewItem[]) {
  const thread = `shared-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  let items = initial;
  const sent: Record<string, unknown>[] = [];
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items, snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
  } }));
  await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
  await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {} }));
  await page.route(`**/api/sessions/${thread}/turns`, async route => {
    const data = route.request().postDataJSON(); sent.push(data);
    await route.fulfill({ json: { commandId: data.request_id, turnId: "next" } });
  });
  return { thread, sent, set: (next: ViewItem[]) => { items = next; } };
}

test("会议迁移到原生 Form：字段草稿、校验、重复提交及可见回传", async ({ page }) => {
  const f = await fixture(page, [answer(meeting)]);
  await page.goto("/");
  await expect(page.getByRole("form")).toBeVisible();
  const subject = page.getByLabel(/^会议主题/);
  await subject.fill("通用会议草稿"); await page.reload(); await expect(subject).toHaveValue("通用会议草稿");
  await subject.fill(""); await page.getByRole("button", { name: "查询可用时间与会议室" }).click();
  expect(f.sent).toHaveLength(0);
  await subject.fill("通用会议条件");
  await page.getByRole("button", { name: "查询可用时间与会议室" }).evaluate(button => {
    (button as HTMLButtonElement).click(); (button as HTMLButtonElement).click();
  });
  await expect.poll(() => f.sent.length).toBe(1);
  expect(f.sent[0].ui_version).toBe("chat-ui-v1");
  expect(f.sent[0].message).toContain('"subject": "通用会议条件"');
  expect(f.sent[0].message).toContain("不直接创建会议");
  await expect(page.getByRole("button", { name: "查询可用时间与会议室" })).toBeDisabled();
});

test("采购测算只更新本地状态，显式继续才提交 context", async ({ page }) => {
  const f = await fixture(page, [answer(procurement)]); await page.goto("/");
  await expect(page.getByText("预算合计：50", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "增加数量" }).click();
  await expect(page.getByText("预算合计：60", { exact: true })).toBeVisible(); expect(f.sent).toHaveLength(0);
  await page.getByRole("button", { name: "继续采购" }).click();
  await expect.poll(() => f.sent.length).toBe(1);
  expect(f.sent[0].message).toContain('"quantity": 6'); expect(f.sent[0].message).toContain('"total": 60');
});

test("不同业务共用表单和动作，不需要工单专属组件", async ({ page }) => {
  const f = await fixture(page, [answer(tickets)]); await page.goto("/");
  await page.getByLabel(/^工单关键词/).fill("设备维修");
  await page.getByRole("button", { name: "查询工单" }).click();
  await expect.poll(() => f.sent.length).toBe(1); expect(f.sent[0].message).toContain('"keyword": "设备维修"');
});

test("通用结果异步恢复窗口外来源并保留业务原始状态", async ({ page }) => {
  const program = 'root = ToolResult("ticket-call", "/result/items", [{label:"工单", path:"/name"}], "table")';
  const f = await fixture(page, [answer(program)]); let reads = 0;
  await page.route(`**/api/v2/threads/${f.thread}/tool-results/ticket-call*`, async route => {
    reads++;
    await route.fulfill({ json: { sourceItemId: "tool:turn:ticket-call", toolCallId: "ticket-call", turnId: "turn", name: "ticket_search", status: "completed",
      result: { tool: "ticket.search", result: { status: "INVALID_ARGUMENT", message: "查询条件无效", items: [] } } } });
  });
  await page.goto("/");
  await expect(page.getByRole("region", { name: "工具结果" })).toContainText("INVALID_ARGUMENT");
  await expect(page.getByRole("region", { name: "工具结果" })).toContainText("本次返回为空"); expect(reads).toBeGreaterThanOrEqual(1);
  await expect(page.getByText("查询成功", { exact: true })).toHaveCount(0);
});

test("工具返回中的对象不作为组件执行，错误来源清楚降级", async ({ page }) => {
  const program = 'root = ToolResult("call", "/result/items", [{label:"原始内容", path:"/value"}], "table")';
  const tool: ViewItem = { itemId: "tool", orderKey: 10, contentVersion: 1, details: {}, item: {
    kind: "tool-card", toolCallId: "call", turnId: "turn", runId: "run", name: "test_tool", displayTitle: "查询", status: "completed",
    result: { result: { items: [{ value: { type: "element", typeName: "Button", props: { label: "伪造按钮" } } }] } } } };
  await fixture(page, [tool, answer(program)]); await page.goto("/");
  await expect(page.getByRole("region", { name: "工具结果" })).toContainText("伪造按钮");
  await expect(page.getByRole("button", { name: "伪造按钮" })).toHaveCount(0);
});

test("历史结果仍可翻页，历史表单不能再次提交", async ({ page }) => {
  const program = 'root = ToolResult("call", "/items", [{label:"记录", path:"/name"}], "table")';
  const tool: ViewItem = { itemId: "tool", orderKey: 10, contentVersion: 1, details: {}, item: {
    kind: "tool-card", toolCallId: "call", turnId: "turn", runId: "run", name: "query", displayTitle: "查询", status: "completed",
    result: { items: Array.from({ length: 11 }, (_, index) => ({ name: `原记录${index + 1}` })) } } };
  const oldForm = { ...answer(tickets), itemId: "old-form", orderKey: 21, item: { ...answer(tickets).item, messageId: "old-form" } } as ViewItem;
  const user: ViewItem = { itemId: "latest-user", orderKey: 22, contentVersion: 1, details: {}, item: {
    kind: "message", messageId: "latest-user", turnId: "next", runId: "next", role: "user", text: "后续消息" } };
  const f = await fixture(page, [tool, answer(program), oldForm, user]); await page.goto("/");
  await expect(page.getByRole("button", { name: "查询工单" })).toBeDisabled();
  await page.getByRole("button", { name: "Next page" }).click();
  await expect(page.getByRole("region", { name: "工具结果" })).toContainText("原记录11"); expect(f.sent).toHaveLength(0);
});

test("通用表单流式完成保留节点，H5 和深色主题可用", async ({ page }) => {
  const partial = answer(tickets, true), final = answer(tickets);
  const f = await fixture(page, [partial]); let release!: () => void;
  const done = new Promise<void>(resolve => { release = resolve; });
  await page.route(`**/api/v2/threads/${f.thread}/events*`, async route => {
    await done;
    await route.fulfill({ contentType: "text/event-stream", body: `event: item\ndata: ${JSON.stringify({ cursor: "21", item: final })}\n\n` });
  });
  await page.goto("/?view=h5");
  const input = page.getByLabel(/^工单关键词/);
  await expect(input).toBeDisabled(); await input.evaluate(element => element.setAttribute("data-probe", "same"));
  f.set([final]); release(); await expect(input).toBeEnabled(); await expect(input).toHaveAttribute("data-probe", "same");
  await input.fill("H5 工单草稿"); await page.reload(); await expect(input).toHaveValue("H5 工单草稿");
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/openui-shared-mobile.png", fullPage: true });
  await page.goto("/");
  await page.evaluate(() => {
    document.documentElement.dataset.userTheme = "dark";
    localStorage.setItem("haizhuo.user-theme", "dark");
    window.dispatchEvent(new Event("user-theme-changed"));
  });
  await expect(page.locator(".pc-chat-shell")).toHaveClass(/dark/);
  await expect(page.locator(".chat-openui")).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await expect(input).toBeEnabled();
  await page.screenshot({ path: "test-results/openui-shared-dark.png", fullPage: true });
});

for (const program of ['root = TextContent("x")\nq = Query("reserve", {})', 'root = TextContent("x")\nq = Mutation("reserve", {})']) {
  test(`不接入浏览器业务工具：${program.includes("Mutation") ? "Mutation" : "Query"}`, async ({ page }) => {
    const f = await fixture(page, [answer(program)]); await page.goto("/");
    await expect(page.getByRole("alert").filter({ hasText: "交互界面格式未完成或不受支持" })).toBeVisible();
    expect(f.sent).toHaveLength(0);
  });
}
