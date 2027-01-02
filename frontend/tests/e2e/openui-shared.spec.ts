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
async function fixture(page: Page, initial: ViewItem[],queued=false) {
  const thread = `shared-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  let items = initial;
  const sent: Record<string, unknown>[] = [];
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items, snapshotToken: "snapshot", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [],
      ...(queued?{inputQueue:{interactionRevision:2,queuedCount:0,pending:false,protocolVersion:2}}:{}) },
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
  await subject.fill("通用会议草稿"); await page.reload(); await expect(subject).toHaveValue("受控讨论");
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
  await page.evaluate(() => {
    for (const key of Object.keys(sessionStorage).filter(k => k.startsWith("session-chat.openui."))) {
      const record = JSON.parse(sessionStorage.getItem(key)!);
      sessionStorage.setItem(key, JSON.stringify({ ...record, format: 2, state: { conditions: { subject: { value: "SynthPass_7z!" } } } }));
    }
  });
  await page.reload();
  await expect(page.getByRole("button", { name: "查询可用时间与会议室" })).toBeDisabled();
  expect(await page.evaluate(() => Object.keys(sessionStorage).filter(k => k.startsWith("session-chat.openui.")).map(k => sessionStorage.getItem(k)).join(""))).not.toContain("SynthPass_7z!");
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
  await input.fill("H5 工单草稿"); await page.reload(); await expect(input).toHaveValue("");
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

for (const channel of ["pc", "h5"]) {
  test(`真实ReadModel投影与4KiB展示统计 ${channel}`, async ({ page }) => {
    const samples = JSON.parse(readFileSync(new URL("../../../ag-ui/target/openui-projection.json", import.meta.url), "utf8")) as { scenario: string; bytes: number; entry: ViewItem }[];
    const report: object[] = [];
    for (const sample of samples) {
      let reads = 0;
      const f = await fixture(page, [sample.entry]);
      await page.route(`**/api/v2/threads/${f.thread}/tool-results/*`, route => {
        reads++; return route.fulfill({ json: { sourceItemId: "fixture", toolCallId: "fixture-call", turnId: "turn", name: "ticket_search", status: "completed", result: { items: [{ name: "真实投影测试工单" }] } } });
      });
      await page.goto(channel === "h5" ? "/?view=h5" : "/");
      if (sample.entry.details.text) {
        await expect(page.locator("[data-openui-block]")).toHaveCount(0);
        expect(reads).toBe(0);
      } else {
        await expect(page.locator("[data-openui-block]")).toBeVisible();
        await expect(page.locator("[data-openui-block] [role=alert]")).toHaveCount(0);
      }
      report.push({ scenario: sample.scenario, channel, skill: "none", bytes: sample.bytes, legal: true, truncated: !!sample.entry.details.text, displayed: !sample.entry.details.text });
    }
    await test.info().attach("4KiB-projection", { body: JSON.stringify(report, null, 2), contentType: "application/json" });
    console.log("OPENUI_DISPLAY_REPORT", JSON.stringify(report));
  });
}
for (const purpose of ["commentary", "unconfirmed"]) {
  test(`非最终回答不读取本地或远程结果 ${purpose}`, async ({ page }) => {
    const a = answer('root = ToolResult("private-call")');
    if (a.item.kind === "message") a.item.purpose = purpose as "commentary" | "unconfirmed";
    const f = await fixture(page, [a]); let reads = 0;
    await page.route(`**/api/v2/threads/${f.thread}/tool-results/*`, route => { reads++; return route.fulfill({ status: 410 }); });
    await page.goto("/"); await expect(page.getByPlaceholder("向海豚提问，或按@调用技能")).toBeVisible();
    await expect(page.locator("[data-openui-block]")).toHaveCount(0);
    await expect(page.locator("[data-tool-call-id]")).toHaveCount(0); expect(reads).toBe(0);
  });
}

test("原文截断但完整变体可只读显示，复制所选版本移除活动DSL", async ({ page }) => {
  const row = answer('root = TextContent("原始预览不可执行")');
  row.details.text = { bytes: 5000, encoding: "text" };
  const f = await fixture(page, [row]);
  await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
  await page.route(`**/api/threads/${f.thread}/answers/metadata`, route => route.fulfill({ json: {
    answer: { messageId: "answer", contentHash: "hash", canRegenerate: false, versions: [{ id: "variant", status: "COMPLETED" }], feedback: {} }
  } }));
  await page.route(`**/api/threads/${f.thread}/answers/answer/variants/variant`, route => route.fulfill({ json: {
    id: "variant", status: "COMPLETED", text: wrap('root = TextContent("完整变体只读")')
  } }));
  await page.goto("/"); await expect(page.locator("[data-openui-block]")).toHaveCount(0);
  await page.getByRole("button", { name: "下一个回答版本" }).click();
  await expect(page.getByText("完整变体只读", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "复制回答" }).click();
  const copied = await page.evaluate(() => navigator.clipboard.readText());
  expect(copied).toContain("仅在原会话中查看"); expect(copied).not.toContain("TextContent");
});

test("安全子集拒绝危险程序和外发资源，粘贴在setter前受限", async ({ page }) => {
  const dangerous = 'root=TextContent("safe")\na="x"\nb=a+a\nc=b+b';
  const f = await fixture(page, [answer(dangerous)]);
  const external: string[] = [];
  page.on("request", request => { if (!new URL(request.url()).hostname.match(/^(127\.0\.0\.1|localhost)$/)) external.push(request.url()); });
  await page.goto("/"); await expect(page.getByRole("alert").filter({ hasText: "交互界面格式未完成或不受支持" })).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  const baseline = new Set(external); external.length = 0;
  console.log("OPENUI_EXISTING_EXTERNAL_FONT_URLS", JSON.stringify([...baseline]));
  f.set([answer('root=Stack([Image("https://unapproved.example/test.png"), TextContent("![image](https://unapproved.example/md.png) [link](https://unapproved.example/path)")])')]);
  await page.reload(); await expect(page.getByText("该资源组件暂不支持", { exact: false })).toBeVisible();
  await expect(page.locator(".chat-openui img, .chat-openui a[href]")).toHaveCount(0); expect(external.filter(url => !baseline.has(url))).toEqual([]);
  f.set([answer(tickets)]); await page.reload();
  const input = page.getByLabel(/^工单关键词/); await input.fill("z".repeat(10000));
  expect((await input.inputValue()).length).toBeLessThanOrEqual(2000);
  await page.getByRole("button", { name: "查询工单" }).click();
  await expect.poll(() => f.sent.length).toBe(1); expect(String(f.sent[0].message).length).toBeLessThan(8000);
});
test("同源结果去重与两并发四来源预算", async ({ page }) => {
  const program = 'root=Stack([' + ["a", "a", "b", "c", "d", "e"].map(id => `ToolResult("${id}")`).join(",") + '])';
  const f = await fixture(page, [answer(program)]); let running = 0, max = 0; const reads: string[] = [];
  await page.route(`**/api/v2/threads/${f.thread}/tool-results/*`, async route => {
    const call = new URL(route.request().url()).pathname.split("/").pop()!; reads.push(call); max = Math.max(max, ++running);
    await new Promise(resolve => setTimeout(resolve, 150)); running--;
    await route.fulfill({ json: { sourceItemId: call, toolCallId: call, turnId: "turn", name: "query", status: "completed", result: { value: call } } });
  });
  await page.goto("/"); await expect(page.getByText("结果引用数量超限", { exact: false })).toBeVisible();
  await expect(page.getByRole("region", { name: "工具结果" })).toHaveCount(5);
  expect(reads.sort()).toEqual(["a", "b", "c", "d"]); expect(max).toBeLessThanOrEqual(2);
});
test("无可信字段契约时普通草稿与人员均不落盘", async ({ page }) => {
  await fixture(page, [answer(meeting)]); await page.goto("/");
  await page.getByLabel(/^会议主题/).fill("可持久化普通规划");
  await page.getByLabel(/^参会人姓名/).fill("敏感参会人资料");
  const stored = await page.evaluate(() => Object.keys(sessionStorage).filter(k => k.startsWith("session-chat.openui.")).map(k => sessionStorage.getItem(k)).join(""));
  expect(stored).not.toContain("可持久化普通规划"); expect(stored).not.toContain("敏感参会人资料");
  expect(stored).not.toContain("root ="); expect(stored).not.toContain("participants"); expect(stored).not.toContain("$qty");
});

for (let flags = 0; flags < 8; flags++) {
  test(`表达开关组合 ${flags} 不改变原提交链`, async ({ page }) => {
    const generation = !!(flags & 1), render = !!(flags & 2), interaction = !!(flags & 4);
    const f = await fixture(page, [answer(tickets)]); const runtime: string[] = [];
    page.on("request", r => { if (r.url().includes("/openui/OpenUIReply")) runtime.push(r.url()); });
    await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: {
      uiVersion: generation && render ? "chat-ui-v1" : undefined, generationEnabled: generation && render, generationMode: "inline",
      renderEnabled: render, interactionEnabled: interaction && render, openUrlEnabled: false, policyRevision: `test-${flags}`
    } }));
    await page.goto("/");
    if (!render) {
      await expect(page.getByText("交互或可视化内容仅在原会话中查看。", { exact: false })).toBeVisible();
      await expect(page.locator("[data-openui-block]")).toHaveCount(0); expect(runtime).toEqual([]);
    } else {
      const button = page.getByRole("button", { name: "查询工单" });
      if (!interaction) await expect(button).toBeDisabled();
      else {
        await page.getByLabel(/^工单关键词/).fill("开关验证"); await button.click();
        await expect.poll(() => f.sent.length).toBe(1);
        expect(f.sent[0].ui_version).toBe(generation ? "chat-ui-v1" : undefined); expect(f.sent[0].ui_channel).toBe("web-pc");
      }
    }
  });
}
test("协商变化后原requestId重试仍冻结第一次UI声明", async ({ page }) => {
  const f = await fixture(page, [answer(tickets)]); let enabled = true;
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: {
    uiVersion: enabled ? "chat-ui-v1" : undefined, generationEnabled: enabled, generationMode: "inline",
    renderEnabled: enabled, interactionEnabled: enabled, openUrlEnabled: false, policyRevision: enabled ? "before" : "after"
  } }));
  await page.route(`**/api/sessions/${f.thread}/turns`, async route => {
    f.sent.push(route.request().postDataJSON());
    if (f.sent.length === 1) await route.abort("failed"); else await route.fulfill({ json: { commandId: f.sent[0].request_id, turnId: "next" } });
  });
  await page.goto("/"); await page.getByLabel(/^工单关键词/).fill("第一次声明"); await page.getByRole("button", { name: "查询工单" }).click();
  await expect(page.getByRole("button", { name: "重试同一请求", exact: true })).toBeVisible();
  enabled = false; await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  await expect(page.locator("[data-openui-block]")).toHaveCount(0);
  await page.getByRole("button", { name: "重试同一请求", exact: true }).click();
  await expect.poll(() => f.sent.length).toBe(2); expect(f.sent[0]).toEqual(f.sent[1]); expect(f.sent[0].ui_channel).toBe("web-pc");
});

for (const field of ["keyword", "subject"]) test(`合法表单通用字段${field}承载口令与邮箱仍仅内存`, async ({ page }) => {
  const program = tickets.replaceAll("工单关键词", "内部访问口令").replace('Input("keyword"', `Input("${field}"`);
  await fixture(page, [answer(program)]); await page.goto("/");
  const input = page.getByLabel("内部访问口令");
  for (const value of ["SynthPass_7z!", "person@example.test"]) {
    await input.fill(value); await expect(input).toHaveValue(value);
    await expect.poll(() => page.evaluate(() => Object.keys(sessionStorage).filter(k => k.startsWith("session-chat.openui.")).map(k => sessionStorage.getItem(k)).join(""))).not.toContain(value);
  }
  await page.reload(); await expect(input).toHaveValue("");
});

const collectionForm = `root=Form("selection",buttons,[slider,chips])
slider=FormControl("采购数量",Slider("quantity","continuous",1,10,1,[5]))
chips=FormControl("采购类别",Chips("choices","multiple",[ChipItem("alpha","甲类"),ChipItem("beta","乙类")]))
buttons=Buttons([Button("提交选择",Action([@ToAssistant("继续处理选择")]))])`;

test("滑块和多选离屏重挂保留内存值，刷新回到默认值", async ({ page }) => {
  const f = await fixture(page, [answer(collectionForm)]); let render = true;
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: {
    generationEnabled: true, generationMode: "inline", renderEnabled: render,
    interactionEnabled: true, openUrlEnabled: false, uiVersion: "chat-ui-v1", policyRevision: String(render),
  } }));
  await page.goto("/");
  const slider = page.getByRole("slider");
  await expect(slider).toHaveAttribute("aria-valuenow", "5"); await slider.press("ArrowRight");
  await expect(slider).toHaveAttribute("aria-valuenow", "6");
  await page.getByRole("option", { name: "甲类", exact: true }).click();
  // Slider commits through the installed component's 200 ms debounce.
  await page.waitForTimeout(300);
  render = false; await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  await expect(page.locator("[data-openui-block]")).toHaveCount(0);
  render = true; await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  await expect(slider).toHaveAttribute("aria-valuenow", "6");
  await page.getByRole("button", { name: "提交选择", exact: true }).click();
  await expect.poll(() => f.sent.length).toBe(1);
  const submitted = JSON.parse(String(f.sent[0].message).split("\n\n")[1]!);
  expect(submitted.form.quantity).toEqual([6]); expect(submitted.form.choices).toEqual(["alpha"]);
  await page.reload(); await expect(slider).toHaveAttribute("aria-valuenow", "5");
});

test("关闭交互后非原生滑块不能通过键盘改变历史状态", async ({ page }) => {
  const f = await fixture(page, [answer(collectionForm)]); let interaction = true;
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: {
    generationEnabled: true, generationMode: "inline", renderEnabled: true,
    interactionEnabled: interaction, openUrlEnabled: false, uiVersion: "chat-ui-v1", policyRevision: String(interaction),
  } }));
  await page.goto("/"); const slider = page.getByRole("slider");
  await expect(slider).toHaveAttribute("aria-valuenow", "5");
  interaction = false; await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  await expect(page.getByRole("button", { name: "提交选择", exact: true })).toBeDisabled();
  await slider.press("ArrowRight");
  await expect(slider).toHaveAttribute("aria-valuenow", "5"); expect(f.sent).toHaveLength(0);
});

test("异常长度规则在控件挂载前安全降级", async ({ page }) => {
  const errors: string[] = []; page.on("pageerror", error => errors.push(error.message));
  const f = await fixture(page, [answer(tickets.replace("{required: true}", "{required: true, maxLength: -1}"))]);
  await page.goto("/");
  await expect(page.getByRole("alert").filter({ hasText: "交互界面格式未完成或不受支持" })).toBeVisible();
  await expect(page.getByLabel(/^工单关键词/)).toHaveCount(0);
  expect(errors).toEqual([]); expect(f.sent).toHaveLength(0);
});

test("TextArea异常长度规则也在控件挂载前降级", async ({ page }) => {
  const errors: string[] = []; page.on("pageerror", error => errors.push(error.message));
  await fixture(page, [answer('root=TextArea("notes","备注",3,{maxLength:-1})')]);
  await page.goto("/");
  await expect(page.getByRole("alert").filter({ hasText: "交互界面格式未完成或不受支持" })).toBeVisible();
  await expect(page.locator(".chat-openui textarea")).toHaveCount(0); expect(errors).toEqual([]);
});

for (const mode of ["single", "range"]) test(`日期控件${mode}内存重挂并提交本地日历日期`, async ({ page }) => {
  await page.clock.setFixedTime(new Date("2026-12-09T04:00:00Z"));
  const program = `root=Form("schedule",buttons,[day])\nday=FormControl("计划日期",DatePicker("day","${mode}",{required:true}))\nbuttons=Buttons([Button("提交日期",Action([@ToAssistant("继续计划")]))])`;
  const f = await fixture(page, [answer(program)]); let render = true;
  await page.route("**/api/chat/ui-capabilities?*", route => route.fulfill({ json: {
    generationEnabled: true, generationMode: "inline", renderEnabled: render,
    interactionEnabled: true, openUrlEnabled: false, uiVersion: "chat-ui-v1", policyRevision: String(render),
  } }));
  await page.goto("/");
  const input = page.locator(".openui-date-picker-renderer-floating-input-container");
  await page.getByRole("button", { name: "提交日期", exact: true }).click();
  await expect(page.getByText("This field is required", { exact: true })).toBeVisible();
  expect(f.sent).toHaveLength(0);
  await input.click();
  await page.getByRole("button", { name: /December 15th, 2026/ }).click();
  if (mode === "range") await page.getByRole("button", { name: /December 17th, 2026/ }).click();
  await expect(input).toContainText("15");
  await expect(page.getByText("This field is required", { exact: true })).toHaveCount(0);
  render = false; await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  await expect(page.locator("[data-openui-block]")).toHaveCount(0);
  render = true; await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  await expect(input).toContainText("15");
  await page.getByRole("button", { name: "提交日期", exact: true }).click();
  await expect.poll(() => f.sent.length).toBe(1);
  const data = JSON.parse(String(f.sent[0].message).split("\n\n")[1]!);
  expect(data.form.day).toEqual(mode === "single" ? "2026-12-15" : { from: "2026-12-15", to: "2026-12-17" });
  const stored = await page.evaluate(() => Object.keys(sessionStorage).filter(k => k.startsWith("session-chat.openui.")).map(k => sessionStorage.getItem(k)).join(""));
  expect(stored).not.toContain("2026-12-15"); expect(stored).not.toContain("schedule");
});

for (const change of ["replace", "preview"]) test(`回答${change}取消旧结果读取且不取消其他回答`, async ({ page }) => {
  const first = answer('root=ToolResult("slow-a")');
  const second: ViewItem = { ...answer('root=ToolResult("slow-b")'), itemId: "other-answer", orderKey: 21,
    item: { ...answer('root=ToolResult("slow-b")').item, messageId: "other-answer" } } as ViewItem;
  const f = await fixture(page, [first, second]);
  await page.addInitScript(() => {
    const original = window.fetch.bind(window);
    const probe = { started: [] as string[], aborted: [] as string[], finish: {} as Record<string, () => void> };
    Reflect.set(window, "openuiResultProbe", probe);
    window.fetch = (input, init) => {
      const url = typeof input === "string" ? input : input instanceof Request ? input.url : String(input);
      const call = /\/tool-results\/(slow-[ab])/.exec(url)?.[1];
      if (!call) return original(input, init);
      probe.started.push(call);
      return new Promise<Response>((resolve, reject) => {
        init?.signal?.addEventListener("abort", () => { probe.aborted.push(call); reject(new DOMException("cancelled", "AbortError")); });
        probe.finish[call] = () => resolve(new Response(JSON.stringify({ sourceItemId: call, toolCallId: call,
          turnId: "turn", name: "query", status: "completed", result: { value: "other-answer-result" } })));
      });
    };
  });
  await page.goto("/");
  await expect.poll(() => page.evaluate(() => Reflect.get(window, "openuiResultProbe").started.length)).toBe(2);
  const replacement = answer('root=TextContent("已替换回答")'); replacement.contentVersion = 3;
  if (change === "preview") replacement.details.text = { bytes: 5000, encoding: "text" };
  f.set([replacement, second]);
  await page.evaluate(async thread => { const modulePath = "/src/readmodel/threadStore.ts"; const module = await import(modulePath); await module.getThreadStore(thread).refresh(); }, f.thread);
  await expect.poll(() => page.evaluate(() => Reflect.get(window, "openuiResultProbe").aborted)).toEqual(["slow-a"]);
  await page.evaluate(() => Reflect.get(window, "openuiResultProbe").finish["slow-b"]());
  await expect(page.getByRole("region", { name: "工具结果" })).toContainText("other-answer-result");
});


test("真实失败样本修正函数前缀后计算器本地更新和重置，不发送模型请求", async ({ page }) => {
  const captured = readFileSync(new URL("../fixtures/calculator-missing-at.openui", import.meta.url), "utf8");
  const f = await fixture(page, [answer(captured)]); await page.goto("/");
  await expect(page.getByRole("alert")).toContainText("交互界面格式未完成或不受支持");
  await expect(page.getByRole("button", { name: "数量 +1", exact: true })).toHaveCount(0);
  f.set([answer(captured.replace("Round(", "@Round("))]); await page.reload();
  const total = (value: number) => page.getByText(`总价（元）：${value}`, { exact: true });
  await expect(total(100)).toBeVisible();
  await page.getByRole("button", { name: "单价 +0.5", exact: true }).click(); await expect(total(104)).toBeVisible();
  await page.getByRole("button", { name: "数量 +1", exact: true }).click(); await expect(total(117)).toBeVisible();
  await page.getByRole("button", { name: "重置", exact: true }).click(); await expect(total(100)).toBeVisible();
  expect(f.sent).toHaveLength(0);
});

// P0 版本探针，记录同名表单的实际归属，提交由 fixture 拦截。
for (const separate of [true,false]) test(`P0 对照同名表单 ${separate ? "两块" : "同块"}`, async ({ page }) => {
  const left = 'Form("same",Buttons([Button("甲一",Action([@ToAssistant("甲一")])),Button("甲二",Action([@ToAssistant("甲二")]))]),[FormControl("左",Input("value","左侧","text"))])';
  const right = 'Form("same",Buttons([Button("乙",Action([@ToAssistant("乙")]))]),[FormControl("右",Input("value","右侧","text"))])';
  const item = answer("root=Stack([left,right])\nleft="+left+"\nright="+right);
  if (separate) Object.assign(item.item, { text: wrap("root="+left)+"\n"+wrap("root="+right) });
  const f = await fixture(page, [item]);
  await page.goto("/");
  const a = page.getByPlaceholder("左侧"), b = page.getByPlaceholder("右侧");
  await a.fill("P0_LEFT"); await b.fill("P0_RIGHT");
  const before = f.sent.length;
  await page.getByRole("button", {name:"甲二"}).click();
  await expect.poll(()=>f.sent.length).toBe(before+1);
  const text = String(f.sent[before].message);
  expect(text).toContain("甲二");
  expect(text).not.toContain("P0_RIGHT");
  expect(JSON.parse(text.split("\n\n")[1]).form).toEqual({value:"P0_LEFT"});
});

test("P0 对照 Portal 选择与提交归属", async ({ page }) => {
  const f = await fixture(page, [answer('root=Form("sel",Buttons([Button("选定",Action([@ToAssistant("选定")]))]),[FormControl("时长",Select("duration",[SelectItem("30","半小时"),SelectItem("60","一小时")],"请选择"))])')]);
  await page.goto("/");
  await page.getByRole("combobox").click();
  await page.getByRole("option", { name: "一小时" }).click();
  expect(f.sent).toHaveLength(0);
  await page.getByRole("button", { name: "选定" }).click();
  await expect.poll(() => f.sent.length).toBe(1);
  expect(JSON.parse(String(f.sent[0].message).split("\n\n")[1]).form).toEqual({duration:"60"});
});

test("P5 统计周期可多次预览，外部重置不改写原值",async({page})=>{
  const program=`root=Stack([form,preview,increment,reset])
form=Form("stats",Buttons([Button("提交分析",Action([@ToAssistant("分析")]))]),[FormControl("周期",Input("period","统计周期","text"))])
$weeks=1
preview=TextContent("预览周数："+$weeks)
increment=Button("延长预览",Action([@Set($weeks,$weeks+1)]))
reset=Button("恢复默认",Action([@Reset($weeks)]))`;
  const f=await fixture(page,[answer(program)],true);
  const {createHash}=await import("node:crypto");
  const node={node:"form0",kind:"form",start:wrap(program).indexOf("```"),digest:createHash("sha256").update(program).digest("hex"),
    fields:[{name:"period",label:"周期"}],actions:[{id:"send0",label:"提交分析"}]};
  const card={messageId:"answer",cardId:"stats",sourceVersion:"v1",schema:{ui:{node}}};
  await page.route("**/cards?*",route=>route.fulfill({json:{items:[card],interactionRevision:2}}));
  let submissions=0;
  await page.route("**/cards/stats/responses",route=>{
    submissions++;
    const body=route.request().postDataJSON();
    expect(body.action_id).toBe("v1.send0");
    return route.fulfill({json:{...card,requestId:body.request_id,answer:{label:"提交分析",values:body.values}}});
  });
  await page.goto("/");
  const button=(name:string)=>page.getByRole("button",{name,exact:true});
  const period=page.getByPlaceholder("统计周期");
  await period.fill("两周");
  await button("延长预览").click();
  await period.fill("三周");
  await button("延长预览").click();
  await expect(page.getByText("预览周数：3",{exact:true})).toBeVisible();
  expect(submissions).toBe(0);
  await button("提交分析").dblclick();
  const detail=page.getByRole("region",{name:"已提交内容"});
  await expect(detail).toContainText("三周");
  await button("恢复默认").click();
  await expect(page.getByText("预览周数：1",{exact:true})).toBeVisible();
  await expect(detail).toContainText("三周");
  await expect(period).toHaveCount(0);
  expect(submissions).toBe(1);
  expect(f.sent).toHaveLength(0);
});
