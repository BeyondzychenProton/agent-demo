import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { activeUiBlocks, readableMarkdown } from "../src/components/openui/markdown.ts";
import { originalDisplay, renderEligible, resultEligible } from "../src/components/openui/answerDisplay.ts";
import { localToolResult } from "../src/components/openui/toolResults.ts";
import type { ViewItem } from "../src/readmodel/threadStore.ts";

const answer: ViewItem = { itemId: "a", contentVersion: 1, orderKey: 2, details: {}, item: {
  kind: "message", messageId: "a", turnId: "t", runId: "r", role: "assistant", text: "x", purpose: "final", completion: "completed" } };
test("完整变体不继承原始预览；所有非最终和过程消息禁止本地结果", () => {
  const preview = { ...answer, details: { text: { bytes: 5000, encoding: "text" as const } } };
  assert.equal(renderEligible(preview, originalDisplay(preview)), false);
  assert.equal(resultEligible(preview), false);
  const variant = { ...originalDisplay(preview), source: "variant" as const, completeness: "full" as const };
  assert.equal(resultEligible(preview, variant), true);
  assert.equal(resultEligible(answer, originalDisplay(answer), true), false);
  const tool: ViewItem = { itemId: "s", contentVersion: 1, orderKey: 1, details: {}, item: { kind: "tool-card", name: "query", displayTitle: "查询", toolCallId: "c", turnId: "t", runId: "r", status: "completed", result: { secret: "x" } } };
  for (const purpose of ["commentary", "unconfirmed", "unknown"] as const) {
    const row = { ...answer, item: { ...answer.item, purpose } } as ViewItem;
    assert.equal(resultEligible(row), false); assert.equal(localToolResult([tool], row, "c"), undefined);
  }
  assert.equal(localToolResult([tool], preview, "c"), undefined);
  assert.equal(localToolResult([{ ...tool, item: { ...tool.item, name: "load_ui_catalog" } } as ViewItem], answer, "c"), undefined);
});
test("AST fence fixtures preserve static examples and replace only active blocks", () => {
  const fixtures = JSON.parse(readFileSync(new URL("./fixtures/openui-fences.json", import.meta.url), "utf8"));
  for (const f of fixtures) {
    assert.equal(activeUiBlocks(f.text).length, f.active, f.text);
    assert.equal(readableMarkdown(f.text).includes("仅在原会话中查看"), f.active > 0);
  }
});

test("account cleanup discards cached transcript and submission state", async () => {
  const { getThreadStore, clearThreadStores } = await import("../src/readmodel/threadStore.ts");
  const old = getThreadStore("same-thread-across-accounts");
  old.state = { items: [answer], loading: false, fetching: false, trimmed: false, hasMore: false };
  clearThreadStores();
  const next = getThreadStore("same-thread-across-accounts");
  assert.notEqual(old, next); assert.equal(next.state.items.length, 0); assert.equal(next.state.submission, undefined);
});
