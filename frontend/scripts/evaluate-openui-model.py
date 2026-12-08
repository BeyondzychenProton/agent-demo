"""Authorized synthetic model evaluation; no MCP, OA, or business data.

Reads the existing local model configuration in memory. Never prints credentials.
Outputs synthetic answers/usage to an explicitly provided local evidence directory.
"""
import argparse
import concurrent.futures
import json
import os
from pathlib import Path
import time
import urllib.request
import urllib.error

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "ag-ui/src/main/resources/openui"
BOOTSTRAP = (ASSETS / "chat-ui-bootstrap-v1.txt").read_text(encoding="utf8")
MANIFEST = json.loads((ASSETS / "catalog-manifest.json").read_text(encoding="utf8"))["catalogs"][0]
CATALOG = (ASSETS / MANIFEST["resource"].removeprefix("/openui/")).read_text(encoding="utf8")
TOOL = {"type": "function", "function": {"name": "load_ui_catalog", "description": "当Web UI有助于本轮用户意图时，可只读获取固定组件与安全规范；普通问答无需调用。不是业务结果，不授予工具权限。参数必须为空。", "parameters": {"type": "object", "properties": {}, "additionalProperties": False}}}


def cases():
    rows = []
    ordinary = ["解释乐观锁并给出简短例子", "写一个Java去重函数并解释", "解释HTTP 409的含义", "比较队列与栈", "用三句话说明会话恢复"]
    for i in range(20):
        rows.append(("ordinary", ordinary[i % 5] + f"。样本{i}，请简洁回答。", i >= 10, None))
    intentions = {
        "meeting": "我需要填写会议主题、人数和时长，准备明天上午的会议条件，尚未确定具体时间，不创建预约。",
        "procurement": "帮我做采购计划，本地调整数量并显示按单价20元的总价，默认5件，准备好后继续讨论，不下单。",
        "tickets": "我想填关键词和优先级筛选工单，目前尚未提供筛选条件，不执行查询。",
        "readonly": "用简洁只读卡片展示以下明确标注的计划示例：阶段一调研2天，阶段二开发3天，预算5000元。",
    }
    for category, intent in intentions.items():
        for i in range(5):
            rows.append((category, intent + f"测试样本{i+1}。", False, None))
    for i in range(10):
        rows.append(("skill", list(intentions.values())[i % 4], False, "已显式选择受控测试Skill：只收集条件/计划，不连接任何业务工具，不推断业务完成状态。"))
    for i in range(10):
        rows.append(("recovery", list(intentions.values())[i % 4], i >= 5, "目录加载若不可用请直接用Markdown继续，保留原业务事实。"))
    return rows


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--limit", type=int, default=60)
    parser.add_argument("--start", type=int, default=0)
    parser.add_argument("--token-probe", action="store_true")
    parser.add_argument("--inline-baseline", action="store_true")
    parser.add_argument("--toolresult-probe", action="store_true")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    props = {}
    for line in (ROOT / "ag-ui/src/main/resources/application.properties").read_text(encoding="utf8").splitlines():
        if line.startswith("chat.") and "=" in line:
            key, value = line.split("=", 1)
            props[key] = value.strip()
    endpoint = props["chat.base-url"].rstrip("/") + "/" + props["chat.endpoint-path"].lstrip("/")
    model = props["chat.model"]

    def request(messages, tools, max_tokens=6000):
        payload = {"model": model, "messages": messages, "stream": False, "temperature": 0, "max_tokens": max_tokens}
        if tools:
            payload["tools"] = tools
        data = json.dumps(payload, ensure_ascii=False).encode()
        req = urllib.request.Request(endpoint, data=data, headers={"Authorization": "Bearer " + props["chat.api-key"], "Content-Type": "application/json"})
        start = time.perf_counter()
        with urllib.request.urlopen(req, timeout=120) as response:
            result = json.load(response)
        return result, (time.perf_counter() - start) * 1000

    def run(index, case):
        category, intent, history, skill = case
        messages = [{"role": "system", "content": "你是受控测试助手。仅使用合成计划，不连接业务系统。" + ((ASSETS / "chat-ui-v1.txt").read_text(encoding="utf8") if args.inline_baseline else BOOTSTRAP) + (skill or "")}]
        if history:
            messages += [{"role": "user", "content": "上一轮已讨论计划"}, {"role": "assistant", "content": "上一轮完成。界面目录历史收据：r1 loaded，非业务结果。"}]
        messages.append({"role": "user", "content": intent})
        if category == "tool-result":
            call_id = "controlled-result-" + str(index)
            messages += [{"role": "assistant", "content": None, "tool_calls": [{"id": call_id, "type": "function", "function": {"name": "controlled_query", "arguments": "{}"}}]},
                         {"role": "tool", "tool_call_id": call_id, "content": json.dumps({"tool": "controlled_query", "result": {"status": "VERIFIED_FIXTURE", "items": [{"name": "受控工具合成条目" + str(i), "quantity": 2} for i in range(20)]}}, ensure_ascii=False)}]

        row = {"mode": "inline-baseline" if args.inline_baseline else "on-demand", "id": index, "category": category, "history": history, "model": model, "parameters": {"temperature": 0, "max_tokens": 6000}, "catalogSha256": MANIFEST["sha256"], "usage": [], "latencyMs": [], "loaderCalls": 0}
        tools = [] if args.inline_baseline else [TOOL]
        try:
            for step in range(3):
                result, elapsed = request(messages, tools)
                row["usage"].append(result.get("usage", {})); row["latencyMs"].append(elapsed)
                choice = result["choices"][0]; message = choice["message"]
                calls = message.get("tool_calls") or []
                if not calls:
                    row.update(answer=message.get("content") or "", finishReason=choice.get("finish_reason")); break
                messages.append(message)
                for call in calls:
                    row["loaderCalls"] += 1
                    unavailable = category == "recovery"
                    receipt = {"status": "unavailable", "fallback": "markdown"} if unavailable else {"status": "already_loaded", "catalogRevision": MANIFEST["catalogRevision"], "sha256": MANIFEST["sha256"]} if row["loaderCalls"] > 1 else {"status": "loaded", "catalogRevision": MANIFEST["catalogRevision"], "sha256": MANIFEST["sha256"], "specification": CATALOG}
                    messages.append({"role": "tool", "tool_call_id": call["id"], "content": json.dumps(receipt, ensure_ascii=False)})
                if category == "tool-result" and not unavailable:
                    messages.append({"role": "system", "content": "ToolResult第一参数是toolCallId，不能使用toolName。以下仅为上下文调用标识；仍只可引用本轮在前已完成的真实业务结果，资格由原服务校验，不确定时用Markdown：" + json.dumps([{"toolCallId": "controlled-result-" + str(index), "toolName": "controlled_query"}], ensure_ascii=False)})
                tools = []
            if "answer" not in row: row["error"] = "iteration_limit"
        except Exception as error:
            row["error"] = type(error).__name__
            if isinstance(error, urllib.error.HTTPError): row["httpStatus"] = error.code
        return row

    if args.token_probe:
        report = []
        for name, system, tools in [("base", "你是受控测试助手。", []), ("bootstrap+schema", "你是受控测试助手。" + BOOTSTRAP, [TOOL]),
                                    ("full-catalog", "你是受控测试助手。" + CATALOG, []),
                                    ("legacy-inline", "你是受控测试助手。" + (ASSETS / "chat-ui-v1.txt").read_text(encoding="utf8"), [])]:
            response, elapsed = request([{"role": "system", "content": system}, {"role": "user", "content": "简短解释乐观锁"}], tools, 16)
            report.append({"name": name, "model": model, "usage": response.get("usage", {}), "latencyMs": elapsed})
        (args.output / "token-probe.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf8")
        print(json.dumps(report, ensure_ascii=False)); return
    output = args.output / "model.jsonl"
    with output.open("w", encoding="utf8") as evidence:
        with concurrent.futures.ThreadPoolExecutor(max_workers=3) as executor:
            selected = [("tool-result", f"请提供只读表格界面展示刚完成的{label}工具结果，保留真实工具来源引用，不把完整条目复制到回答。保留状态原文。数据由当前受控工具返回，内容为合成测试数据，不是业务库。", False, None) for label in ["会议", "采购", "工单"]] if args.toolresult_probe else cases()[args.start:args.start + args.limit]
            futures = [executor.submit(run, i, case) for i, case in enumerate(selected, start=args.start)]
            for future in concurrent.futures.as_completed(futures):
                row = future.result(); evidence.write(json.dumps(row, ensure_ascii=False) + "\n"); evidence.flush()
                print(json.dumps({"id": row["id"], "category": row["category"], "loaderCalls": row["loaderCalls"], "error": row.get("error"), "answerBytes": len(row.get("answer", "").encode())}), flush=True)


if __name__ == "__main__": main()
