import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { split, tokenize, parseExpression } from "@openuidev/lang-core";
import { createStreamingParser } from "@openuidev/react-lang";
import { createSharedLibrary } from "../src/components/openui/sharedCatalog.ts";

// 只比较受限样例的结构。两个入口都从原文解析，不读取浏览器回传的树。
test("P0 官方渲染树与受限 AST 的表单、字段、发送和本地动作", () => {
  const fixture = readFileSync(new URL("./e2e/openui-shared.spec.ts", import.meta.url),"utf8");
  const procurement = fixture.match(/const procurement = `([^`]+)`/)![1];
  const form = (id:string) => `Form("same",Buttons([Button("${id}1",Action([@ToAssistant("${id}1")])),Button("${id}2",Action([@ToAssistant("${id}2")]))]),[FormControl("字段",Input("value","示例","text"))])`;
  const samples = ["root="+form("A"),"root="+form("B"),
    "root=Stack([left,right])\nleft="+form("A")+"\nright="+form("B"), procurement,
    'root=Form("sel",Buttons([Button("选定",Action([@ToAssistant("选定")]))]),[FormControl("时长",Select("duration",[SelectItem("60","一小时")],"请选择"))])'];
  for (const current of [true,false]) for (const source of samples) {
    const parsed = createStreamingParser(createSharedLibrary(()=>null,current).toJSONSchema()).set(source,true);
    assert.deepEqual(parsed.meta.errors, []);
    assert.deepEqual(parsed.meta.unresolved, []);
    const nodes = new Map(split(tokenize(source)).map(d=>[d.id,parseExpression(d.tokens)]));
    function collect(root:unknown) {
      const rows:string[] = [];
      function visit(n:any, scope="outside", depth=0):void {
        assert.ok(depth<32);
        if (!n || typeof n!=="object") return;
        const next = (v:unknown) => visit(v,scope,depth+1);
        if (Array.isArray(n)) return void n.forEach(next);
        if (n.k==="Ref") return void next({...nodes.get(n.n),statementId:n.n});
        if (n.k==="Arr") return void next(n.els);
        const name = n.typeName ?? n.name;
        if (name==="Form") scope = n.statementId ?? scope;
        if (["Form","Input","Select","Button","ToAssistant","Set"].includes(name))
          rows.push([scope,name,n.props?.name ?? n.props?.label ?? n.args?.[0]?.v ?? ""].join("/"));
        if (n.props) Object.values(n.props).forEach(next);
        else if (n.args) next(n.args);
      }
      visit(root);
      return rows.sort();
    }
    const actual = collect(parsed.root);
    assert.ok(actual.some(r=>r.includes("/ToAssistant/")));
    const ast = collect({...nodes.get("root"),statementId:"root"});
    assert.deepEqual(actual,ast);
  }
});


import {spawnSync} from "node:child_process";
import {fileURLToPath} from "node:url";
import {markNodes} from "../src/components/openui/cardNodes.ts";

test("P5 原文经同一官方解析器绑定目录、表单和独立动作",()=>{
  const source=readFileSync(new URL("./e2e/openui-shared.spec.ts",import.meta.url),"utf8");
  const procurement=source.split("const procurement = "+String.fromCharCode(96))[1]!.split(String.fromCharCode(96))[0]!;
  const form='Form("same",Buttons([Button("保存",Action([@ToAssistant("确认")]))]),[FormControl("周期",Input("period","周期","text"))])';
  const program="root=Stack([left,right])\nleft="+form+"\nright="+form;
  assert.deepEqual(markNodes(program).messages,["确认","确认"]);
  function parse(catalog:string,...blocks:string[]){
    const input=JSON.stringify({catalog,text:blocks.map(b=>"~~~openui-lang\n"+b+"\n~~~").join("\n\n")});
    const result=spawnSync(process.execPath,["--experimental-strip-types",fileURLToPath(new URL("../scripts/parse-cards.mjs",import.meta.url))],{input,encoding:"utf8"});
    assert.equal(result.status,0);
    return JSON.parse(result.stdout).cards;
  }
  const withContext=(context:string)=>"root="+form.replace('@ToAssistant("确认")','@ToAssistant("确认",'+context+')');
  for (const ctx of ['{}','{period:"已提交"}']) {
    const [card]=parse("r6",withContext(ctx));
    assert.equal(card?.actions[0].purchase,false);
    assert.equal(card?.actions[0].message,"确认");
  }
  for (const ctx of ['{unknown:"已提交"}','{period:"覆盖实际输入"}','{period:$qty}'])
    assert.deepEqual(parse("r6",withContext(ctx)),[]);
  for (const catalog of ["r5","r6"]) {
    const cards=parse(catalog,program,procurement,"root=MeetingForm()",program.replace("[left,right]","[left,left]"));
    assert.deepEqual(cards.map((c:any)=>[c.node,c.actions[0].id]),[["form0","send0"],["form1","send1"],["send0","send0"],["meeting","meeting"]]);
    assert.ok(cards[2].actions[0].purchase);
    assert.deepEqual(parse(catalog,procurement.replaceAll("* 10","* 9"),"root=Stack([missing])"),[]);
  }
});
