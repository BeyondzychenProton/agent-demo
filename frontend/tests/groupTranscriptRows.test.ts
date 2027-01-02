import { test } from "node:test";
import assert from "node:assert/strict";
import { groupTranscriptRows, transcriptRows } from "../src/components/chat/groupTranscriptRows.ts";
import type { ProjectionStatus, ViewItem } from "../src/readmodel/threadStore.ts";
import type { ChatItem } from "../src/types/chat.ts";

function item(chat: ChatItem, orderKey: number): ViewItem {
  const itemId = chat.kind === "message" ? chat.messageId : chat.toolCallId;
  return { itemId, orderKey, contentVersion: 1, item: chat, details: {} };
}

test("发送、排队和运行分别提示，待确认、失败和历史消息不占位", () => {
  const user = item({ kind: "message", messageId: "u", turnId: "t", runId: "r", role: "user", text: "查询" }, 1);
  const idle: ProjectionStatus = { activeRun: null, pendingCount: 0, syncState: "ready", execSeq: 1, inboxSeq: 1, revision: 1 };
  const active = { ...idle, activeRun: "r" };
  const title = (entry: ViewItem, status: ProjectionStatus) => {
    const row = transcriptRows([entry], status)[1];
    return row?.kind === "pending" ? row.title : undefined;
  };
  assert.equal(title({ ...user, localPhase: "sending" }, idle), "正在发送");
  assert.equal(title(user, { ...idle, commands: [{ commandId: "c", turnId: "t", runId: null, status: "queued" }] }), "正在准备回复");
  assert.equal(title(user, active), "正在思考");
  assert.equal(transcriptRows([user], active, false).length, 1);
  assert.equal(title(user, { ...active, pendingCount: 1 }), undefined);
  assert.equal(title(user, { ...active, activeRun: "other" }), undefined);
  assert.equal(title(user, idle), undefined);
  assert.equal(title({ ...user, localPhase: "uncertain" }, idle), undefined);
  assert.equal(title({ ...user, localPhase: "rejected" }, idle), undefined);
  assert.equal(title(user, { ...active, commands: [{ commandId: "c", turnId: "t", runId: "r", status: "failed" }] }), undefined);
});

test("过渡句被过滤时保持思考提示，有真实过程后只显示一个可展开的进度", () => {
  const status = { activeRun: "r", pendingCount: 0, syncState: "ready", execSeq: 1, inboxSeq: 1, revision: 1 };
  const placeholder = item({ kind: "message", messageId: "a", turnId: "t", runId: "r", role: "assistant", text: "正在等待回复" }, 1);
  assert.equal(transcriptRows([placeholder], status)[1]?.kind, "pending");
  const tool = item({ kind: "tool-card", toolCallId: "c", turnId: "t", runId: "r", name: "lookup", displayTitle: "查询", status: "running", progress: "已核对 2 场会议", arguments: { query: "会议" } }, 2);
  const rows = transcriptRows([placeholder, tool], status);
  assert.deepEqual(rows.map(row => row.kind), ["item", "process"]);
  assert.equal(rows[1].kind, "process");
  assert.equal(rows[1].title, "正在调用工具 · 已核对 2 场会议");
});

test("tool preamble belongs to the process and only the final answer stays standalone", () => {
  const items = [
    item({ kind: "message", messageId: "u1", turnId: "t1", runId: "r1", role: "user", text: "帮我预约会议" }, 1),
    item({ kind: "message", messageId: "preamble", turnId: "t1", runId: "r1", role: "assistant", purpose: "commentary", completion: "completed", text: "我先看下预约流程和当前时间。" }, 2),
    item({ kind: "tool-card", toolCallId: "c1", turnId: "t1", runId: "r1", name: "get_current_time", displayTitle: "查询时间", status: "completed" }, 3),
    item({ kind: "message", messageId: "final", turnId: "t1", runId: "r1", role: "assistant", purpose: "final", completion: "completed", text: "查到参会人了，请补充会议时长。" }, 4),
  ];
  const rows = groupTranscriptRows(items, null);
  assert.deepEqual(rows.map(row => row.kind), ["item", "process", "item"]);
  const process = rows[1];
  assert.equal(process?.kind, "process");
  if (process?.kind !== "process") throw new Error("expected process");
  assert.deepEqual(process.members.map(member => member.itemId), ["preamble", "c1"]);
  assert.deepEqual(rows.flatMap(row => row.kind === "item" && row.entry.item.kind === "message" && row.entry.item.role === "assistant" ? [row.entry.item.messageId] : []), ["final"]);
});

test("narration between tools stays in one process across continuation runs", () => {
  const items = [
    item({ kind: "message", messageId: "reason", turnId: "t1", runId: "r1", role: "reasoning", text: "思考" }, 1),
    item({ kind: "message", messageId: "before", turnId: "t1", runId: "r1", role: "assistant", purpose: "commentary", text: "先查时间" }, 2),
    item({ kind: "tool-card", toolCallId: "c1", turnId: "t1", runId: "r1", name: "time", displayTitle: "时间", status: "completed" }, 3),
    item({ kind: "message", messageId: "between", turnId: "t1", runId: "r2", role: "assistant", purpose: "commentary", text: "再查参会人" }, 4),
    item({ kind: "tool-card", toolCallId: "c2", turnId: "t1", runId: "r2", name: "people", displayTitle: "参会人", status: "running" }, 5),
    item({ kind: "message", messageId: "final", turnId: "t1", runId: "r2", role: "assistant", text: "请补充时长", partial: true }, 6),
  ];
  const rows = groupTranscriptRows(items, "r2");
  assert.equal(rows.length, 2);
  const process = rows[0];
  if (process?.kind !== "process") throw new Error("expected process");
  assert.deepEqual(process.members.map(member => member.itemId), ["reason", "before", "c1", "between", "c2"]);
  assert.equal(process.closed, false);
  assert.equal(rows[1]?.kind, "item");
});

test("plain answers and earlier turns do not become narration for later tools", () => {
  const answer = item({ kind: "message", messageId: "a1", turnId: "t1", runId: "r1", role: "assistant", text: "你好" }, 1);
  const user = item({ kind: "message", messageId: "u2", turnId: "t2", runId: "r2", role: "user", text: "帮我查询" }, 2);
  const tool = item({ kind: "tool-card", toolCallId: "c2", turnId: "t2", runId: "r2", name: "lookup", displayTitle: "查询", status: "completed" }, 3);
  assert.deepEqual(groupTranscriptRows([answer], null), [{ kind: "item", entry: answer }]);
  const rows = groupTranscriptRows([answer, user, tool], null);
  assert.deepEqual(rows.slice(0, 2), [{ kind: "item", entry: answer }, { kind: "item", entry: user }]);
  // An explicit user boundary also protects a final answer if a turn identifier is reused.
  const sameTurn = { ...user, item: { ...user.item, turnId: "t1" } };
  assert.equal(groupTranscriptRows([answer, sameTurn, { ...tool, item: { ...tool.item, turnId: "t1" } }], null)[0]?.kind, "item");
});

test("server commentary stays grouped even when the next tool is outside the loaded page", () => {
  const preamble = item({ kind: "message", messageId: "p", turnId: "t1", runId: "r1", role: "assistant", purpose: "commentary", completion: "completed", text: "我先查询。", partial: false }, 1);
  const tool = item({ kind: "tool-card", toolCallId: "c1", turnId: "t1", runId: "r1", name: "lookup", displayTitle: "查询", status: "running" }, 2);
  assert.equal(groupTranscriptRows([preamble], "r1")[0]?.kind, "process");
  const rows = groupTranscriptRows([preamble, tool], "r1");
  assert.equal(rows.length, 1);
  const process = rows[0];
  if (process?.kind !== "process") throw new Error("expected process");
  assert.equal(process.closed, false);
  assert.deepEqual(process.members, [preamble, tool]);
});

test("explicit final and unknown messages are not reclassified by a following tool", () => {
  for (const purpose of ["final", "unconfirmed", undefined] as const) {
    const answer = item({ kind: "message", messageId: "a", turnId: "t", runId: "r", role: "assistant", purpose, completion: "completed", text: "内容" }, 1);
    const tool = item({ kind: "tool-card", toolCallId: "c", turnId: "t", runId: "r", name: "lookup", displayTitle: "查询", status: "completed" }, 2);
    assert.deepEqual(groupTranscriptRows([answer, tool], null)[0], { kind: "item", entry: answer });
  }
});

test("wraps live process members under an open process group", () => {
  const items = [
    item({ kind: "message", messageId: "u1", turnId: "t1", runId: "r1", role: "user", text: "hi" }, 1),
    item({
      kind: "message",
      messageId: "th1",
      turnId: "t1",
      runId: "r1",
      role: "reasoning",
      text: "Let me first consider: Langfuse.",
      partial: true,
    }, 2),
    item({
      kind: "tool-card",
      toolCallId: "c1",
      turnId: "t1",
      runId: "r1",
      name: "web_search",
      displayTitle: "search",
      status: "running",
      arguments: { query: "Langfuse license MIT" },
    }, 3),
  ];
  const rows = groupTranscriptRows(items, "r1");
  assert.equal(rows.length, 2);
  assert.equal(rows[0]?.kind, "item");
  assert.equal(rows[1]?.kind, "process");
  if (rows[1]?.kind !== "process") throw new Error("expected process");
  assert.equal(rows[1].closed, false);
  assert.equal(rows[1].members.length, 2);
  assert.match(rows[1].title, /正在搜索网页/);
  assert.match(rows[1].title, /Langfuse license MIT/);
});

test("工具返回后显示整理进度，正文流式生成期间仍未完成", () => {
  const tool = item({ kind: "tool-card", toolCallId: "c", turnId: "t", runId: "r", name: "lookup", displayTitle: "查询", status: "completed" }, 1);
  const answer = item({ kind: "message", messageId: "a", turnId: "t", runId: "r", role: "assistant", partial: true, text: "已找到两条记录" }, 2);
  const waiting = groupTranscriptRows([tool], "r")[0];
  assert.equal(waiting.kind, "process");
  assert.equal(waiting.title, "正在整理回复");
  const streaming = groupTranscriptRows([tool, answer], "r")[0];
  assert.equal(streaming.kind, "process");
  assert.equal(streaming.closed, false);
  assert.equal(streaming.title, "正在生成回答");
  const rag = item({ kind: "tool-card", toolCallId: "kb", turnId: "t", runId: "r", name: "ragflow_retrieval", displayTitle: "检索", status: "running" }, 1);
  const live = groupTranscriptRows([rag], "r")[0];
  assert.equal(live.kind, "process");
  assert.equal(live.title, "正在检索知识库");
});

test("collapses closed process members under turn process", () => {
  const items = [
    item({ kind: "message", messageId: "u1", turnId: "t1", runId: "r1", role: "user", text: "hi" }, 1),
    item({ kind: "message", messageId: "th1", turnId: "t1", runId: "r1", role: "reasoning", text: "..." }, 2),
    item({
      kind: "tool-card",
      toolCallId: "c1",
      turnId: "t1",
      runId: "r1",
      name: "web_fetch",
      displayTitle: "fetch",
      status: "completed",
      startedAt: "2026-01-01T00:00:00.000Z",
      endedAt: "2026-01-01T00:16:19.000Z",
    }, 3),
    item({
      kind: "tool-card",
      toolCallId: "c2",
      turnId: "t1",
      runId: "r1",
      name: "lookup_order",
      displayTitle: "order",
      status: "completed",
      startedAt: "2026-01-01T00:00:10.000Z",
      endedAt: "2026-01-01T00:16:19.000Z",
    }, 4),
    item({
      kind: "tool-card",
      toolCallId: "c3",
      turnId: "t1",
      runId: "r1",
      name: "bash",
      displayTitle: "bash",
      status: "completed",
      startedAt: "2026-01-01T00:01:00.000Z",
      endedAt: "2026-01-01T00:16:19.000Z",
    }, 5),
    item({ kind: "message", messageId: "a1", turnId: "t1", runId: "r1", role: "assistant", text: "done", turnDurationMs: 1005000 }, 6),
  ];
  const rows = groupTranscriptRows(items, null);
  assert.equal(rows.length, 3);
  assert.equal(rows[0]?.kind, "item");
  assert.equal(rows[1]?.kind, "process");
  if (rows[1]?.kind !== "process") throw new Error("expected process");
  assert.equal(rows[1].members.length, 4);
  assert.equal(rows[1].closed, true);
  assert.equal(rows[1].durationMs, 1005000);
  const legacy = groupTranscriptRows(items.slice(0, -1), null)[1];
  assert.equal(legacy.kind, "process");
  assert.equal(legacy.durationMs, undefined);
  assert.match(rows[1].title, /已访问网页/);
  assert.equal(rows[2]?.kind, "item");
});

test("同轮补充保留在两个过程之间，两个相同正文分别显示", () => {
  const row = (id:string, role:"user"|"reasoning", n:number) => item({
    kind:"message", messageId:id, turnId:"A", runId:"r", role, text:"same" },n);
  const rows = groupTranscriptRows([row("p","reasoning",1), row("B","user",2),
    row("D","user",3),row("q","reasoning",4)], "r");
  assert.deepEqual(rows.map(r=>r.kind==="item"?r.entry.itemId:r.kind),["process","B","D","process"]);
  assert.ok(rows[0]?.kind==="process" && rows[0].closed);
});

test("同轮补充前的完整回复直接显示，工具前言仍折叠，过期审批原因外显", () => {
  const reply = item({kind:"message",messageId:"a",turnId:"t",runId:"r",role:"assistant",
    purpose:"commentary",completion:"completed",text:"已选定 A3"},1);
  const supplement = item({kind:"message",messageId:"u",turnId:"t",runId:"r",role:"user",text:"再补充"},2);
  const expired = item({kind:"tool-card",toolCallId:"c",turnId:"t",runId:"r",name:"query",displayTitle:"查询",
    status:"interrupted",hitl:{interactionStatus:"expired",requestId:"q",askPrompt:"查询",decision:"rejected"}},3);
  assert.deepEqual(groupTranscriptRows([reply,supplement],null).map(r=>r.kind),["item","item"]);
  assert.deepEqual(groupTranscriptRows([reply,expired],null).map(r=>r.kind),["process","item"]);
});
