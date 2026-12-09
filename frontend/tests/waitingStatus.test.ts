import { test } from "node:test";
import assert from "node:assert/strict";
import { isWaitingComponent, isWaitingStatus, omitWaitingStatus, visibleUserText } from "../src/components/chat/waitingStatus.ts";

test("过渡状态句被识别并从正文去掉", () => {
  assert.equal(isWaitingStatus("任务已接收，正在等待回复..."), true);
  assert.equal(isWaitingStatus("答复已接收，正在等待执行结果…"), true);
  const source = "任务已接收，正在等待回复...\n\n```openui-lang\nroot = TextContent(\"请补充会议主题\")\n```";
  assert.match(omitWaitingStatus(source), /请补充会议主题/);
  assert.doesNotMatch(omitWaitingStatus(source), /正在等待回复/);
  assert.equal(omitWaitingStatus("任务已接收，正在等待回复..."), "");
});

test("用户气泡不重复表单 JSON，普通消息保持原文", () => {
  const payload = "30分钟，我加入\n\n" + JSON.stringify({ form: { duration: "30" } }, null, 2);
  assert.equal(visibleUserText(payload), "30分钟，我加入");
  assert.equal(visibleUserText("我自己写的\n\n{不是表单}"), "我自己写的\n\n{不是表单}");
});

test("对话框里的过渡状态组件不渲染", () => {
  assert.equal(isWaitingComponent("TextContent", { text: "任务已接收，正在等待回复..." }), true);
  assert.equal(isWaitingComponent("Callout", { title: "任务已接收", description: "正在等待回复..." }), true);
  assert.equal(isWaitingComponent("Modal", { title: "任务已接收，正在等待回复" }), true);
  assert.equal(isWaitingComponent("TextContent", { text: "请补充会议主题" }), false);
  assert.equal(isWaitingComponent("Modal", { title: "补充会议条件" }), false);
});
