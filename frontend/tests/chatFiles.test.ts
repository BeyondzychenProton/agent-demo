import { test } from "node:test";
import assert from "node:assert/strict";
import { getThreadStore, setThreadOwner, clearThreadStores, pendingThreads } from "../src/readmodel/threadStore.ts";
import { submitMessage } from "../src/readmodel/submitMessage.ts";
import { artifactRows } from "../src/readmodel/chatFiles.ts";

function ready(id: string) {
  const store = getThreadStore(id);
  store.state = { ...store.state, loading: false, status: { syncState: "ready", activeRun: null,
    execSeq: 0, inboxSeq: 0, revision: 0, pendingCount: 0, commands: [] } };
  return store;
}
test("锁内复制顺序，跨五个会话找回，账号更换后迟到回执失效", () => {
  const data = Object.create(null);
  Object.defineProperty(globalThis, "sessionStorage", { configurable: true, value: Object.assign(data, {
    setItem(key: string, value: string) { data[key] = value; }, getItem(key: string) { return data[key]; },
    removeItem(key: string) { delete data[key]; },
  }) });
  try {
    setThreadOwner(1);
    const store = ready("first");
    const ids = ["b", "a"];
    const original = store.beginSubmission("原文", undefined, undefined, ids)!;
    ids.reverse();
    assert.equal(store.beginSubmission("再次提交"), undefined);
    for (let i = 0; i < 5; i++) ready("thread" + i);
    assert.deepEqual(pendingThreads(), ["first"]);
    const restored = ready("first");
    const retry = restored.retrySubmission()!;
    assert.equal(retry.requestId, original.requestId);
    assert.deepEqual(retry.attachmentIds, ["b", "a"]);
    setThreadOwner(2);
    restored.accepted(original.requestId, original.requestId, "turn");
    assert.equal(ready("first").state.submission, undefined);
    assert.equal(data["session-chat.active-thread"], undefined);
    assert.deepEqual(pendingThreads(), []);
  } finally { clearThreadStores(); Reflect.deleteProperty(globalThis, "sessionStorage"); }
});

test("拒绝回执带原因，状态流终态优先于迟到排队 HTTP，输入冲突原键核对", async () => {
  const previous = globalThis.fetch;
  try {
    for (const scenario of ["reject", "late", "conflict", "missing"]) {
      const store = ready(scenario);
      globalThis.fetch = async (_url, init) => {
        const id = store.state.submission!.requestId;
        if (!init?.body) return Response.json({ page: { items: [] }, status: { ...store.state.status,
          revision: 2, commands: scenario === "late"
            ? [{ commandId: id, turnId: "t", status: "rejected", reason: "权限变化" }] : [] } });
        if (scenario === "late") await store.refresh();
        if (scenario === "missing") return Response.json({ commandId: id });
        if (scenario === "conflict") return Response.json({ error: "ATTACHMENT_MISMATCH" }, { status: 409 });
        return Response.json({ commandId: id, turnId: "t", status: scenario === "reject" ? "rejected" : "queued", error: "禁止启动" });
      };
      const result = await submitMessage(scenario, "原文", { attachmentIds: ["b", "a"] });
      if (scenario === "missing" || scenario === "conflict") {
        assert.equal(result, "uncertain");
        assert.equal(store.beginSubmission("另发"), undefined);
        assert.deepEqual(store.retrySubmission()?.attachmentIds, ["b", "a"]);
      } else {
        assert.equal(result, "rejected");
        assert.match(store.state.submission!.error!, scenario === "late" ? /权限变化/ : /禁止启动/);
      }
    }
  } finally { globalThis.fetch = previous; clearThreadStores(); }
});

test("第 65 轮后旧文件依然按轮次挂到最后一行，同轮多件去重，未加载的轮次不串位", () => {
  const rows = Array.from({ length: 66 }, (_, i) => ({ kind: "item" as const,
    entry: { itemId: String(i), orderKey: i, contentVersion: 1, details: {},
      item: { kind: "message" as const, messageId: String(i), role: "user" as const,
        turnId: String(Math.max(1, i)), runId: "run", text: "原文" } } }));
  const list = ["a", "b", "a"].map(file_id => ({ file_id, turn_id: "1", name: "同名.xlsx", size: 1, expires_at: "" }));
  assert.equal(artifactRows(rows.slice(2), list).size, 0);
  const mapped = artifactRows(rows, list);
  assert.equal(mapped.size, 1);
  assert.deepEqual(mapped.get(1)?.map(file => file.file_id), ["a", "b"]);
});
