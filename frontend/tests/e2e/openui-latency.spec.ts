import { test, expect } from "@playwright/test";
import { writeFileSync } from "node:fs";
import { build } from "esbuild";
import { resolve } from "node:path";

const stats = (raw: number[]) => { const s=[...raw].sort((a,b)=>a-b); return { n:s.length, p50Ms:s[Math.ceil(s.length*.5)-1], p95Ms:s[Math.ceil(s.length*.95)-1], rawMs:raw }; };
test("普通Markdown端到端首文本100对100交错对照", async ({ browser }) => {
  // 两组各 103 次串行完整对话。总采样预算不参与 P50、P95 判定。
  test.setTimeout(206 * 10000);
  const pages = await Promise.all([browser.newPage(), browser.newPage()]);
  const origins = ["http://127.0.0.1:15183", "http://127.0.0.1:15185"];
  const samples: number[][] = [[], []]; const runtimeRequests: string[][] = [[], []];
  for (let mode=0; mode<2; mode++) {
    pages[mode].on("request", r => { if (/OpenUIReply|sharedLibrary|react-lang/.test(r.url())) runtimeRequests[mode].push(r.url()); });
    await pages[mode].goto(origins[mode], { waitUntil:"domcontentloaded" });
    await expect(pages[mode].getByRole("textbox", { name:"消息", exact:true })).toBeEnabled();
  }
  for (let index=-3; index<100; index++) for (let mode=0; mode<2; mode++) {
    const page=pages[mode];
    await page.getByRole("button", { name:"新建对话", exact:true }).first().click();
    const input=page.getByRole("textbox", { name:"消息", exact:true }); await expect(input).toBeEnabled();
    const message=`普通性能样本 ${index+3}`; await input.fill(message);
    const start=performance.now(); await page.getByRole("button", { name:"发送消息", exact:true }).click();
    await page.getByText(`首段::${message}`, { exact:false }).waitFor({ state: "visible", timeout: 10000 });
    if (index>=0) samples[mode].push(performance.now()-start);
    await expect(input).toBeEnabled({ timeout: 10000 });
  }
  expect(runtimeRequests).toEqual([[],[]]);
  const inline=stats(samples[0]), onDemand=stats(samples[1]);
  const report={ browser:browser.version(), model:"controlled 100ms first chunk / 500ms finish", source:"click → REST/Inbox/SessionLog → model → projection/SSE → visible text; interleaved modes, 3 warmup pairs", inline, onDemand,
    p50RegressionPercent:(onDemand.p50Ms/inline.p50Ms-1)*100, p95RegressionPercent:(onDemand.p95Ms/inline.p95Ms-1)*100, runtimeDownloads:runtimeRequests };
  writeFileSync("../ag-ui/target/openui-browser-ttft.json",JSON.stringify(report,null,2));
  expect(report.p50RegressionPercent).toBeLessThanOrEqual(10); expect(report.p95RegressionPercent).toBeLessThanOrEqual(10);
  await Promise.all(pages.map(p=>p.close()));
});

test("最大准入组件程序的官方Renderer长任务与堆观测", async ({ page, browser }) => {
  await page.goto("/", {waitUntil:"domcontentloaded"});
  // Dedicated measurement harness uses the actual official Renderer and governed host components.
  // No API, business tool, authority, or product debug entry point is added.
  const bundle=await build({stdin:{resolveDir:process.cwd(),loader:"ts",contents:`
    import React from 'react'; import {createRoot} from 'react-dom/client';
    import './src/components/openui/runtime.ts';
    import {Renderer} from '@openuidev/react-lang';
    import {library} from './src/components/openui/sharedLibrary.tsx';
    import {ThemeProvider} from '@openuidev/react-ui';
    import {ScopeContext} from './src/components/openui/scope.ts';
    import {checkProgram} from './src/components/openui/policy.ts';
    globalThis.mountBudgetProbe=(source)=>{if(!checkProgram(source).ok)throw Error('not admitted');const div=document.createElement('div');div.id='budget-probe';div.className='chat-openui';document.body.append(div);createRoot(div).render(React.createElement(ScopeContext.Provider,{value:{userId:'1',threadId:'probe',entry:{},readOnly:false,allowResults:false,send:async()=>{throw Error('no send')}}},React.createElement(ThemeProvider,{mode:'light',cssSelector:'.chat-openui'},React.createElement(Renderer,{response:source,library,isStreaming:false,publishObservability:false,toolProvider:null}))));};
  `},alias:{"@":resolve("src")},bundle:true,write:false,format:"iife",minify:true,loader:{".css":"empty"},define:{"process.env.NODE_ENV":'"production"'}});
  const program=`root=Stack([${Array.from({length:496},(_,i)=>i===0?'TextContent("数量：" + $qty)':`TextContent("预算文字${i}")`).join(",")},Button("预算增加",Action([@Set($qty,$qty+1)]))])\n$qty=0`;
  await page.addStyleTag({path:"src/components/openui/official.css"});
  await page.addStyleTag({path:"src/components/openui/openui.css"});
  await page.addScriptTag({content:bundle.outputFiles[0].text});
  await page.evaluate(source=>{
    const g=globalThis as unknown as {mountBudgetProbe(s:string):void;budgetTasks:number[]};g.budgetTasks=[];
    new PerformanceObserver(list=>g.budgetTasks.push(...list.getEntries().map(e=>e.duration))).observe({type:"longtask",buffered:false});g.mountBudgetProbe(source);
  },program);
  await expect(page.getByRole("button",{name:"预算增加",exact:true})).toBeVisible();
  const report=await page.evaluate(async()=>{
    await new Promise(r=>setTimeout(r,100));
    const memory=()=> (performance as unknown as {memory?:{usedJSHeapSize:number}}).memory?.usedJSHeapSize??null;
    const g=globalThis as unknown as {budgetTasks:number[]}; const coldTasks=[...g.budgetTasks];g.budgetTasks=[];
    const heapBefore=memory(),frames:number[]=[];
    const button=document.querySelector('#budget-probe button') as HTMLButtonElement;
    let last=performance.now();
    for(let i=0;i<100;i++) await new Promise<void>(done=>requestAnimationFrame(()=>{const now=performance.now();frames.push(now-last);last=now;button.click();done();}));
    await new Promise(r=>setTimeout(r,100));
    const heapAfter=memory();return {coldLongTasksMs:coldTasks,steadyLongTasksMs:g.budgetTasks,frameIntervalsMs:frames,heapBefore,heapAfter};
  });
  expect(await page.locator('#budget-probe p').count()).toBe(496);
  await expect(page.locator('#budget-probe p').first()).toHaveText("数量：100");
  writeFileSync("../ag-ui/target/openui-browser-resources.json",JSON.stringify({browser:browser.version(),admittedComponents:500,sourceBytes:Buffer.byteLength(program),updates:100,...report},null,2));
  expect(report.steadyLongTasksMs.filter(t=>t>50)).toHaveLength(0);
});
