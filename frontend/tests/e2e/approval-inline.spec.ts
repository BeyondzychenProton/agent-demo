import { test, expect } from "@playwright/test";
import { presentation } from "./approval-fixture";

test("审批位于输入框上方，可收起与定位，回执不冒充预约成功", async ({ page }) => {
  const thread = "approval-inline-test";
  let completed = false;
  let received = false;
  let release!: () => void;
  const blocked = new Promise<void>(resolve => { release = resolve; });
  const card = () => ({ itemId: "approval", orderKey: 2, contentVersion: completed ? 3 : received ? 2 : 1, details: {}, item: {
    kind: "tool-card", toolCallId: "reserve", turnId: "turn", runId: "run", name: "room_reserve", displayTitle: "room_reserve",
    status: completed ? "completed" : "suspended", arguments: { meetingTheme: "布局验收", roomId: 12 },
    hitl: { requestId: "reserve", askPrompt: "请确认是否执行：room_reserve", canRespond: !received,
      interactionStatus: received ? "approved" : "pending", outcomeLabel: completed ? "预约已创建，待核验" : null,
      presentation: presentation({ "会议主题": "布局验收", "会议室": "蒲公英会议室（1801）", "时间": "2026-12-08 10:00–11:00 · 60 分钟（北京时间）", "参会人": "测试用户（1 人）" }, "booking"), payload: { approvalSummary: {
        "会议主题": "布局验收", "会议室": "蒲公英会议室（1801）", "开始时间": "2026-12-08 10:00（北京时间）",
        "结束时间": "2026-12-08 11:00", "时长": "60 分钟", "参会人": "测试用户（1 人）", "备注": "无",
      } } },
  } });
  const status = () => ({ syncState: "ready", pendingCount: received ? 0 : 1, activeRun: received && !completed ? "run" : null,
    busy: !completed, revision: completed ? 3 : received ? 2 : 1, inboxSeq: received ? 1 : 0 });
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
  await page.route("**/api/auth/me", r => r.fulfill({ json: { userId: 6, name: "测试用户", admin: true } }));
  await page.route("**/api/**", route => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/auth/me") return route.fulfill({ json: { userId: 6, name: "测试用户", admin: true } });
    if (path.endsWith("/view")) return route.fulfill({ json: { page: { items: [card()], eventCursor: "0", hasMore: false }, status: status() } });
    if (path.endsWith("/interactions")) return route.fulfill({ json: { items: received ? [] : [card()] } });
    if (path.endsWith("/events")) return route.fulfill({ contentType: "text/event-stream", body: `event: item\ndata: ${JSON.stringify({ cursor: "1", item: card() })}\n\n` });
    if (path.endsWith("/answer")) return (async () => { received = true; await blocked; return route.fulfill({ json: { status: "queued" } }); })();
    return route.fulfill({ json: { items: [], threads: [], skills: [] } });
  });
  await page.goto("/");
  const approval = page.getByRole("region", { name: "审批", exact: true });
  await expect(approval.getByText("布局验收", { exact: true })).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(approval.getByText("备注", { exact: true })).toHaveCount(0);
  await expect(page.getByLabel("审批说明")).toHaveCount(0);
  await expect(approval.getByRole("button", { name: "核对当前状态" })).toBeHidden();
  await expect(approval.getByText("查看执行详情", { exact: true })).toHaveCount(0);
  await expect(approval.locator("pre")).toHaveCount(0);
  const input = page.getByRole("textbox", { name: "消息", exact: true });
  const a = await approval.boundingBox(), b = await input.boundingBox();
  expect(a!.y + a!.height).toBeLessThanOrEqual(b!.y);
  await approval.getByRole("button", { name: "收起审批卡片" }).click();
  await expect(approval.getByRole("button", { name: "确认预约", exact: true })).toBeHidden();
  await page.getByRole("button", { name: "等待你的操作", exact: true }).click();
  await page.getByRole("button", { name: /等待你确认.*room_reserve/ }).click();
  await expect(approval.getByRole("button", { name: "确认预约", exact: true })).toBeVisible();
  await approval.getByRole("button", { name: "确认预约", exact: true }).click();
  await expect(approval.getByRole("button", { name: "处理中…" })).toBeDisabled();
  release();
  await expect(approval).toHaveAttribute("data-state", "working");
  await expect(approval).not.toContainText("答复已接收");
  await expect(approval.getByRole("button", { name: "核对当前状态" })).toHaveCount(0);
  await expect(approval).not.toContainText("预约已创建，待核验");
  completed = true;

  await expect(approval).toContainText("预约已创建，待核验");
  await expect(approval.getByRole("button", { name: "收起审批结果" })).toBeVisible();
  await expect(approval).toHaveCount(0, { timeout: 6500 });
});

for (const scenario of ["确认取消", "保留预约", "资料缺失"] as const) {
  test(`取消审批：${scenario}明确展示目标并保持执行决定`, async ({ page }) => {
    const thread = `cancel-summary-${scenario}`;
    const incomplete = scenario === "资料缺失";
    let submitted: { decision: string; action: string } | undefined;
    const item = { itemId: "cancel", contentVersion: 1, orderKey: 2, details: {}, item: {
      kind: "tool-card", toolCallId: "cancel", turnId: "turn", runId: "run", name: "meeting_cancel", displayTitle: "meeting_cancel", status: "suspended",
      hitl: { requestId: "cancel", canRespond: true, askPrompt: "确认取消", presentation: presentation(incomplete ? { "预约编号": "377" } : { "会议主题": "待取消的设计评审", "会议室": "蒲公英会议室", "时间": "2026-12-08 10:00–11:00 · 60 分钟（北京时间）", "参会人": "测试用户（1 人）", "预约编号": "377" }, "cancel", incomplete), payload: { approvalSummaryIncomplete: incomplete,
        approvalSummary: incomplete ? { "预约编号": "377" } : { "会议主题": "待取消的设计评审", "会议室": "蒲公英会议室",
          "开始时间": "2026-12-08 10:00:00（北京时间）", "结束时间": "2026-12-08 11:00:00", "时长": "60 分钟", "参会人": "测试用户（1 人）", "预约编号": "377" } } },
    } };
    await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread", id), thread);
    await page.route("**/api/**", route => {
      const path = new URL(route.request().url()).pathname;
      if (path === "/api/auth/me") return route.fulfill({ json: { userId: 6, name: "测试用户" } });
      if (path.endsWith("/view")) return route.fulfill({ json: { page: { items: [item], hasMore: false, eventCursor: "0" }, status: { syncState: "ready", pendingCount: 1, revision: 1 } } });
      if (path.endsWith("/interactions")) return route.fulfill({ json: { items: [item] } });
      if (path.endsWith("/events")) return route.fulfill({ contentType: "text/event-stream", body: ": connected\n\n" });
      if (path.endsWith("/answer")) { submitted = route.request().postDataJSON(); return route.fulfill({ json: { status: "queued" } }); }
      return route.fulfill({ json: { items: [], threads: [], skills: [] } });
    });
    await page.goto("/");
    const card = page.getByRole("region", { name: "审批", exact: true });
    await expect(card.getByText("377", { exact: true })).toHaveCount(0);
    await expect(card).not.toContainText("预约编号");
    const confirm = card.getByRole("button", { name: "确认取消预约", exact: true });
    if (incomplete) {
      await expect(confirm).toBeDisabled();
      await expect(card).toContainText("尚未获取这场会议的完整详情");
      await card.getByRole("button", { name: "补齐会议详情" }).click();
      await card.getByRole("textbox", { name: "修改要求" }).fill("请重新查询会议详情");
      await card.getByRole("button", { name: "提交修改" }).click();
      await expect.poll(() => submitted?.decision).toBe("reject");
      expect(submitted?.action).toBe("modify");
    } else {
      await expect(card).toContainText("待取消的设计评审");
      await expect(card).toContainText("蒲公英会议室");
      await expect(card).toContainText("2026-12-08 10:00–11:00");
      await expect(card).toContainText("测试用户（1 人）");
      await expect(card).toContainText("确认后将释放该会议室时段");
      await card.getByRole("button", { name: scenario === "保留预约" ? "保留预约" : "确认取消预约", exact: true }).click();
      await expect.poll(() => submitted?.decision).toBe(scenario === "保留预约" ? "reject" : "approve");
      expect(submitted).not.toHaveProperty("meetingId");
    }
    const submittedAt = Date.now();
    await expect(card).toBeHidden({ timeout: 6500 });
    expect(Date.now() - submittedAt).toBeGreaterThanOrEqual(4500);
  });
}
