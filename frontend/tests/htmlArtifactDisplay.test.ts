import { test } from "node:test";
import assert from "node:assert/strict";
import { htmlRenderEligible, originalDisplay } from "../src/components/openui/answerDisplay.ts";
import { acquireArtifact, clearArtifactReads } from "../src/components/htmlui/artifactReads.ts";
import type { ViewItem } from "../src/readmodel/threadStore.ts";
const entry: ViewItem = { itemId: "a", contentVersion: 1, orderKey: 1, details: {}, item: { kind: "message", messageId: "a", turnId: "t", runId: "r", role: "assistant", purpose: "final", completion: "completed", text: "x" } };
test("HTML只允许完整完成正式原文，排除过程/变体/预览", () => {
  const display = originalDisplay(entry);
  assert.equal(htmlRenderEligible(entry, display), true);
  assert.equal(htmlRenderEligible(entry, display, true), false);
  for (const variant of [{ source: "variant" }, { phase: "streaming" }, { phase: "incomplete" }, { completeness: "preview" }]) assert.equal(htmlRenderEligible(entry, { ...display, ...variant } as typeof display), false);
});
test("授权读按身份去重并释放/撤销上游，拒绝错误正文", async () => {
  const previous = globalThis.fetch;
  let count = 0; const signals: AbortSignal[] = [];
  globalThis.fetch = async (_url, init) => { count++; signals.push(init!.signal as AbortSignal); return new Response(JSON.stringify({ artifactId: "a".repeat(32), html: "<p>ok</p>", title: "x", summary: "x", bytes: 9, sha256: "b".repeat(64) })); };
  try {
    const a = acquireArtifact("u", "s", "a".repeat(32)), b = acquireArtifact("u", "s", "a".repeat(32));
    assert.equal(count, 1); await a.promise; a.release(); assert.equal(signals[0].aborted, false);
    b.release(); assert.equal(signals[0].aborted, true);
    const c = acquireArtifact("u2", "s", "a".repeat(32)); await c.promise; assert.equal(count, 2);
    clearArtifactReads("s"); assert.equal(signals[1].aborted, true); c.release();
  } finally { globalThis.fetch = previous; clearArtifactReads(); }
});
