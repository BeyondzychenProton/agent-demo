import { test } from "node:test";
import assert from "node:assert/strict";
import { beijingTime, emptyMeeting, meetingMessage, meetingResult } from "../src/components/openui/meetingModel.ts";
import { readDraft, writeDraft, draftKey, clearUiDrafts } from "../src/components/openui/drafts.ts";
import { getThreadStore } from "../src/readmodel/threadStore.ts";
import { submitMessage } from "../src/readmodel/submitMessage.ts";
import type { ViewItem } from "../src/readmodel/threadStore.ts";

test("北京时间不依赖浏览器时区，拒绝日期溢出和不符合会议约束的条件", () => {
  assert.equal(beijingTime("2027-01-02T09:30"), Date.parse("2027-01-02T01:30:00Z"));
  assert.ok(Number.isNaN(beijingTime("2027-02-30T09:30")));
  const fields = { ...emptyMeeting, subject: "项目讨论", participants: "测试参会人", startTime: "2027-01-02T09:30", endTime: "2027-01-02T10:30" };
  const text = meetingMessage(fields, Date.parse("2027-01-01T00:00:00Z"));
  assert.match(text, /2027-01-02 09:30:00/); assert.match(text, /不直接创建会议/);
  assert.throws(() => meetingMessage({ ...fields, durationMinutes: "17" }, 0), /时长/);
  assert.throws(() => meetingMessage({ ...fields, participants: "13800138000" }, 0), /手机号/);
  assert.throws(() => meetingMessage(fields, Date.parse("2027-01-03T00:00Z")), /未来/);
});

const answer: ViewItem = { itemId: "answer", orderKey: 4, contentVersion: 1, details: {},
  item: { kind: "message", messageId: "answer", turnId: "turn", runId: "run", role: "assistant", text: "", purpose: "final", completion: "completed" } };
function result(body: Record<string, unknown>, turnId = "turn"): ViewItem {
  return { itemId: "tool", orderKey: 3, contentVersion: 1, details: {}, item: { kind: "tool-card", toolCallId: "rooms", turnId, runId: "run",
    name: "room_search", displayTitle: "查询", status: "completed", result: { tool: "room.search", result: body } } };
}
test("只读结果区分业务错误与空结果，且拒绝跨轮次或后发生的引用", () => {
  const invalid = result({ status: "INVALID_ARGUMENT", message: "日期无效", rooms: [] });
  assert.equal(meetingResult([invalid], answer, "rooms")?.state, "error");
  assert.equal(meetingResult([result({ status: "SUCCESS", rooms: [] })], answer, "rooms")?.state, "ok");
  const rooms = result({ status: "SUCCESS", rooms: [{ chamberId: 1, chamberName: "测试房间", maxPeople: 8, facility: "测试设施" }] });
  assert.deepEqual(meetingResult([rooms], answer, "rooms")?.rows[0], ["测试房间", "—", "—", "8", "测试设施"]);
  assert.equal(meetingResult([result({}, "other")], answer, "rooms"), undefined);
  assert.equal(meetingResult([{ ...rooms, orderKey: 5 }], answer, "rooms"), undefined);
  assert.equal(meetingResult([rooms], answer, "invented"), undefined);
});

test("草稿追加保留，正文替换和账号切换不复用旧输入", () => {
  clearUiDrafts(); const key = draftKey("1", "thread", "message", 2);
  writeDraft(key, { source: "root = MeetingForm()", state: { meeting: { value: { subject: "已填写" } } } });
  assert.deepEqual(readDraft(key, "root = MeetingForm()\n").state, { meeting: { value: { subject: "已填写" } } });
  assert.deepEqual(readDraft(draftKey("2", "thread", "message", 2), "root = MeetingForm()").state, {});
  assert.deepEqual(readDraft(key, "root = MeetingResult(\"id\")").state, {});
});

test("输入框与 UI 共用同步锁，丢失回执后重试复用请求号、正文和能力版本", async () => {
  const store = getThreadStore("openui-submit-unit");
  store.state = { items: [], loading: false, fetching: false, trimmed: false, hasMore: false,
    status: { syncState: "ready", activeRun: null, execSeq: 0, inboxSeq: 0, revision: 0, pendingCount: 0 } };
  const prior = globalThis.fetch, sent: Record<string, unknown>[] = [];
  globalThis.fetch = async (_input, init) => { sent.push(JSON.parse(String(init?.body))); throw new Error("模拟回执丢失"); };
  try {
    const first = submitMessage(store.thread, "填写条件");
    assert.equal(await submitMessage(store.thread, "重复点击"), "blocked");
    assert.equal(await first, "uncertain");
    assert.equal(await submitMessage(store.thread, "不替换原消息", { retry: true }), "uncertain");
    assert.equal(sent.length, 2); assert.deepEqual(sent[0], sent[1]);
    assert.equal(sent[0]!.message, "填写条件"); assert.equal(sent[0]!.ui_version, undefined); // No capability negotiation in this isolated unit.
  } finally { globalThis.fetch = prior; }
});

 test("预约与核验结果隐藏会议编号", () => {
  for (const tool of ["room.reserve", "calendar.verify"]) {
    const body = { status: tool === "room.reserve" ? "CREATED" : "VERIFIED", verified: true, meetingId: 408 };
    const entry = result(body);
    if (entry.item.kind !== "tool-card") throw new Error("fixture");
    entry.item.name = tool.replaceAll(".", "_");
    entry.item.result = { tool, result: body };
    const shown = meetingResult([entry], answer, "rooms");
    assert.equal(shown?.state, "ok");
    assert.deepEqual(shown?.rows, []);
    assert.ok(!JSON.stringify(shown).includes("408"));
  }
});

test("会议表单默认加入发起人，显式取消时排除", () => {
  const fields = { ...emptyMeeting, subject: "例会", participants: "测试用户", startTime: "2027-01-02T09:30", endTime: "2027-01-02T10:30" };
  assert.equal(fields.includeOrganizer, true);
  assert.match(meetingMessage(fields, 0), /发起人参会：是/);
  assert.match(meetingMessage({ ...fields, includeOrganizer: false }, 0), /用户明确不参加/);
});
