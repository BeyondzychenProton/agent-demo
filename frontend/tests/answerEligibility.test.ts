import { test } from "node:test";
import assert from "node:assert/strict";
import { isCompletedAnswer, upsertChatItem, type MessageItem } from "../src/types/chat.ts";

const message: MessageItem = { kind: "message", messageId: "m", turnId: "t", runId: "r", role: "assistant", text: "内容", partial: false };

test("only an explicitly completed final answer receives answer actions", () => {
  assert.equal(isCompletedAnswer(message), false);
  assert.equal(isCompletedAnswer({ ...message, purpose: "unconfirmed", completion: "completed" }), false);
  assert.equal(isCompletedAnswer({ ...message, purpose: "commentary", completion: "completed" }), false);
  assert.equal(isCompletedAnswer({ ...message, purpose: "final", completion: "incomplete" }), false);
  assert.equal(isCompletedAnswer({ ...message, purpose: "final", completion: "streaming", partial: true }), false);
  assert.equal(isCompletedAnswer({ ...message, purpose: "final", completion: "completed" }), true);
});

test("legacy incremental promotion updates the same message without duplicating its text", () => {
  const items = upsertChatItem([message], { type: "message-delta", messageId: "m", turnId: "t", runId: "r",
    chunk: "完整内容", partial: false, purpose: "final", completion: "completed" });
  assert.equal(items.length, 1);
  assert.equal(isCompletedAnswer(items[0]!), true);
  assert.equal((items[0] as MessageItem).text, "完整内容");
});
