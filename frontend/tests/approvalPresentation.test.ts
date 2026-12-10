import { test } from "node:test";
import assert from "node:assert/strict";
import { approvalPresentation } from "../src/components/chat/approvalPresentation.ts";
import type { HitlBlock } from "../src/types/chat.ts";

test("历史会议摘要隐藏技术编号且保留业务字段及原始数据", () => {
  const hitl = { requestId: "call", payload: { approvalSummary: { 会议主题: "项目例会", 预约编号: "408", requestId: "internal" } } } as HitlBlock;
  const shown = approvalPresentation(hitl)!;
  assert.deepEqual(shown.fields.map(f => f.label), ["会议主题"]);
  assert.equal((hitl.payload as { approvalSummary: Record<string, string> }).approvalSummary["预约编号"], "408");
  shown.toolIdentity = { serviceKey: "mantianxing", sourceToolKey: "room.reserve" };
  shown.fields.push({ key: "/requestId", label: "请求编号", displayValue: "internal", coveredArgumentPaths: ["/requestId"], sourceRefs: [] });
  hitl.presentation = shown;
  assert.deepEqual(approvalPresentation(hitl)!.fields.map(f => f.label), ["会议主题"]);
  assert.equal(shown.fields.length, 2);
});
