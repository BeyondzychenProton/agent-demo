import { test, expect, type Page } from "@playwright/test";
import { presentation } from "./approval-fixture";

for(const mode of ["pc","h5"]) test(mode+" 员工主动在新对话引用分析成果，正文不随提交上传", async({page})=>{
  test.setTimeout(70000);
  const requests: {url:string; body:Record<string,unknown>}[]=[];
  page.on("request",request=>{
    if(request.method()==="POST" && request.url().endsWith("/turns"))
      requests.push({url:request.url(),body:request.postDataJSON()});
  });
  if(mode==="h5") await page.setViewportSize({width:375,height:760});
  await page.goto(mode==="h5"?"/?view=h5":"/");
  const input=page.getByRole("textbox",{name:"消息",exact:true});
  await input.fill("协作联调引用样例，私有附注");
  await page.getByRole("button",{name:"发送消息",exact:true}).click();
  const trigger=page.getByRole("button",{name:/协作任务/});
  await expect(trigger).toContainText("已交回",{timeout:25000});
  await trigger.click();
  await page.getByRole("button",{name:"引用到新对话"}).click();
  await expect(page.getByText("只读引用 · 经营分析 · 华东销售复盘")).toBeVisible();
  await page.getByRole("button",{name:"检查结论的依据和缺口"}).click();
  await expect(input).toHaveValue("检查结论的依据和缺口");
  expect(requests).toHaveLength(1);
  await input.fill("请概括该组表现");
  await page.screenshot({path:"test-results/reference-"+mode+".png"});
  await page.getByRole("button",{name:"发送消息",exact:true}).click();
  await expect(page.getByText("按引用成果，甲组达成率为 90%。",{exact:true})).toBeVisible({timeout:20000});
  expect(requests).toHaveLength(2);
  expect(requests[1].url).not.toEqual(requests[0].url);
  expect(requests[1].body.work_reference).toMatch(/^[0-9a-f-]{36}[.][a-f0-9]{64}$/);
  expect(JSON.stringify(requests[1].body)).not.toMatch(/90%|私有附注/);
  await expect(page.getByLabel("移除引用")).toHaveCount(0);
  const same=await page.request.post(requests[1].url,{data:requests[1].body});
  expect(same.ok()).toBeTruthy();
  expect((await same.json()).commandId).toBe(requests[1].body.request_id);
  const conflict=await page.request.post(requests[1].url,{data:{...requests[1].body,work_reference:null}});
  expect(conflict.status()).toBe(409);
  await page.reload();
  await expect(page.getByText("按引用成果，甲组达成率为 90%。",{exact:true})).toBeVisible();
  await expect(page.locator(".chat-transcript,.h5-transcript")).not.toContainText("私有附注");
});

test("同一预约的创建和核验回执在刷新后可核对",async({page})=>{
  test.setTimeout(70000);
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread",id),"receipt-" + Date.now());
  await page.goto("/");
  const input=page.getByRole("textbox",{name:"消息",exact:true});
  await input.fill("协作联调回执对账");
  await input.press("Enter");
  const trigger=page.getByRole("button",{name:/协作任务/});
  await expect(trigger).toContainText("1 项待办",{timeout:25000});
  await trigger.click();
  const panel=page.getByRole("dialog",{name:"协作任务"});
  await panel.getByRole("button",{name:"确认预约"}).click();
  await expect(panel).toContainText("会议系统回执 · 预约已核验",{timeout:18000});
  await page.reload();
  await expect(trigger).toContainText("回执已确认");
  await trigger.click();
  await expect(panel).not.toContainText("7182");
  await expect(panel).toContainText("已交回会议办理记录");
  await panel.getByText("岗位用量 · 模型调用 2 次").click();
  await expect(panel.getByText("输入 260 · 输出 30 Token")).toBeVisible();
  await expect(panel.getByText(/不含排队和人工等待/)).toBeVisible();
  await expect(panel).not.toContainText("00000000001");
  await page.screenshot({path:"test-results/meeting-receipt.png"});
  await panel.getByRole("button",{name:"请主助手汇总"}).click();
  await expect(page.getByText("主助手已取回核验回执。",{exact:true})).toBeVisible({timeout:20000});
  await trigger.click();
  await panel.getByRole("button",{name:"仅引用回执状态到新对话"}).click();
  await expect(page.getByText("只读引用 · 历史回执 · 预约已核验")).toBeVisible();
  await expect(page.getByText("仅引用当时的办理状态。本轮不会查询现状或再次办理。")).toBeVisible();
  await expect(input).toHaveAttribute("placeholder","针对引用内容提问");
  await page.screenshot({path:"test-results/receipt-reference.png"});
  await page.getByRole("button",{name:"当时的办理结果是什么？"}).click();
  await input.press("Enter");
  await expect(page.getByText("预约当时已核验，当前状态需要另查。",{exact:true})).toBeVisible({timeout:20000});
});

async function mount(page: Page, mobile=false, dark=false, enabled=true) {
  const thread = "work-100";
  const posted: Record<string,unknown>[] = [];
  let status="choose", reads=0;
  const view = () => ({
    unavailable: 0,
    tasks: [{ taskId: "task", title: "华东销售复盘和周会", status:"waiting", entries: [
      { id:"report", workId:"work-a", turnId:"t1", agentId:"analysis", role:"经营分析", goal:"核对各组达成率",
        status:"returned", result:"甲组达成率 90%，按确认收入统计。", evidence:[], todos:[],
        usage:{modelCalls:3,reportedCalls:1,activeMillis:1240} },
      { id:"meeting", workId:"work-m", turnId:"t2", agentId:"meeting", role:"会议服务", goal:"确认下周复盘时间",
        status:status === "done" ? "verify" : "waiting", evidence:[],
        todos:status === "done" ? [] : [{ requestId: status==="choose"?"slot":"book", canRespond:true, canCancel:true,
          question:"选择会议时间", ...(status==="choose" ? { options:[{id:"am",label:"周二上午"}] }
            : {presentation:presentation({"会议室":"星空会议室","时间":"周二上午"},"booking")}) }] }
    ] }],
  });
  await page.setViewportSize(mobile?{width:375,height:760}:{width:1280,height:860});
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread",id),thread);
  await page.route("**/api/**",async route=>{
    const path=new URL(route.request().url()).pathname;
    if (path==="/api/auth/me") return route.fulfill({json:{userId:11,name:"测试员工"}});
    if (path.endsWith("ui-capabilities")) return route.fulfill({json:{specialists:enabled}});
    if (path.endsWith("/view")) return route.fulfill({json:{page:{items:[],eventCursor:"0",hasMore:false},
      status:{syncState:"ready",pendingCount:0,revision:1}}});
    if (path.endsWith("/events")) return route.fulfill({ contentType:"text/event-stream",body:": heartbeat\n\n" });
    if (path.endsWith("/work")) {reads++;return route.fulfill({json:view()});}
    if (path.endsWith("/decision")) {
      posted.push(route.request().postDataJSON());
      if (status==="choose") {status="approve";return route.fulfill({status:202});}
      if (posted.length===2) return route.abort();
      status="done";return route.fulfill({status:202});
    }
    return route.fulfill({json:{items:[],threads:[],skills:[]}});
  });
  await page.goto(mobile?"/?view=h5":"/");
  if (dark) {
    await page.getByRole("button",{name:"账户菜单"}).click();
    await page.getByRole("menuitem",{name:"切换深色模式"}).click();
  }
  return { posted, reads:()=>reads };
}

for (const mode of ["pc","dark","h5"]) test(mode+" 复盘和会议分开显示，选择、审批与不确定结果独立处理",async({page})=>{
  const {posted}=await mount(page,mode==="h5",mode==="dark");
  const trigger=page.getByRole("button",{name:/协作任务/});
  await expect(trigger).toContainText("1 项待办");
  await trigger.click();
  const panel=page.getByRole("dialog",{name:"协作任务"});
  await expect(panel).toContainText("甲组达成率");
  await panel.getByText("岗位用量 · 模型调用 3 次").click();
  await expect(panel.getByText("用量未完整返回，已收到 1/3 次")).toBeVisible();
  await expect(panel.getByText("运行 1.24 秒，不含排队和人工等待")).toBeVisible();
  expect(await panel.evaluate(el=>el.scrollWidth<=el.clientWidth)).toBeTruthy();
  await panel.getByLabel("选择方案").selectOption("am");
  await panel.getByText("提交选择").click();
  await expect(panel).toContainText("星空会议室");
  await page.screenshot({path:"test-results/work-approval-"+mode+".png"});
  expect(posted).toEqual([{agentId:"meeting",workId:"work-m",turnId:"t2",requestId:"slot",action:"choose",optionId:"am"}]);
  await page.reload();await trigger.click();
  const approve=panel.getByRole("button",{name:"确认预约"});
  await approve.click();
  await expect(panel).toContainText("答复结果待核实");
  await expect(approve).toBeDisabled();
  expect(posted).toHaveLength(2);
  await panel.getByText("核对进度").click();
  await expect(approve).toBeEnabled();
  await approve.click();
  await expect(panel).toContainText("结果待核实");
  expect(posted[2]).toEqual({agentId:"meeting",workId:"work-m",turnId:"t2",requestId:"book",action:"approve"});
  await expect(panel).not.toContainText("预订成功");
  await panel.getByLabel("关闭协作任务").click();
  await expect(trigger).toContainText("待核实");
});

test("开关关闭不查询协作任务",async({page})=>{
  const fixture=await mount(page,false,false,false);
  await expect(page.getByRole("button",{name:"账户菜单"})).toBeVisible();
  await expect(page.getByRole("button",{name:/协作任务/})).toHaveCount(0);
  expect(fixture.reads()).toBe(0);
});

test("隔离服务真实委派、选时和审批恢复，主助手可查询同一结果", async ({page})=>{
  test.setTimeout(90000);
  await page.addInitScript(id => sessionStorage.setItem("session-chat.active-thread",id),"live-work-" + Date.now());
  await page.goto("/");
  const input=page.getByRole("textbox",{name:"消息",exact:true});
  await input.fill("协作联调，请订会");
  await input.press("Enter");
  const trigger=page.getByRole("button",{name:/协作任务/});
  await expect(trigger).toContainText("1 项待办",{timeout:25000});
  await page.reload();
  await trigger.click();
  const panel=page.getByRole("dialog",{name:"协作任务"});
  await panel.getByLabel("选择方案").selectOption("am");
  await panel.getByText("提交选择").click();
  await expect(panel.getByText("周二上午",{exact:true})).toBeVisible({timeout:15000});
  await page.reload();
  await trigger.click();
  await panel.locator("button.work-primary").click();
  await expect(panel).toContainText("模拟回执 DEMO-7182",{timeout:15000});
  await expect(panel).toContainText("结果待核实");
  await panel.getByRole("button",{name:"请主助手汇总"}).click();
  await expect(page.getByText("汇总已取回模拟编号，业务效果待核实。",{exact:true})).toBeVisible({timeout:20000});
});
