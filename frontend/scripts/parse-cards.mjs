// 只读标准输入，无网络、工具或表达式执行。使用与浏览器一致的目录和 Markdown 边界。
import {readFileSync} from "node:fs";
import {createHash} from "node:crypto";
import {createStreamingParser, parseExpression, split, tokenize} from "@openuidev/lang-core";
import schemas from "./card-schemas.json" with {type:"json"};
import {activeUiBlocks} from "../src/components/openui/markdown.ts";
import {checkProgram} from "../src/components/openui/policy.ts";
import {markNodes} from "../src/components/openui/cardNodes.ts";

function requireValid(ok) { if (!ok) throw Error("unsupported"); }
function parse(source, current) {
  const r=createStreamingParser(schemas[+current]).set(source,true);
  requireValid(r.root && !r.meta.incomplete && !r.meta.unresolved.length && !r.meta.errors.some(e=>e.severity!=="warning")
    && !r.queryStatements.length && !r.mutationStatements.length);
  return r.root;
}
function field(control,current) {
  requireValid(control.typeName==="FormControl");
  const {label,input}=control.props;
  const {name,type,items,rules={},allowOther=false,mode}=input.props;
  const kind=input.typeName;
  requireValid(typeof label==="string" && typeof name==="string" && /^[\w.-]{1,80}$/.test(name)
    && !["constructor","prototype","__proto__"].includes(name) && (!allowOther || current));
  requireValid(["Input","TextArea","Select","RadioGroup","CheckBoxGroup","DatePicker","Slider","Chips"].includes(kind));
  requireValid(!type || (kind==="Chips"?["single","multiple"]:["text","number","email","tel"]).includes(type));
  requireValid(Object.keys(rules).every(k=>["required","min","max","minLength","maxLength","pattern"].includes(k))
    && (!rules.pattern || rules.pattern==="^[0-9]*[05]$"));
  const options=items?.map(i=>i.props.value??i.props.name)??[];
  requireValid(options.every(v=>typeof v==="string") && new Set(options).size===options.length);
  if (["Select","RadioGroup","CheckBoxGroup"].includes(kind)) requireValid(options.length);
  if (kind==="Slider") {
    const {min,max,step=1,variant}=input.props;
    requireValid([min,max,step].every(Number.isSafeInteger) && min<max && step>0);
    return {name,label,kind,options,rules:{...rules,min,max,step},allowOther,mode:variant};
  }
  return {name,label,kind:type==="number"?"number":kind,options,rules,allowOther,mode:mode??type};
}
function blockCards({source,start,closed},catalog) {
  const current=["r6","inline"].includes(catalog);
  requireValid(closed && checkProgram(source).ok);
  parse(source,current);
  const {marked,messages,forms}=markNodes(source);
  const tree=parse(marked,current);
  const digest=createHash("sha256").update(source).digest("hex");
  const cards=[], seen=new Set();
  const put=(node,fields,actions,kind)=>{
    requireValid(!seen.has(node) && fields.length<=100 && new Set(fields.map(f=>f.name)).size===fields.length);
    seen.add(node);
    cards.push({node,start,digest,fields,actions,kind});
  };
  function action(button,formFields) {
    const {label,action}=button.props;
    const steps=action?.args?.[0]?.els;
    if (!steps?.some(step=>step.name==="ToAssistant")) return;
    requireValid(button.typeName==="Button" && typeof label==="string" && steps.length===1);
    const [msg,context]=steps[0].args;
    requireValid(msg.k==="Str" && /^send\d+$/.test(msg.v) && !seen.has("action"+msg.v));
    seen.add("action"+msg.v);
    const message=messages[Number(msg.v.slice(4))];
    requireValid(message?.trim() && message.length<=300);
    if (context && formFields) {
      // 表单只读真实控件值。兼容空对象与本表单的静态占位，拒绝额外参数和表达式。
      requireValid(context.k==="Obj" && context.entries.every(([key,v])=>
        formFields.some(field=>field.name===key) && v.k==="Str" && v.v==="已提交"));
    } else if (context) {
      // 只识别有固定初值、单位增量及原价表达式的采购样例。
      requireValid(context.k==="Obj" && context.entries.length===2);
      const {quantity,total}=Object.fromEntries(context.entries);
      const defs=split(tokenize(source)).map(d=>[d.id,parseExpression(d.tokens)]);
      requireValid(quantity?.k==="StateRef" && quantity.n==="$qty" && total?.k==="BinOp" && total.op==="*"
        && total.left.k==="StateRef" && total.left.n==="$qty" && total.right.k==="Num" && total.right.v===10
        && defs.some(([id,v])=>id==="$qty" && v.k==="Num" && v.v===5)
        && defs.some(([,v])=>v.name==="Button" && v.args[1]?.args?.[0]?.els?.some(step=>{
          const [target,expr]=step.args;
          return step.name==="Set" && target.n==="$qty" && expr?.op==="+" && expr.left.n==="$qty" && expr.right.v===1;
        })));
    }
    return {id:msg.v,label,message,purchase:!formFields && !!context};
  }
  function visit(n) {
    if (Array.isArray(n)) return n.forEach(visit);
    if (n?.type!=="element") return;
    if (n.typeName==="MeetingForm") {
      put("meeting",[],[{id:"meeting",label:"查询会议",message:"先核对人员和可用时间，不直接预约",purchase:false}],"meeting");
    } else if (n.typeName==="Form") {
      const {name,buttons,fields}=n.props;
      requireValid(/^form\d+$/.test(name) && forms[Number(name.slice(4))] && buttons.typeName==="Buttons");
      const controls=fields.map(f=>field(f,current));
      const actions=buttons.props.buttons.map(b=>action(b,controls)).filter(Boolean);
      if (actions.length) put(name,controls,actions,"form");
    } else if (n.typeName==="Button") {
      const a=action(n);
      if (a) put(a.id,[],[a],"action");
    } else Object.values(n.props).forEach(visit);
  }
  visit(tree);
  return cards;
}
const {text,catalog}=JSON.parse(readFileSync(0,"utf8"));
const blocks=activeUiBlocks(text);
let cards=[];
if (blocks.length<=8 && blocks.reduce((a,b)=>a+Buffer.byteLength(b.source),0)<=131072
    && blocks.reduce((a,b)=>a+checkProgram(b.source).components,0)<=1000) {
  cards=blocks.flatMap(b=>{try{return blockCards(b,catalog);}catch{return [];}});
}
process.stdout.write(JSON.stringify({cards:cards.length<=64?cards:[]}));
