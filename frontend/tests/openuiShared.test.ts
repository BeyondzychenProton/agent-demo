import { test } from "node:test";
import assert from "node:assert/strict";
import { actionMessage, dispatchAction } from "../src/components/openui/actions.ts";
import { atPointer, localToolResult, resultCell, resultStatus } from "../src/components/openui/toolResults.ts";
import { createSharedLibrary, sharedPrompt, toolResultSchema } from "../src/components/openui/sharedCatalog.ts";
import type { ViewItem } from "../src/readmodel/threadStore.ts";
import { readFileSync } from "node:fs";
import { createStreamingParser } from "@openuidev/react-lang";

test("共享目录发布官方组件和真实结果引用，不要求业务专属组件", () => {
  const library = createSharedLibrary(() => null);
  for (const name of ["Form", "Input", "Table", "Slider", "ToolResult"]) assert.ok(library.components[name], name);
  assert.equal(library.components.MeetingForm, undefined);
  const prompt = sharedPrompt();
  assert.match(prompt, /chat-ui-v1/); assert.match(prompt, /Form\(name, buttons, fields\)/);
  assert.doesNotMatch(prompt, /MeetingForm|MeetingResult|hidden data|ONLY the changed\/new/);
  assert.equal(toolResultSchema.safeParse({ toolCallId: "real", rows: [{ invented: true }] }).success, false);
  assert.equal(toolResultSchema.safeParse({ toolCallId: "real", columns: [{ label: "名称", path: "name" }] }).success, false);
});

test("迁移的会议样例通过真实官方目录语法与参数检查", () => {
  const program = readFileSync(new URL("../../ag-ui/src/test/resources/openui/meeting.openui", import.meta.url), "utf8");
  const parsed = createStreamingParser(createSharedLibrary(() => null).toJSONSchema()).set(program, true);
  assert.deepEqual(parsed.meta.errors, []); assert.deepEqual(parsed.meta.unresolved, []); assert.equal(parsed.meta.incomplete, false);
});

test("显式动作只发送作用域表单及 context，不泄露其他表单或本地状态", () => {
  const message = actionMessage({ type: "continue_conversation", humanFriendlyMessage: "继续处理", params: { context: { quantity: 8 } },
    formName: "conditions", formState: { conditions: { topic: { componentType: "input", value: "项目讨论" } },
      other: { secret: { componentType: "input", value: "不应提交" } }, $private: "未提交状态" } });
  assert.match(message, /项目讨论/); assert.match(message, /"quantity": 8/);
  assert.doesNotMatch(message, /不应提交|未提交状态|componentType/);
  assert.throws(() => actionMessage({ type: "continue_conversation", humanFriendlyMessage: "x".repeat(8001) }), /过长/);
});

test("宿主动作回传可见消息，模型外链默认关闭", async () => {
  const messages: string[] = [], urls: string[] = [];
  const host = { send: async (message: string) => { messages.push(message); }, openUrl: (url: string) => { urls.push(url); } };
  await dispatchAction({ type: "continue_conversation", humanFriendlyMessage: "继续", params: {} }, host);
  assert.deepEqual(messages, ["继续"]);
  await assert.rejects(dispatchAction({ type: "open_url", params: { url: "https://example.com" } }, host));
  assert.deepEqual(urls, []);
  for (const url of ["javascript:alert(1)", "data:text/html,unsafe", "file:///test", "/relative"])
    await assert.rejects(dispatchAction({ type: "open_url", params: { url } }, host));
});

const answer: ViewItem = { itemId: "answer", orderKey: 5, contentVersion: 1, details: {}, item: {
  kind: "message", role: "assistant", messageId: "answer", turnId: "turn", runId: "run", text: "", purpose: "final", completion: "completed" } };
const source: ViewItem = { itemId: "source", orderKey: 4, contentVersion: 1, details: {}, item: {
  kind: "tool-card", toolCallId: "call", turnId: "turn", runId: "run", name: "ticket_search", displayTitle: "工单", status: "completed",
  result: { tool: "ticket.search", result: { status: "INVALID_ARGUMENT", items: [] } } } };
test("结果来源必须同轮且先于回答，分块预览交给宿主回取", () => {
  assert.ok(localToolResult([source], answer, "call"));
  assert.equal(localToolResult([source], answer, "invented"), undefined);
  assert.equal(localToolResult([{ ...source, orderKey: 6 }], answer, "call"), undefined);
  assert.equal(localToolResult([source], { ...answer, item: { ...answer.item, turnId: "other" } }, "call"), undefined);
  assert.equal(localToolResult([source], { ...answer, item: { ...answer.item, turnId: undefined } }, "call"), undefined);
  assert.equal(localToolResult([{ ...source, details: { result: { bytes: 9000, encoding: "json" } } }], answer, "call"), undefined);
  assert.match(resultStatus(source.item.kind === "tool-card" ? source.item.result : null), /INVALID_ARGUMENT/);
});
test("路径只选原始值，工具中的伪 UI 节点仍作为文本", () => {
  const raw = { items: [{ name: "真实工单" }], "a/b": { "~key": 3 } };
  assert.equal(atPointer(raw, "/items/0/name"), "真实工单");
  assert.equal(atPointer(raw, "/a~1b/~0key"), 3);
  for (const path of ["/__proto__", "/constructor", "/toString", "/items/~2", "items"]) assert.equal(atPointer(raw, path), undefined);
  assert.equal(resultCell({ type: "element", typeName: "Button" }), '{"type":"element","typeName":"Button"}');
});


test("compatible catalogs retain immutable r1/r2 and verify every manifest asset", async () => {
  const { createHash } = await import("node:crypto");
  const base = new URL("../../ag-ui/src/main/resources/openui/", import.meta.url);
  const manifest = JSON.parse(readFileSync(new URL("catalog-manifest.json", base), "utf8"));
  assert.equal(manifest.catalogs[0].catalogRevision, "r4");
  for (const catalog of manifest.catalogs) {
    const body = readFileSync(new URL(catalog.resource.replace("/openui/", ""), base), "utf8").replace(/\r\n/g, "\n");
    assert.equal(createHash("sha256").update(body).digest("hex"), catalog.sha256);
  }
  assert.equal(manifest.catalogs.find(c => c.catalogRevision === "r1").sha256, "24c794590afeed65a164bea1b9f9a382e635c7e264678798600405f63037ac77");
  assert.equal(manifest.catalogs.find(c => c.catalogRevision === "r2").sha256, "4c7f04ef03f6f0dd385c880ce8baecfe918b45b5a41a0960b03718450543de24");
});
