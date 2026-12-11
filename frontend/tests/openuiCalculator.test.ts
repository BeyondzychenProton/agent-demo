import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createStreamingParser } from "@openuidev/lang-core";
import { checkProgram } from "../src/components/openui/policy.ts";
import { governedLibrary } from "../src/components/openui/sharedCatalog.ts";

const original = readFileSync(new URL("./fixtures/calculator-missing-at.openui", import.meta.url), "utf8");
const parse = (source: string) => createStreamingParser(governedLibrary().toJSONSchema()).set(source, true);
test("真实计算器失败由缺少函数前缀触发；修正语法无需放宽安全校验", () => {
  assert.equal(checkProgram(original).ok, false);
  assert.ok(parse(original).meta.unresolved.includes("Round"));
  const corrected = original.replace("Round(", "@Round(");
  assert.equal(checkProgram(corrected).ok, true);
  const result = parse(corrected);
  assert.deepEqual(result.meta.errors, []); assert.deepEqual(result.meta.unresolved, []);
  assert.equal(result.meta.incomplete, false);
});
test("活动目录只宣传官方可解析的数值函数调用", () => {
  const base = new URL("../../ag-ui/src/main/resources/openui/", import.meta.url);
  const manifest = JSON.parse(readFileSync(new URL("catalog-manifest.json", base), "utf8"));
  const prompt = readFileSync(new URL(manifest.catalogs[0].resource.replace("/openui/", ""), base), "utf8");
  assert.ok(/@Round\/@Abs\/@Floor\/@Ceil/.test(prompt), "活动目录必须正确标注数值函数的@前缀");
  assert.ok(!/(?<!@)Round\/Abs\/Floor\/Ceil/.test(prompt), "不得继续宣传无前缀的错误语法");
  for (const name of ["Round", "Abs", "Floor", "Ceil"]) {
    const source = `root=TextContent("计算：" + @${name}(12.5 * 8))`;
    assert.equal(checkProgram(source).ok, true);
    assert.deepEqual(parse(source).meta.unresolved, []);
    assert.deepEqual(parse(source).meta.errors, []);
  }
});
