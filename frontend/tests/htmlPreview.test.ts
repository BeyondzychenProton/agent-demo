import { test } from "node:test";
import assert from "node:assert/strict";
import { previewMessage, previewSlot, releasePreviewSlot } from "../src/components/htmlui/previewRuntime.ts";
test("逐跳source/token/有限type校验，尺寸有限且有界", () => {
  const frame = {} as Window;
  assert.equal(previewMessage({ source: {} as Window, data: { type: "ready", token: "t" } }, frame, "t"), undefined);
  for (const data of [{ type: "tool", token: "t" }, { type: "ready", token: "x" }, { type: "size", token: "t", height: Infinity }, { type: "size", token: "t", height: "50" }]) assert.equal(previewMessage({ source: frame, data }, frame, "t"), undefined);
  assert.deepEqual(previewMessage({ source: frame, data: { type: "size", token: "t", height: 90000 } }, frame, "t"), { type: "size", height: 1200 });
  assert.deepEqual(previewMessage({ source: frame, data: { type: "size", token: "t", height: -1 } }, frame, "t"), { type: "size", height: 120 });
});
test("页面最多两个预览槽，释放后通知待挂载者", () => {
  const a = {}, b = {}, c = {}; let notified = 0;
  const noop = () => {}, wake = () => notified++;
  assert.equal(previewSlot(a, noop), true); assert.equal(previewSlot(b, noop), true); assert.equal(previewSlot(c, wake), false);
  releasePreviewSlot(a, noop); assert.equal(notified, 1); assert.equal(previewSlot(c, wake), true);
  releasePreviewSlot(b, noop); releasePreviewSlot(c, wake);
});
