import { test } from "node:test";
import assert from "node:assert/strict";
import { mergeItems, displayItems, submissionBlocked, getThreadStore, onThreadAccepted, type ViewItem, type ThreadState } from "../src/readmodel/threadStore.ts";

function item(id: string, version: number, order: number, text = id): ViewItem {
  return { itemId: id, orderKey: order, contentVersion: version, details: {},
    item: { kind: "message", messageId: id, role: "assistant", turnId: "turn", runId: "run", text } };
}
test("旧历史页不能覆盖实时版本，重复事件不重复追加", () => {
  const current = [item("m1", 4, 1, "最终正文")];
  const merged = mergeItems(current, [item("m1", 2, 1, "旧正文"), item("m1", 4, 1, "最终正文")]);
  assert.equal(merged.length, 1); assert.equal((merged[0].item as { text: string }).text, "最终正文");
});

test("本地长消息立即显示全文，权威版本到达后仅保留一条", () => {
  const state = ready();
  const text = "🙂中文".repeat(10000);
  state.submission = { requestId: "r", turnId: "turn", text, phase: "sending" };
  assert.equal((displayItems(state)[0].item as { text: string }).text, text);
  assert.equal(state.submission.text, text);
  state.items = [{ ...item("user", 1, 1), item: { kind: "message", messageId: "user", role: "user", turnId: "turn", runId: "", text } }];
  assert.equal(displayItems(state).length, 1);
});

test("超过300条后可以向下恢复回收部分，再次上翻不跳过中间页", async () => {
  const store = getThreadStore("window-restore");
  const entries = (start: number) => Array.from({ length: 50 }, (_, i) => item(String(start + i), start + i, start + i));
  const originalFetch = globalThis.fetch, originalSource = globalThis.EventSource;
  const requests: string[] = [];
  globalThis.EventSource = class { addEventListener() {} close() {} } as unknown as typeof EventSource;
  globalThis.fetch = async url => {
    const params = new URL(String(url), "http://localhost").searchParams;
    requests.push(params.toString());
    const newer = params.has("afterOrder");
    const start = newer ? Number(params.get("afterOrder")) + 1
      : Number(params.get("beforeOrder") ?? params.get("before") ?? 351) - 50;
    return Response.json({ page: { items: entries(start), hasMore: newer ? start < 301 : start > 1,
      nextCursor: !newer && start > 1 ? String(start) : null, eventCursor: "start" }, status: ready().status });
  };
  try {
    await store.reload();
    for (let i = 0; i < 6; i++) await Promise.all([store.loadMore(), store.loadMore()]);
    assert.equal(requests.length, 7);
    assert.deepEqual(store.state.items.map(i => i.orderKey), Array.from({ length: 300 }, (_, i) => i + 1));
    await store.loadMore("newer");
    assert.equal(requests.at(-1), "afterOrder=300");
    assert.deepEqual(store.state.items.map(i => i.orderKey), Array.from({ length: 300 }, (_, i) => i + 51));
    await store.loadMore();
    assert.equal(requests.at(-1), "beforeOrder=51");
    assert.equal(store.state.items[0].orderKey, 1);
  } finally {
    store.dispose(); globalThis.fetch = originalFetch; globalThis.EventSource = originalSource;
  }
});
test("补读与历史倒序输入统一按首次出现顺序排列", () => {
  const merged = mergeItems([item("m3", 3, 3)], [item("m2", 2, 2), item("m1", 1, 1)]);
  assert.deepEqual(merged.map(item => item.itemId), ["m1", "m2", "m3"]);
});

test("新输入协议在审批中分开核对多次提交，迟到回执不回退版本", () => {
  const store = getThreadStore("inputs-p1");
  store.state = ready();
  store.state.status!.pendingCount = 1;
  store.state.status!.inputQueue = {interactionRevision:0,queuedCount:0,protocolVersion:1,pending:false};
  assert.equal(submissionBlocked(store.state),true);
  const b = store.beginInput("相同正文")!, c = store.beginInput("相同正文")!;
  assert.notEqual(b.requestId,c.requestId);
  assert.equal(store.state.inputs?.length,2);
  store.finishInput(c,5,150);
  store.finishInput(b,undefined,undefined,"未知");
  const retry = store.beginInput(b.text,undefined,undefined,b.requestId)!;
  store.finishInput(b,10,160);
  assert.equal(store.state.inputs?.[0],retry);
  store.finishInput(retry,3,140);
  assert.equal(store.state.inputRevision,5);
  assert.equal(store.state.inputs?.length,0);
  store.setRewriting(true);
  assert.equal(store.beginInput("禁止发送"),undefined);
});

function ready(): ThreadState {
  return { items: [], loading: false, fetching: false, hasMore: false,
    status: { syncState: "ready", activeRun: null, execSeq: 0, inboxSeq: 0, revision: 0, pendingCount: 0, busy: false, commands: [] } };
}

test("显式技能在网络重试中不丢失，重写期间不能提交新任务", () => {
  const store = getThreadStore("unit-selected-skill"); store.state = ready();
  const selected = { name: "meeting-booking", contentHash: "hash" };
  const command = store.beginSubmission("安排会议", selected)!;
  store.uncertain(command.requestId, "网络中断");
  assert.deepEqual(store.retrySubmission()?.selectedSkill, selected);
  store.state = ready(); store.setRewriting(true);
  assert.equal(store.beginSubmission("不应提交"), undefined);
  store.setRewriting(false); assert.ok(store.beginSubmission("可以提交"));
});

test("已接收任务执行失败时仍保留消息与技能草稿供修正", async () => {
  const store = getThreadStore("unit-run-failed"); store.state = ready();
  const selected = { name: "skill", contentHash: "hash" };
  const command = store.beginSubmission("保留草稿", selected)!;
  store.accepted(command.requestId, command.requestId, "turn");
  const previousFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ page: { items: [{ ...item("real", 1, 1),
    item: { kind: "message", role: "user", messageId: "real", turnId: "turn", runId: "run", text: "保留草稿" } }] },
    status: { ...ready().status, commands: [{ commandId: command.requestId, turnId: "turn", runId: "run", status: "failed", reason: "技能已不可用" }] } }));
  try { await store.refresh(); } finally { globalThis.fetch = previousFetch; }
  assert.equal(store.state.submission?.phase, "rejected");
  assert.deepEqual(store.state.submission?.selectedSkill, selected);
  assert.equal(store.state.submission?.text, "保留草稿"); assert.equal(displayItems(store.state).length, 1);
  assert.equal(submissionBlocked(store.state), false);
});
test("已接收但尚未生成run时显示本地消息且提交锁不释放", () => {
  const store = getThreadStore("unit-submit"); store.state = ready();
  const submission = store.beginSubmission("立即回显")!;
  assert.equal(displayItems(store.state)[0].item.kind, "message");
  assert.equal(store.beginSubmission("同帧第二次"), undefined);
  store.accepted(submission.requestId, "command", "turn");
  assert.equal(submissionBlocked(store.state), true);
  store.state = { ...store.state, items: [{ ...item("real", 1, 1, "立即回显"), item: {
    kind: "message", role: "user", turnId: "turn", runId: "run", messageId: "real", text: "立即回显" } }] };
  assert.equal(displayItems(store.state).length, 1);
  assert.equal(submissionBlocked(store.state), true);
});
test("只有同一turn的权威用户消息可以替换本地气泡", () => {
  const state = ready(); state.submission = { requestId: "id", text: "相同文本", phase: "accepted", turnId: "current" };
  state.items = [{ ...item("old", 1, 1), item: { kind: "message", role: "user", text: "相同文本", messageId: "old", turnId: "other", runId: "" } }];
  assert.equal(displayItems(state).length, 2);
  state.status!.pendingCount = 1; state.submission = undefined;
  assert.equal(submissionBlocked(state), true);
});
test("命令完成并收到权威消息后解除锁，网络不明只能重试原请求", async () => {
  const store = getThreadStore("unit-complete"); store.state = ready();
  const original = store.beginSubmission("测试消息")!;
  store.uncertain(original.requestId, "网络中断");
  assert.equal(store.beginSubmission("不得新提交"), undefined);
  const retry = store.retrySubmission()!; assert.equal(retry.requestId, original.requestId);
  assert.equal(store.retrySubmission(), undefined);
  store.accepted(retry.requestId, "command", "turn");
  const previousFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ page: { items: [{ ...item("real", 3, 1),
    item: { kind: "message", messageId: "real", turnId: "turn", runId: "run", role: "user", text: "测试消息" } } ] },
    status: { ...ready().status, revision: 3, commands: [{ commandId: "command", turnId: "turn", runId: "run", status: "completed" }] } }));
  try { await store.refresh(); } finally { globalThis.fetch = previousFetch; }
  assert.equal(store.state.submission, undefined);
  assert.equal(submissionBlocked(store.state), false);
  assert.equal(displayItems(store.state).length, 1);
});

test("拒绝和网络不确定不更新目录，重试确认后只通知一次且表单不带填写值", t => {
  const store = getThreadStore("unit-sidebar"); store.state = ready();
  const updates: string[] = [];
  t.after(onThreadAccepted((id, preview, time) => updates.push(id + ":" + preview + ":" + time)));
  const rejected = store.beginSubmission("未接收")!;
  store.rejected(rejected.requestId, "未接收");
  const pending = store.beginSubmission('提交条件\n\n{"form":{"name":"示例"}}', undefined, { format: 1, fields: [] })!;
  store.uncertain(pending.requestId, "连接中断");
  assert.deepEqual(updates, []);
  const retry = store.retrySubmission()!;
  store.accepted(retry.requestId, "command", "turn", 1234);
  store.accepted(retry.requestId, "command", "turn", 5678);
  assert.deepEqual(updates, ["unit-sidebar:提交条件:1234"]);
});

test("刷新丢失HTTP回执后按requestId从服务端命令事实找回完成状态", async t => {
  const store = getThreadStore("unit-lost-receipt"); store.state = ready();
  const updates: string[] = [];
  t.after(onThreadAccepted(id => updates.push(id)));
  const submission = store.beginSubmission("刷新前的消息")!;
  store.uncertain(submission.requestId, "回执已中断");
  const previousFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ page: { items: [{ ...item("real", 4, 1),
    item: { kind: "message", messageId: "real", turnId: "actual-turn", runId: "run", role: "user", text: submission.text } }] },
    status: { ...ready().status, commands: [{ commandId: submission.requestId, turnId: "actual-turn", runId: "run", status: "completed" }] } }));
  try { await store.refresh(); } finally { globalThis.fetch = previousFetch; }
  assert.equal(store.state.submission, undefined); assert.equal(submissionBlocked(store.state), false);
  assert.deepEqual(updates, [store.thread]);
});

test("同轮同文补充按冻结消息合并，迟到的处理中状态不能复制正式项", () => {
  const state = ready();
  state.status!.inputQueue = { interactionRevision: 5, queuedCount: 0, protocolVersion: 2, pending: false };
  state.status!.commands = ["B","D"].map(id => ({ commandId:id, turnId:"turn", runId:null,
    status:"processing", messageId:"input-"+id+"-0", preview:"相同正文" }));
  state.items = [item("message:input-A-0",1,1)];
  const rows = displayItems(state);
  assert.deepEqual(rows.map(row=>row.itemId),["message:input-A-0","message:input-B-0","message:input-D-0"]);
  state.items.push({...rows[1]!,localPhase:undefined,contentVersion:2});
  assert.deepEqual(displayItems(state).map(row=>row.localPhase),[undefined,undefined,"processing"]);
});

test("审批核对 GET 晚于应用事件时保留最新命令和投影", async () => {
  const store = getThreadStore("steer-refresh");
  store.state = ready();
  const status = {...store.state.status!, execSeq:11, commands:[
    {commandId:"B",turnId:"A",runId:"r",status:"applied"}]};
  store.state.status = status;
  const original = globalThis.fetch;
  globalThis.fetch = async () => Response.json({page:{items:[]},status:{
    ...status,execSeq:10,commands:[{...status.commands[0],status:"processing"}]}});
  try {
    await store.refresh();
    assert.equal(store.state.status.commands?.[0]?.status,"applied");
  } finally { globalThis.fetch=original; store.dispose(); }
});
