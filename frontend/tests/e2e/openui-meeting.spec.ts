import { test, expect, type Page } from "@playwright/test";
import type { ViewItem } from "../../src/readmodel/threadStore";

const formSource = 'root = MeetingForm({subject: "项目讨论", participants: "测试参会人", startTime: "2040-01-02T09:30", endTime: "2040-01-02T11:30"})';
const reply = (program = formSource) => `请填写会议条件，时间为北京时间。\n\n\`\`\`openui-lang\n${program}\n\`\`\``;
function answer(text: string, partial = false): ViewItem {
  return { itemId: "answer", orderKey: 100, contentVersion: partial ? 1 : 2, details: {}, item: {
    kind: "message", messageId: "answer", turnId: "turn", runId: "run", role: "assistant", text,
    purpose: partial ? "unconfirmed" : "final", completion: partial ? "streaming" : "completed", partial,
  } };
}
const rooms: ViewItem = { itemId: "rooms", orderKey: 99, contentVersion: 1, details: {}, item: {
  kind: "tool-card", toolCallId: "rooms", turnId: "turn", runId: "run", name: "room_search", displayTitle: "查询会议室", status: "completed",
  result: { tool: "room.search", result: { status: "SUCCESS", rooms: [{ chamberId: 1, chamberName: "受控测试会议室", chamberNumber: "1601", place: "测试区域", maxPeople: 8, facility: "测试设施" }] } },
} };
async function fixture(page: Page, initial: ViewItem[]) {
  await page.route("**/cards/*/responses", route => { throw Error("旧会议表单不得关联新卡 "+route.request().method()); });
  const thread = `openui-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  let items = initial;
  let commands: object[] = [];
  const status = (active = false) => ({ syncState: "ready", activeRun: active ? "run" : null, busy: active,
    execSeq: 100, inboxSeq: commands.length, revision: 1, pendingCount: 0, commands });
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items, snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0", projectionUpdatedAt: 1 },
    status: status(items.some(entry => entry.item.kind === "message" && !!entry.item.partial)),
  } }));
  await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
  await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {} }));
  return { thread, status, set: (next: ViewItem[], receipts: object[] = []) => { items = next; commands = receipts; } };
}
async function open(page: Page) { await page.goto("/"); await expect(page.locator('form[aria-label="会议条件表单"]')).toBeVisible({ timeout: 15000 }); }

test("流式追加保留组件身份，生成中禁止提交，离屏保留草稿且刷新只恢复默认值", async ({ page }) => {
  const partial = answer(reply().slice(0, -3), true);
  const older: ViewItem[] = Array.from({ length: 35 }, (_, index) => ({ itemId: `old-${index}`, orderKey: index,
    contentVersion: 1, details: {}, item: { kind: "message", messageId: `old-${index}`, turnId: `old-${index}`, runId: "old", role: "user", text: `早期消息 ${index} ${"历史内容。".repeat(35)}` } }));
  const final = answer(reply() + '\n\n```openui-lang\nroot = MeetingResult("rooms")\n```');
  const f = await fixture(page, [...older, rooms, partial]);
  let release!: () => void; const ready = new Promise<void>(resolve => { release = resolve; });
  await page.route(`**/api/v2/threads/${f.thread}/events*`, async route => {
    await ready;
    await route.fulfill({ contentType: "text/event-stream", body: `event: item\ndata: ${JSON.stringify({ cursor: "101", item: final })}\n\nevent: status\ndata: ${JSON.stringify(f.status())}\n\n` });
  });
  await open(page);
  const subject = page.getByLabel("会议主题", { exact: true });
  await expect(subject).toBeDisabled();
  await subject.evaluate(element => element.setAttribute("data-mount-probe", "same"));
  f.set([...older, rooms, final]); release();
  await expect(subject).toBeEnabled(); await expect(subject).toHaveAttribute("data-mount-probe", "same");
  await expect(page.getByRole("region", { name: "会议查询结果" })).toContainText("受控测试会议室");
  await subject.fill("尚未失焦的草稿");
  const transcript = page.getByLabel("会话消息", { exact: true });
  await transcript.evaluate(element => { element.scrollTop = 0; element.dispatchEvent(new Event("scroll")); });
  await expect(subject).toHaveCount(0);
  await transcript.evaluate(element => { element.scrollTop = element.scrollHeight; element.dispatchEvent(new Event("scroll")); });
  await expect(subject).toHaveValue("尚未失焦的草稿");
  await page.reload(); await expect(subject).toHaveValue("项目讨论");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(transcript).toBeVisible();
  await expect(subject).toHaveValue("项目讨论");
  await subject.scrollIntoViewIfNeeded();
  await expect(subject).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/openui-meeting-mobile.png", fullPage: true });
  await expect(page.locator("[data-openui-devtools-auto-mount]")).toHaveCount(0);
});

test("同帧重复提交只发一次，正文与能力发送到原会话，已受理表单刷新后只读", async ({ page }) => {
  const initial = answer(reply()); const f = await fixture(page, [initial]);
  const sent: Record<string, string>[] = []; let release!: () => void; const receipt = new Promise<void>(resolve => { release = resolve; });
  await page.route(`**/api/sessions/${f.thread}/turns`, async route => {
    const data = route.request().postDataJSON(); sent.push(data); await receipt;
    f.set([initial, { itemId: "accepted-user", orderKey: 101, contentVersion: 1, details: {}, item: {
      kind: "message", messageId: "accepted-user", turnId: "next", runId: "next", role: "user", text: data.message,
    } }], [{ commandId: data.request_id, turnId: "next", runId: "next", status: "completed" }]);
    await route.fulfill({ json: { commandId: data.request_id, turnId: "next" } });
  });
  await open(page);
  await page.getByRole("form", { name: "会议条件表单" }).evaluate(form => {
    (form as HTMLFormElement).requestSubmit(); (form as HTMLFormElement).requestSubmit();
  });
  await expect.poll(() => sent.length).toBe(1);
  expect(sent[0]!.ui_version).toBe("chat-ui-v1");
  expect(sent[0]!.message).toContain("2040-01-02 09:30:00"); expect(sent[0]!.message).toContain("不直接创建会议");
  release();
  await expect(page.getByRole("button", { name: "查询可用时间与会议室" })).toBeDisabled();
  await page.reload(); await expect(page.getByRole("button", { name: "查询可用时间与会议室" })).toBeDisabled();
  expect(sent.length).toBe(1);
});

test("回执丢失并刷新后，重试原请求不换编号或正文", async ({ page }) => {
  const f = await fixture(page, [answer(reply())]); const sent: Record<string, string>[] = [];
  await page.route(`**/api/sessions/${f.thread}/turns`, async route => {
    const data = route.request().postDataJSON(); sent.push(data);
    if (sent.length === 1) await route.abort("failed");
    else await route.fulfill({ json: { commandId: data.request_id, turnId: "next" } });
  });
  await open(page); await page.getByRole("button", { name: "查询可用时间与会议室" }).click();
  await expect(page.getByRole("button", { name: "重试同一请求", exact: true })).toBeVisible();
  await page.reload();
  await page.getByRole("button", { name: "重试同一请求", exact: true }).click();
  await expect.poll(() => sent.length).toBe(2); expect(sent[0]).toEqual(sent[1]);
  await expect(page.getByRole("button", { name: "查询可用时间与会议室" })).toBeDisabled();
});

test("业务错误不能显示为成功，错误源引用不显示其他轮次结果，未知组件降级", async ({ page }) => {
  const bad: ViewItem = { ...rooms, item: { ...rooms.item, result: { tool: "room.search", result: { status: "INVALID_ARGUMENT", message: "会议时间无效", rooms: [] } } } as typeof rooms.item };
  const body = reply('root = MeetingResult("rooms")') + '\n\n```openui-lang\nroot = MeetingResult("invented")\n```\n\n```openui-lang\nroot = UnknownComponent()\n```';
  await fixture(page, [bad, answer(body)]); await page.goto("/");
  await expect(page.getByRole("alert").filter({ hasText: "INVALID_ARGUMENT" })).toBeVisible();
  await expect(page.getByText("原始结果暂不可读", { exact: false })).toBeVisible();
  await expect(page.getByText("交互界面格式未完成或不受支持", { exact: false })).toBeVisible();
  await expect(page.getByRole("form", { name: "会议条件表单" })).toHaveCount(0);
});

test("四反引号示例保持普通代码，过程说明与历史表单不可提交", async ({ page }) => {
  const sample = "说明代码示例：\n\n````text\n```openui-lang\nroot = MeetingForm()\n```\n````";
  const older = answer(reply());
  const last = { ...answer(sample), itemId: "latest", orderKey: 102, item: { ...answer(sample).item, messageId: "latest" } } as ViewItem;
  await fixture(page, [older, last]); await page.goto("/");
  await expect(page.getByRole("form", { name: "会议条件表单" })).toHaveCount(1);
  await expect(page.getByRole("button", { name: "查询可用时间与会议室" })).toBeDisabled();
  await expect(page.getByText("root = MeetingForm()", { exact: false })).toBeVisible();
});

test("原生后端闭环：条件表单提交进入原会话并展示脚本工具的只读结果", async ({ page }) => {
  await page.route("**/cards/*/responses", route => { throw Error("旧会议表单不得关联新卡 "+route.request().method()); });
  const thread = `openui-native-${Date.now()}`;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.goto("/");
  const input = page.getByPlaceholder("向海豚提问，或按@调用技能");
  await input.fill("OpenUI会议条件验证"); await input.press("Enter");
  await expect(page.getByRole("form")).toBeVisible({ timeout: 30000 });
  await page.getByLabel(/^会议主题/).fill("原会话条件提交验证");
  await page.getByRole("button", { name: "查询可用时间与会议室" }).click();
  await expect(page.getByRole("region", { name: "工具结果" })).toContainText("脚本模型测试会议室", { timeout: 30000 });
  const response = await page.request.get(`/api/v2/threads/${thread}/view`);
  const data = await response.json();
  const users = data.page.items.filter((entry: ViewItem) => entry.item.kind === "message" && entry.item.role === "user");
  expect(users).toHaveLength(2);
  expect(users[1].item.text).toContain("原会话条件提交验证");
  expect(data.page.items.some((entry: ViewItem) => entry.item.kind === "tool-card" && entry.item.toolCallId === "openui-rooms")).toBe(true);
  const final = data.page.items.find((entry: ViewItem) => entry.item.kind === "message" && entry.item.role === "assistant" && entry.item.text.includes("ToolResult"));
  const original = await page.request.get(`/api/v2/threads/${thread}/tool-results/openui-rooms?answerId=${encodeURIComponent(final.itemId)}`);
  expect(original.ok()).toBe(true); expect((await original.json()).result.result.padding.length).toBeGreaterThan(4096);
  await page.reload();
  await expect(page.getByRole("region", { name: "工具结果" })).toContainText("脚本模型测试会议室");
});

test("H5 与桌面深色模式可填写表单，存储受限不影响登录", async ({ page }) => {
  await fixture(page, [answer(reply())]);
  await page.goto("/?view=h5");
  await expect(page.getByRole("form", { name: "会议条件表单" })).toBeVisible();
  await page.getByLabel("会议主题", { exact: true }).fill("H5草稿");
  await page.reload(); await expect(page.getByLabel("会议主题", { exact: true })).toHaveValue("项目讨论");
  await page.goto("/");
  await page.evaluate(() => {
    document.documentElement.dataset.userTheme = "dark";
    localStorage.setItem("haizhuo.user-theme", "dark");
    window.dispatchEvent(new Event("user-theme-changed"));
  });
  await expect(page.locator(".pc-chat-shell")).toHaveClass(/dark/);
  await expect(page.locator(".meeting-openui")).toHaveCSS("background-color", "rgb(35, 40, 50)");
  await page.getByLabel("会议主题", { exact: true }).scrollIntoViewIfNeeded();
  await page.screenshot({ path: "test-results/openui-meeting-dark.png", fullPage: true });
  await expect(page.getByLabel("会议主题", { exact: true })).toBeEnabled();
  // UI 草稿是可选能力，sessionStorage 配额失败不能把有效登录改成匿名。
  await page.addInitScript(() => { const original = Storage.prototype.setItem; Storage.prototype.setItem = function(key, value) {
    if (key.startsWith("session-chat.openui")) throw new DOMException("test quota", "QuotaExceededError");
    return original.call(this, key, value);
  }; });
  await page.reload(); await expect(page.getByRole("form", { name: "会议条件表单" })).toBeVisible();
});
