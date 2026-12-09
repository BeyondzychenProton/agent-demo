import { test } from "node:test";
import assert from "node:assert/strict";
import { createStreamingParser } from "@openuidev/react-lang";
import { createSharedLibrary } from "../src/components/openui/sharedCatalog.ts";
import { submissionSpec, localSubmissionReceipt, validSubmissionReceipt } from "../src/components/openui/submissionReceipt.ts";
import { actionMessage, dispatchAction } from "../src/components/openui/actions.ts";

const program = 'root=Stack([a,b])\na=Form("filters",buttons,[time,count])\ntime=FormControl("时长",Select("duration",[SelectItem("30","30 分钟"),SelectItem("60","60 分钟")]))\ncount=FormControl("数量",Input("count","数量","number"))\nb=Form("private",buttons,[other])\nother=FormControl("其他表单",Input("secret","不要读取"))\nbuttons=Buttons([Button("继续",Action([@ToAssistant("按条件继续")]))])';
const root = () => createStreamingParser(createSharedLibrary(() => null).toJSONSchema()).set(program, true).root;

test("只提取当前表单的标签和选中选项，不带出其他表单或未选项", () => {
  const spec = submissionSpec(root(), "filters", { duration: "30", count: "5" });
  assert.deepEqual(spec.fields, [{ key: "duration", label: "时长", choices: [{ value: "30", label: "30 分钟" }] }, { key: "count", label: "数量" }]);
  assert.ok(!JSON.stringify(spec).includes("secret")); assert.ok(!JSON.stringify(spec).includes("60 分钟"));
});

test("摘要与原始提交分开传递，原始 form 和 context 保持不变", async () => {
  const event = { type: "continue_conversation" as const, humanFriendlyMessage: "按条件继续", formName: "filters",
    formState: { filters: { duration: { componentType: "select", value: "30" }, count: { componentType: "input", value: "5" } } }, params: { context: { quantity: 6 } } };
  let sent = ""; let summary: unknown;
  await dispatchAction(event, { root: root(), send: async (message, spec) => { sent = message; summary = localSubmissionReceipt(message, spec); }, openUrl: () => {} });
  assert.equal(sent, actionMessage(event));
  assert.deepEqual(summary, { format: 1, action: "按条件继续", totalFields: 3, fields: [{ label: "附带条件1", value: "6" }, { label: "时长", value: "30 分钟" }, { label: "数量", value: "5" }] });
});

test("普通 JSON 不靠内容猜测来源，格式损坏安全回退；长值和字段数量有界", () => {
  const raw = '说明\n\n{"form":{"count":"5"}}';
  assert.equal(localSubmissionReceipt(raw), undefined);
  assert.equal(validSubmissionReceipt({ format: 9, fields: [] }), false);
  assert.equal(validSubmissionReceipt({ format: 1, action: "x", totalFields: 1, fields: [{ label: "<script>", value: "<img>" }] }), true);
  const large = localSubmissionReceipt('提交\n\n' + JSON.stringify({ form: Object.fromEntries(Array.from({ length: 30 }, (_, i) => ["field" + i, "😀".repeat(300)])) }), { format: 1, fields: [] })!;
  assert.ok(validSubmissionReceipt(large)); assert.equal(large.totalFields, 30);
  assert.ok(large.fields.length <= 16); assert.ok(new TextEncoder().encode(JSON.stringify(large)).length <= 4096);
  assert.ok(large.fields.every(f => Array.from(f.value).length <= 161));
});
