import { test, expect, type Page } from "@playwright/test";

async function fixture(page: Page, source: string, options: { h5?: boolean; dark?: boolean; uncertain?: boolean } = {}) {
  const thread = `receipt-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  await page.addInitScript(({ thread, dark }) => {
    sessionStorage.setItem("session-chat.active-thread", thread);
    localStorage.setItem("haizhuo.user-theme", dark ? "dark" : "light");
  }, { thread, dark: options.dark });
  let submitted = false;
  const sent: any[] = [];
  await page.route(`**/api/v2/threads/${thread}/view*`, route => submitted ? route.continue() : route.fulfill({ json: {
    page: { items: [{ itemId: "form", orderKey: 20, contentVersion: 1, details: {}, item: {
      kind: "message", role: "assistant", messageId: "form", turnId: "initial", runId: "initial",
      text: `填写测试条件。\n\n\`\`\`openui-lang\n${source}\n\`\`\``, purpose: "final", completion: "completed", partial: false,
    } }], snapshotToken: "initial", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, execSeq: 20, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
  } }));
  await page.route(`**/api/v2/threads/${thread}/events*`, route => submitted ? route.continue() : route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
  await page.route(`**/api/threads/${thread}/answers/metadata`, route => route.fulfill({ json: {} }));
  await page.route(`**/api/sessions/${thread}/turns`, async route => {
    sent.push(route.request().postDataJSON());
    if (options.uncertain && sent.length === 1) { await route.abort(); return; }
    const response = await route.fetch();
    expect(response.ok(), await response.text()).toBe(true);
    submitted = true;
    await route.fulfill({ response });
  });
  await page.goto(options.h5 ? "/?view=h5" : "/");
  return { thread, sent };
}

for (const scenario of ["会议", "采购"]) test(`${scenario}表单提交使用通用摘要且真实刷新恢复原始值`, async ({ page }, info) => {
  const label = scenario === "会议" ? "会议时长" : "配送方式";
  const choice = scenario === "会议" ? "30 分钟" : "自取";
  const countLabel = scenario === "会议" ? "参会人数" : "采购数量";
  const h5 = scenario === "采购";
  if (h5) await page.setViewportSize({ width: 390, height: 844 });
  const f = await fixture(page, `root=Form("criteria",buttons,[choice,count])\nchoice=FormControl("${label}",Select("selection",[SelectItem("30","${choice}")],"请选择"))\ncount=FormControl("${countLabel}",Input("quantity","请输入数量","number",{required:true}))\nbuttons=Buttons([Button("整理条件",Action([@ToAssistant("普通表单提交：仅汇总测试条件")]))])`, { h5, dark: !h5 });
  await page.getByRole("combobox").click();
  await page.getByRole("option", { name: choice, exact: true }).click();
  await page.getByRole("spinbutton").fill("5");
  await page.getByRole("button", { name: "整理条件", exact: true }).click();
  const receipt = page.getByRole("region", { name: "表单提交内容" });
  await expect(receipt).toBeVisible(); await expect(receipt).toContainText(choice); await expect(receipt).toContainText(countLabel);
  await expect(receipt.locator("pre")).toBeHidden();
  await expect.poll(() => f.sent.length).toBe(1);
  expect(JSON.parse(f.sent[0].message.split("\n\n")[1]).form).toEqual({ selection: "30", quantity: "5" });
  expect(f.sent[0].ui_submission.fields.map((field: any) => field.label)).toEqual([label, countLabel]);
  // 确认显示来自服务端日志投影，而非仅有乐观气泡。
  await expect(page.getByRole("textbox", { name: "消息", exact: true })).toBeEnabled({ timeout: 15000 });
  await page.reload();
  await expect(receipt).toContainText(choice); await expect(receipt).toContainText("5");
  await expect(receipt.locator("pre")).toBeHidden();
  const rect = await receipt.boundingBox(); expect(rect!.width).toBeLessThanOrEqual(page.viewportSize()!.width);
  await info.attach("submission-summary", { body: await page.screenshot(), contentType: "image/png" });
  await receipt.getByText("查看原始提交内容", { exact: true }).click();
  await expect(receipt.locator("pre")).toContainText('"quantity": "5"');
  await expect(receipt.locator("pre")).toContainText('"selection": "30"');
});

test("网络不确定重试保持正文与展示说明，不重复生成另一份回执", async ({ page }) => {
  const f = await fixture(page, 'root=Form("ticket",buttons,[field])\nfield=FormControl("检索词",Input("keyword","检索词","text",{required:true}))\nbuttons=Buttons([Button("提交条件",Action([@ToAssistant("普通表单提交：只汇总检索词")]))])', { uncertain: true });
  await page.getByRole("textbox", { name: /检索词/ }).fill("本地测试");
  await page.getByRole("button", { name: "提交条件", exact: true }).click();
  await expect(page.getByRole("region", { name: "表单提交内容" })).toContainText("本地测试");
  await page.getByRole("button", { name: "重试同一请求", exact: true }).click();
  await expect.poll(() => f.sent.length).toBe(2); expect(f.sent[1]).toEqual(f.sent[0]);
  await expect(page.getByRole("textbox", { name: "消息", exact: true })).toBeEnabled({ timeout: 15000 });
  await page.reload();
  await expect(page.getByRole("region", { name: "表单提交内容" })).toHaveCount(1);
});

test("用户手工粘贴JSON保持普通消息，损坏回执不隐藏原文", async ({ page }) => {
  const thread = `manual-${Date.now()}`;
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  const text = '这是普通JSON消息\n\n{"form":{"password":"manual-only"}}';
  await page.route(`**/api/v2/threads/${thread}/view*`, route => route.fulfill({ json: {
    page: { items: [{ itemId: "user", orderKey: 1, contentVersion: 1, details: {}, item: {
      kind: "message", messageId: "user", turnId: "user", runId: "", role: "user", text, partial: false,
      uiSubmission: { format: 99, action: "不应该显示", fields: [] },
    } }], snapshotToken: "s", nextCursor: null, hasMore: false, eventCursor: "0" },
    status: { syncState: "ready", activeRun: null, execSeq: 1, inboxSeq: 0, revision: 1, pendingCount: 0, commands: [] },
  } }));
  await page.route(`**/api/v2/threads/${thread}/events*`, route => route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" }));
  await page.goto("/");
  await expect(page.getByRole("region", { name: "表单提交内容" })).toHaveCount(0);
  await expect(page.getByText(text, { exact: true })).toBeVisible();
});
