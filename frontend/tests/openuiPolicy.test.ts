import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { performance } from "node:perf_hooks";
import { checkProgram } from "../src/components/openui/policy.ts";
import { boundedJson } from "../src/components/openui/actions.ts";

test("fixed grammar retains meeting, procurement and tool results", () => {
  for (const program of [readFileSync(new URL("../../ag-ui/src/test/resources/openui/meeting.openui", import.meta.url), "utf8"),
    'root=Stack([total,add])\n$qty=5\ntotal=TextContent("合计" + ($qty*10))\nadd=Button("增加",Action([@Set($qty,$qty+1)]))',
    'root=ToolResult("real","/items",[{label:"名称",path:"/name"}],"table")']) assert.equal(checkProgram(program).ok, true, program);
});
test("unsafe and unused expressions are rejected before official evaluation", () => {
  for (const program of ['root=TextContent("x")\nx=Each([1],i,i)', 'root=TextContent("x")\na="x"\nb=a+a\nc=b+b',
    'root=TextContent("x")\n$s="x"\nb=Button("x",Action([@Set($s,$s+$s)]))',
    'root=TextContent("x")\nq=Query("x",{})', 'root=TextContent("x")\nx=Mutation("x",{})',
    'root=TextContent("x")\nx=Action([@Run("x")])', 'root=Stack([a])\na=Stack([root])',
    'root=Input("n","x","password")', 'root=Input("n","x","text",{pattern:"(a+)+$"})',
    'root=TextContent({__proto__:"x"})', 'root=TextContent($qty.name)\n$qty=1',
    'root=Input("$qty","x")\n$qty=1', 'root=TextContent("x")\nx=((((((((((((((((((((((((((((((((((1))))))))))))))))))))))))))))))))))'])
    assert.equal(checkProgram(program).ok, false, program);
});
test("pre-serialization validation rejects cycles, getters, non-JSON, depth and growth", () => {
  const cycle: Record<string, unknown> = {}; cycle.self = cycle;
  for (const value of [cycle, { get secret() { throw new Error("must not execute"); } }, { number: BigInt(1) },
    { x: "x".repeat(8001) }, { x: new Date() }]) assert.throws(() => boundedJson(value));
});
test("bounded maximum literal program admission timing", () => {
  const source = 'root=Stack([' + Array.from({ length: 100 }, (_, i) => `TextContent("${i}")`).join(",") + '])';
  const times: number[] = [];
  for (let i = 0; i < 100; i++) { const start = performance.now(); assert.equal(checkProgram(source).ok, true); times.push(performance.now() - start); }
  times.sort((a, b) => a - b); console.log("OPENUI_ADMISSION_MS", JSON.stringify({ samples: 100, bytes: source.length, p50: times[49], p95: times[94] }));
});

test("governed official schema omits resources and unsafe input types", async () => {
  const { governedLibrary } = await import("../src/components/openui/sharedCatalog.ts");
  const lib = governedLibrary();
  assert.equal(lib.components.Image, undefined); assert.equal(lib.components.Modal, undefined);
  assert.equal(lib.components.Input.props.safeParse({ name: "n", type: "password" }).success, false);
  assert.equal(lib.components.Input.props.safeParse({ name: "n", rules: { pattern: "(a+)+$" } }).success, false);
  const schema = lib.toJSONSchema();
  const refs = [...JSON.stringify(schema).matchAll(/"\$ref":"#\/\$defs\/([^"/]+)"/g)].map(x => x[1]!);
  for (const ref of refs) assert.ok(schema.$defs?.[ref], ref);
});

test("untrusted and expired drafts cannot restore state bindings or sensitive fields", async () => {
  const { readDraft, writeDraft, draftKey, clearUiDrafts } = await import("../src/components/openui/drafts.ts");
  const storage = Object.create(null);
  Object.defineProperties(storage, {
    getItem: { value: (k: string) => storage[k] ?? null },
    setItem: { value: (k: string, v: string) => { storage[k] = v; } },
    removeItem: { value: (k: string) => { delete storage[k]; } },
  });
  Object.defineProperty(globalThis, "sessionStorage", { configurable: true, value: storage });
  try {
    const key = draftKey("u", "t", "m", 0), source = 'root=TextContent("x")';
    writeDraft(key, { source, state: { $qty: "polluted", conditions: { subject: { value: "普通规划" }, participants: { value: "人员资料" }, secret: { value: "secret" } } } });
    assert.equal(readDraft(key, source).state.$qty, undefined);
    const raw = storage.getItem(key); assert.ok(!raw.includes("普通规划")); assert.ok(!/人员资料|root=|polluted|secret/.test(raw));
    const expired = draftKey("u", "t", "other", 0);
    storage.setItem(expired, JSON.stringify({ ...JSON.parse(raw), expires: 0 }));
    assert.deepEqual(readDraft(expired, source).state, {});
    storage.setItem(expired, "invalid JSON"); assert.deepEqual(readDraft(expired, source).state, {});
  } finally { clearUiDrafts(); Reflect.deleteProperty(globalThis, "sessionStorage"); }
});

test("slider admission bounds generated options and thumbs before the official renderer", () => {
  for (const args of ['"discrete",0,1000000,1', '"discrete",0,1000,1',
    '"continuous",10,1,1', '"continuous",0,10,0', '"continuous",0,10,-1',
    '"continuous",0,10,1,[1,2,3]', '"continuous",0,10,1,[11]',
    '"discrete",0,$limit,1']) {
    assert.equal(checkProgram(`root=Slider("qty",${args})\n$limit=10`).ok, false, args);
  }
  for (const args of ['"discrete",0,999,1', '"discrete",-10,10,1', '"continuous",0,1000000,1',
    '"continuous",0,10,1,[2,8]']) assert.equal(checkProgram(`root=Slider("qty",${args})`).ok, true, args);
});

test("invalid input length rules are rejected before DOM setters and official validation", () => {
  for (const rule of ['{maxLength:-1}', '{minLength:-1}', '{maxLength:1.5}', '{maxLength:$length}']) {
    assert.equal(checkProgram(`root=Input("subject","填写","text",${rule})\n$length=10`).ok, false, rule);
    assert.equal(checkProgram(`root=Input("subject","填写","text",rules)\nrules=${rule}\n$length=10`).ok, false, rule);
  }
  assert.equal(checkProgram('root=Input("subject","填写","text",{minLength:0,maxLength:10})').ok, true);
});

test("all governed field controls reject invalid length rules before mounting", () => {
  for (const source of ['root=TextArea("notes","填写",3,{maxLength:-1})',
    'root=Select("choice",[],"选择",{minLength:-1})',
    'root=DatePicker("date","single",{maxLength:1.5})',
    'root=Slider("qty","continuous",0,10,1,[5],"数量",{maxLength:-1})',
    'root=CheckBoxGroup("choices",[],{maxLength:-1})',
    'root=RadioGroup("choice",[],"x",{maxLength:-1})',
    'root=Chips("choices","multiple",[],{maxLength:-1})',
    'root=OptionCards("choices","single",[],{maxLength:-1})']) assert.equal(checkProgram(source).ok, false, source);
});

test("revisioned prompt does not advertise excluded runtime constructs", async () => {
  const { governedPrompt } = await import("../src/components/openui/sharedCatalog.ts");
  const prompt = governedPrompt();
  assert.doesNotMatch(prompt, /@Each|@Filter|@Sort|@Count|@OpenUrl|Query args|Modal\(/);
  assert.match(prompt, /@Set/); assert.match(prompt, /@ToAssistant/); assert.match(prompt, /Form\(name, buttons, fields\)/);
});
