import {test,expect} from "@playwright/test";

test("真实模型独立笔记与生成中审批",async({page})=>{
  test.skip(process.env.CHAT_APPROVAL_LIVE!=="true","仅在显式隔离模型验收时运行");
  test.setTimeout(290000);
  const thread="isolated-pc";
  await page.addInitScript(id=>sessionStorage.setItem("session-chat.active-thread",id),thread);
  await page.goto("/");
  const input=page.locator("[data-copilotkit] textarea").last();
  const deck=page.locator(".operation-deck");
  const replies=page.locator(".chat-message-scroll");
  async function send(message:string) {
    await input.fill(message);
    await input.press("Enter");
  }
  await send("请只调用一次 write_note，将虚构项目青禾写入 hold.txt，等待我在审批卡确认。");
  await expect(deck).toContainText("待审批",{timeout:50000});
  const start=Date.now();
  await send("先不处理这张卡，不调用工具。写三条虚构项目日报，第三条以今日已完成结尾。");
  await expect(replies.locator("article:not(.ml-auto)").filter({hasText:"今日已完成"}).last()).toBeVisible({timeout:45000});
  console.log("日报到达",Date.now()-start);
  await send("把日报压成一句话，末尾加上压缩完毕，不调用工具。");
  await expect(replies.locator("article:not(.ml-auto)").filter({hasText:"压缩完毕"}).last()).toBeVisible({timeout:45000});
  console.log("压缩回复到达",Date.now()-start);
  const code="QH"+Math.floor(1000000+Math.random()*9000000);
  await page.locator('input[type=file][accept=".txt"]').setInputFiles({name:"编号.txt",mimeType:"text/plain",buffer:Buffer.from("测试编号="+code)});
  await expect(page.getByLabel("移除附件")).toBeVisible();
  await send("附件的测试编号是什么？只回复测试编号，禁止调用工具。");
  await expect(replies).toContainText(code,{timeout:45000});
  await expect(deck).toContainText("1/1");
  console.log("附件回答到达",Date.now()-start);
  const old=await deck.locator("article").getAttribute("data-version");
  await send("原笔记保持不变。不要调用工具。写20条会议准备建议，每条至少60字。全文开头写清单开始，最后写清单结束。");
  await expect(deck.locator("article")).toHaveAttribute("data-version",String(Number(old)+1));
  const answers=replies.locator("article:not(.ml-auto)");
  await expect(answers.filter({hasText:"清单开始"}).last()).toBeVisible({timeout:50000});
  await deck.getByRole("checkbox").check();
  const decision=page.waitForResponse(r=>r.url().endsWith("/answer") && r.request().method()==="POST");
  await deck.getByText("同意",{exact:true}).click();
  expect((await decision).status()).toBe(200);
  console.log("决定已落库",Date.now()-start);
  expect(await answers.filter({hasText:"清单结束"}).count()).toBe(0);
  await expect(deck).toContainText("执行成功",{timeout:30000});
  await expect(answers.filter({hasText:"清单结束"}).last()).toBeVisible({timeout:90000});
  console.log("长回答末尾到达",Date.now()-start);
});

test("真实模型拒绝和离线到期",async({page})=>{
  test.skip(process.env.CHAT_APPROVAL_LIVE!=="true","仅在显式隔离模型验收时运行");
  test.setTimeout(470000);
  const thread="isolated-h5";
  await page.setViewportSize({width:390,height:844});
  await page.addInitScript(id=>sessionStorage.setItem("session-chat.active-thread",id),thread);
  await page.goto("/?view=h5");
  const input=page.locator("[data-copilotkit] textarea").last();
  const deck=page.locator(".operation-deck");
  async function send(message:string) {
    await input.fill(message);
    await page.getByRole("button",{name:"发送消息",exact:true}).click();
  }
  const read=async()=>{
    const result=await page.request.get("/api/v2/threads/"+thread+"/interactions?kind=operation");
    expect(result.ok()).toBeTruthy();
    return result.json();
  };
  await send("请单独调用 write_note，向 reject.txt 写入虚构的红松笔记，等我点审批卡。");
  await expect(deck).toContainText("待审批",{timeout:45000});
  await deck.getByText("拒绝",{exact:true}).click();
  await expect(deck).toContainText("已拒绝");
  await send("新任务，与上次无关。请只调用一次 write_note，向 expire.txt 写入虚构的远山笔记，等我点审批卡。");
  await expect(deck).toContainText("待审批",{timeout:60000});
  const before=await read();
  expect(before.items).toHaveLength(2);
  expect(before.items[0].decision).toBe("rejected");
  const pending=before.items[1];
  expect(pending.deadlineAt-pending.createdAt).toBe(300000);
  await send("不需要另发查询。请只回复 9 加 6 的结果，不调用任何工具。");
  await expect(page.locator(".chat-message-scroll article:not(.ml-auto)").filter({hasText:"15"}).last()).toBeVisible({timeout:45000});
  const current=await read();
  expect(current.items).toHaveLength(2);
  expect(current.items[1].decision).toBe("pending");
  console.log("拒绝后新任务待批，收到 15，距截止毫秒",pending.deadlineAt-current.serverNow);
  await page.goto("about:blank");
  // 无页面、无交互查询，真实等待原截止，验证后台扫描。
  await new Promise(resolve=>setTimeout(resolve,pending.deadlineAt-current.serverNow+4000));
  const after=await read();
  expect(after.items).toHaveLength(2);
  expect(after.items[1]).toMatchObject({operationId:pending.operationId,deadlineAt:pending.deadlineAt,decision:"expired",executionState:"skipped"});
  await page.goto("/?view=h5");
  await expect(deck).toContainText("已超时");
  await expect(deck.locator("article")).toHaveCount(0);
  console.log("原截止后核对毫秒",after.serverNow-pending.deadlineAt);
});

test("真实模型邀请名单替换",async({page})=>{
  test.skip(process.env.CHAT_APPROVAL_LIVE!=="true","仅在显式隔离模型验收时运行");
  test.setTimeout(290000);
  const thread="isolated-pc";
  await page.addInitScript(id=>sessionStorage.setItem("session-chat.active-thread",id),thread);
  await page.goto("/");
  const input=page.locator("[data-copilotkit] textarea").last();
  const deck=page.locator(".operation-deck");
  async function send(text:string) {
    await input.fill(text);
    const accepted=page.waitForResponse(r=>r.url().endsWith("/inputs") && r.request().method()==="POST");
    await input.press("Enter");
    expect((await accepted).ok()).toBeTruthy();
  }
  const read=async()=> (await page.request.get("/api/v2/threads/"+thread+"/interactions?kind=operation")).json();
  type Snapshot={canDecide:boolean; replacesId?:string; decision:string; executionState:string; presentation:{fields:{key:string;displayValue:string}[]}};
  const names=(card:Snapshot)=>JSON.parse(card.presentation.fields.find(v=>v.key==="/recipients")!.displayValue);
  await send("请调用 invite_candidates，按工具说明原顺序给已筛选的全部20名虚构候选人准备发送邀请，原文是欢迎面试，等待卡片确认。");
  await expect(deck.locator("article")).toContainText("待审批",{timeout:55000});
  const original=(await read()).items[0];
  expect(names(original)).toHaveLength(20);
  await send("修改刚才的邀请，只给前五人发，文案不变。");
  const stale=await page.request.post("/api/threads/"+thread+"/interactions/"+original.operationId+"/answer",
    {data:{decision:"approved",decisionId:"old-click",expectedVersion:original.version}});
  expect(stale.status()).toBe(409);
  await expect.poll(async()=> (await read()).items.filter((c:Snapshot)=>c.canDecide).map((c:Snapshot)=>c.replacesId),
    {timeout:65000}).toEqual([original.operationId]);
  const first=(await read()).items;
  await expect(deck.locator("article")).toContainText("20 人 → 5 人");
  expect(first[0].decision).toBe("superseded");
  expect(names(first[1])).toEqual(names(original).slice(0,5));
  expect(first[1].deadlineAt).toBeGreaterThan(original.deadlineAt);
  await send("把刚才那份邀请文案改成：诚邀您参加面试。保留这五个人和原顺序。");
  await expect.poll(async()=> (await read()).items.filter((c:Snapshot)=>c.canDecide).map((c:Snapshot)=>c.replacesId),
    {timeout:65000}).toEqual([first[1].operationId]);
  const final=(await read()).items;
  expect(names(final[2])).toEqual(names(original).slice(0,5));
  expect(final[2].presentation.fields.find((v:{key:string})=>v.key==="/content").displayValue).toContain("诚邀您参加面试");
  expect(final.every((c:Snapshot)=>["skipped","waiting"].includes(c.executionState))).toBeTruthy();
  await send("算了，先不要发送了，请明确取消这张招聘邀请待办。");
  await expect.poll(async()=> (await read()).items.map((c:Snapshot)=>c.decision),{timeout:90000})
    .toEqual(["superseded","superseded","cancelled"]);
  await expect(deck.locator("article")).toHaveCount(0);
  console.log("旧同意冲突、20 人改前 5 人、改正文和取消通过");
});

for (const mobile of [false,true]) test.describe(mobile?"H5":"PC",()=>{
  test.use(mobile ? {viewport:{width:390,height:844},hasTouch:true,isMobile:true} : {});
  test("独立审批跨轮、复核和回执",async({page})=>{
    const id=mobile?"isolated-h5":"isolated-pc";
    await page.addInitScript(thread=>sessionStorage.setItem("session-chat.active-thread",thread),id);
    await page.addInitScript(theme=>localStorage.setItem("haizhuo.user-theme",theme),mobile?"dark":"light");
    await page.goto(mobile?"/?view=h5":"/");
    const input=page.locator("[data-copilotkit] textarea").last();
    async function send(text:string) {
      await input.fill(text);
      if (mobile) await page.getByRole("button",{name:"发送消息",exact:true}).tap();
      else await input.press("Enter");
    }
    const deck=page.locator(".operation-deck");
    for (let i=1;i<=3;i++) {
      const accepted=page.waitForResponse(response=>response.request().method()==="POST" &&
        response.url().endsWith("/sessions/"+id+"/inputs"));
      await send("独立笔记"+i);
      expect((await accepted).ok()).toBeTruthy();
      await expect(deck).toContainText("1/"+i);
      await expect(deck).toContainText("待审批");
    }
    await page.reload();
    await expect(deck).toContainText("1/3");
    await deck.getByLabel("下一项审批").click();
    await expect(deck).toContainText("独立笔记2");
    await deck.getByText("拒绝",{exact:true}).click();
    await expect(deck).toContainText("已拒绝");
    await expect(deck).toContainText("独立笔记3");
    await page.locator('input[type=file][accept=".txt"]').setInputFiles({name:"编号.txt",mimeType:"text/plain",buffer:Buffer.from("AB-938")});
    await expect(page.getByLabel("移除附件")).toContainText("编号.txt");
    await expect(deck.locator("article")).toContainText("待审批");
    const before=await deck.locator("article").getAttribute("data-version");
    await send("慢速验证");
    await expect(deck.locator("article")).toHaveAttribute("data-version",String(Number(before)+1));
    await expect(deck.getByText("同意",{exact:true})).toBeDisabled();
    await deck.getByRole("checkbox").check();
    await expect(deck.getByText("同意",{exact:true})).toBeEnabled();
    await deck.getByText("同意",{exact:true}).click();
    await expect(deck).toContainText("执行成功");
    await expect(deck).toContainText("1/1");
    await expect(page.locator("body")).not.toContainText("平台操作事件");
  });
  test("三项审批按请求切换、校时、保留草稿和提醒",async({page})=>{
    const id="three-"+Date.now();
    await page.addInitScript(thread=>sessionStorage.setItem("session-chat.active-thread",thread),id);
    await page.addInitScript(theme=>localStorage.setItem("haizhuo.user-theme",theme),mobile?"dark":"light");
    await page.goto(mobile?"/?view=h5":"/");
    const input=page.locator("[data-copilotkit] textarea").last();
    async function send(text:string) {
      await input.fill(text);
      if (mobile) await page.getByRole("button",{name:"发送消息",exact:true}).tap();
      else await input.press("Enter");
    }
    await send("三项审批");
    const panel=page.locator("section.chat-approval:visible");
    const next=page.getByRole("button",{name:"下一项审批"});
    const prev=page.getByRole("button",{name:"上一项审批"});
    await expect(panel).toContainText("1/3");
    await expect(panel).toContainText("原始预约 a 14:00");
    await expect(panel.locator("time")).toHaveText(/^(02:\d\d|03:00)$/);
    await send("改成15:00");
    await expect(panel).toContainText("你已发送新的消息");
    await page.reload();
    await expect(panel).toContainText("你已发送新的消息");
    await expect(panel).toContainText("原始预约 a 14:00");
    await next.click();
    await expect(panel).toContainText("原始预约 b 14:00");
    await page.getByRole("button",{name:"修改信息"}).click();
    await page.getByRole("textbox",{name:"修改要求"}).fill("第二项草稿");
    await next.click();
    await expect(panel).toContainText("原始预约 c 14:00");
    await prev.click();
    await expect(page.getByRole("textbox",{name:"修改要求"})).toHaveValue("第二项草稿");
    await page.getByRole("button",{name:"返回审批"}).click();
    await page.getByRole("button",{name:"放弃本次操作",exact:true}).click();
    await expect(panel).toContainText("/2");
    await expect(panel).not.toContainText("原始预约 b");
    await page.getByRole("button",{name:"放弃本次操作",exact:true}).click();
    await expect(next).toHaveCount(0);
    await expect(panel).toContainText("14:00");
    // 仅模拟前台重新校时，不改变服务端决定。
    await page.route("**/interactions?kind=confirmation**",async route=>{
      const response=await route.fetch();
      const body=await response.json();
      await route.fulfill({response,json:{...body,serverNow:body.serverNow+181000}});
    });
    await page.evaluate(()=>document.dispatchEvent(new Event("visibilitychange")));
    await expect(panel).toContainText("正在核对审批状态");
    await expect(page.getByRole("button",{name:"放弃本次操作",exact:true})).toBeDisabled();
  });
  test("审批期间连续发送，刷新后撤回末项",async({page})=>{
    const id="approval-"+Date.now();
    const question="请写入审批测试笔记"+Date.now();
    await page.addInitScript(thread=>sessionStorage.setItem("session-chat.active-thread",thread),id);
    await page.addInitScript(theme=>localStorage.setItem("haizhuo.user-theme",theme),mobile?"dark":"light");
    await page.goto(mobile?"/?view=h5":"/");
    if (mobile) await expect(page.locator(".h5-shell")).toBeVisible();
    const input=page.locator("[data-copilotkit] textarea").last();
    async function send(text:string) {
      await expect(input).toBeEnabled();
      await input.fill(text);
      if (mobile) await page.getByRole("button",{name:"发送消息",exact:true}).tap();
      else await input.press("Enter");
      await expect(input).toHaveValue("");
    }
    await send(question);
    const reject=page.getByRole("button",{name:"放弃本次操作",exact:true});
    await expect(reject).toBeVisible();
    await input.fill("测试");
    await input.dispatchEvent("compositionstart");
    await input.dispatchEvent("keydown",{key:"Enter",isComposing:true});
    await input.dispatchEvent("compositionend");
    await expect(input).toHaveValue("测试");
    await input.press("Shift+Enter");
    await expect(input).toHaveValue("测试\n");
    await input.fill("@");
    await expect(page.getByRole("listbox",{name:"选择技能"})).toBeVisible();
    await input.press("Escape");
    // 丢弃 B 的 HTTP 回包，实际受理继续走隔离后端。
    let accepted = 0;
    await page.route(`**/api/sessions/${id}/inputs`,async route=>{
      if (route.request().postDataJSON().message==="排队保留B") {
        accepted++;
        const response=await route.fetch();
        expect(response.ok()).toBeTruthy();
        await route.abort();
      } else await route.continue();
    });
    await send("排队保留B");
    const retry=page.getByRole("button",{name:"核对并重试"});
    await retry.click();
    await expect(retry).toHaveCount(0);
    expect(accepted).toBe(1);
    await send("排队撤回C");
    const count=page.getByText("已排队 2 条",{exact:true});
    await expect(count).toBeVisible();
    await page.getByRole("button",{name:mobile?"新对话":"新建对话",exact:true}).first().click();
    await expect(count).toHaveCount(0);
    if (mobile) await page.getByRole("button",{name:"历史",exact:true}).click();
    await page.locator(mobile?".h5-thread":".chat-thread-title").filter({hasText:question.slice(0,14)}).first().click();
    await expect(count).toBeVisible();
    // 在刷新后的第一次订阅主动关闭响应，让原生 EventSource 走断线续读。
    let connections=0;
    await page.route(`**/api/v2/threads/${id}/events**`,async route=>{
      if (++connections===1) await route.fulfill({contentType:"text/event-stream",body:": disconnect\nretry: 700\n\n"});
      else await route.continue();
    });
    await page.reload();
    await expect.poll(()=>connections).toBeGreaterThan(1);
    await expect(page.getByText(/连接暂时中断/)).toBeHidden();
    await count.click();
    await page.getByRole("button",{name:"撤回",exact:true}).last().click();
    await expect(page.getByText("已排队 1 条",{exact:true})).toBeVisible();
    await page.unroute(`**/api/sessions/${id}/inputs`);
    await send("排队保留B");
    await expect(count).toBeVisible();
    await reject.click();
    await expect(page.locator("summary").filter({hasText:/已排队|正在投递/})).toHaveCount(0,{timeout:45000});
    await expect(page.locator("article").getByText("排队保留B",{exact:true})).toHaveCount(2);
    const users=page.locator(".chat-user-message[data-message-id]");
    await expect(users).toHaveCount(3);
    await expect.poll(async()=>users.evaluateAll(nodes=>new Set(nodes.map(n=>n.getAttribute("data-turn-id"))).size)).toBe(1);
    await page.reload();
    await expect(users).toHaveCount(3);
    expect(await users.evaluateAll(nodes=>new Set(nodes.map(n=>n.getAttribute("data-message-id"))).size)).toBe(3);
    await expect(users.last()).toContainText("排队保留B");
    await expect(page.getByText("排队撤回C",{exact:true})).toHaveCount(0);
  });
});

for (const mobile of [false,true]) test.describe(mobile?"H5":"PC",()=>{
  test.use(mobile ? {viewport:{width:390,height:844},hasTouch:true,isMobile:true} : {});
  test("原消息业务选择跨话题保留，丢失回包后核对胜出值",async({page})=>{
    const thread="cards-"+Date.now();
    await page.addInitScript(id=>sessionStorage.setItem("session-chat.active-thread",id),thread);
    await page.addInitScript(theme=>localStorage.setItem("haizhuo.user-theme",theme),mobile?"dark":"light");
    await page.goto(mobile?"/?view=h5":"/");
    const input=page.locator("[data-copilotkit] textarea").last();
    async function send(text:string) {
      await input.fill(text);
      if (mobile) await page.getByRole("button",{name:"发送消息",exact:true}).tap();
      else await input.press("Enter");
    }
    await send("选择会议室验证");
    const cards=page.getByRole("region",{name:"业务选择"});
    const card=cards.first();
    await expect(card).toContainText("蒲公英");
    await expect(page.locator("section.chat-approval:visible")).toHaveCount(0);
    await card.getByRole("button",{name:"其他"}).click();
    const other=card.getByRole("textbox",{name:"补充内容"});
    await other.fill("露台");
    await other.press("Enter");
    await expect(input).toHaveValue("");
    await send("日报验证");
    await expect(page.getByText("日报已整理",{exact:true})).toBeVisible();
    await expect(other).toHaveValue("露台\n");
    await page.getByRole("button",{name:mobile?"新对话":"新建对话",exact:true}).first().click();
    await expect(cards).toHaveCount(0);
    if (mobile) await page.getByRole("button",{name:"历史",exact:true}).click();
    await page.locator(mobile?".h5-thread":".chat-thread-title").filter({hasText:"选择会议室验证"}).first().click();
    await expect(other).toHaveValue("露台\n");
    await page.reload();
    await expect(card).toContainText("蒲公英");
    await expect(other).toHaveCount(0);
    let submissions=0;
    await page.route("**/cards/*/responses",async route=>{
      submissions++;
      await route.fetch();
      await route.abort();
    });
    await card.getByRole("button",{name:"蒲公英"}).click();
    await card.getByRole("button",{name:"提交选择"}).click();
    await expect(card).toContainText("已提交");
    await expect(card).toContainText("蒲公英");
    await expect(cards.nth(1)).toContainText("原房间已占用");
    expect(submissions).toBe(1);
    await page.reload();
    await expect(card).toContainText("已提交");
    await expect(card).toContainText("蒲公英");
    await expect(card.getByRole("button",{name:"提交选择"})).toHaveCount(0);
    await expect(cards.nth(1)).toContainText("海棠");
    await expect(page.getByRole("region",{name:"选择回执"})).toContainText("已提交业务选择");
    await expect(page.getByRole("region",{name:"表单提交内容"})).toHaveCount(0);
    await page.unroute("**/cards/*/responses");
    const second=cards.nth(1);
    await second.getByRole("button",{name:"其他"}).click();
    await second.getByRole("textbox",{name:"补充内容"}).fill("换到下午四点");
    await second.getByRole("button",{name:"提交选择"}).click();
    await expect(second).toContainText("换到下午四点");
    await page.reload();
    await expect(second).toContainText("换到下午四点");
    await expect(card).toContainText("蒲公英");
    // 新浏览器上下文没有页面草稿或旧登录缓存，隔离后端为同一测试用户重新提供身份。
    const fresh=await page.context().browser()!.newContext(mobile?{viewport:{width:390,height:844},hasTouch:true,isMobile:true}:{});
    try {
      const reopened=await fresh.newPage();
      await reopened.addInitScript(id=>sessionStorage.setItem("session-chat.active-thread",id),thread);
      await reopened.goto(page.url());
      const restored=reopened.getByRole("region",{name:"业务选择"});
      await expect(restored.first()).toContainText("蒲公英");
      await expect(restored.nth(1)).toContainText("换到下午四点");
      await expect(restored.getByRole("button",{name:"提交选择"})).toHaveCount(0);
    } finally { await fresh.close(); }
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy();
  });
});

for (const mobile of [false,true]) test.describe(mobile?"H5":"PC",()=>{
  test.use(mobile?{viewport:{width:390,height:844},hasTouch:true,isMobile:true}:{});
  test("P5 同名表单、独立动作、Portal 和会议原卡",async({page})=>{
    const thread="ui-"+Date.now();
    const events:string[]=[];
    const cdp=await page.context().newCDPSession(page);
    await cdp.send("Network.enable");
    cdp.on("Network.eventSourceMessageReceived",event=>events.push(event.data));
    await page.addInitScript(id=>sessionStorage.setItem("session-chat.active-thread",id),thread);
    await page.goto(mobile?"/?view=h5":"/");
    const composer=page.locator("[data-copilotkit] textarea").last();
    async function send(text:string){
      await composer.fill(text);
      if(mobile) await page.getByRole("button",{name:"发送消息",exact:true}).tap();
      else await composer.press("Enter");
    }
    await send("表单验证");
    const left=page.getByPlaceholder("左侧"),right=page.getByPlaceholder("右侧");
    await expect(left).toBeEnabled({timeout:45000});
    await left.fill("季度");
    await right.fill("月度");
    const marker="P5_PRIVATE_"+"x".repeat(600);
    await page.getByPlaceholder("只在原卡显示").fill(marker);
    await send("日报验证");
    await expect(page.getByText("日报已整理",{exact:true})).toBeVisible();
    await page.getByRole("button",{name:mobile?"新对话":"新建对话",exact:true}).first().click();
    await expect(left).toHaveCount(0);
    if (mobile) await page.getByRole("button",{name:"历史",exact:true}).click();
    await page.locator(mobile?".h5-thread":".chat-thread-title").filter({hasText:"表单验证"}).first().click();
    await expect(left).toHaveValue("季度");
    const btn=(name:string)=>page.getByRole("button",{name,exact:true});
    let count=0;
    let replay:{url:string;data:Record<string,unknown>}|undefined;
    await page.route("**/cards/*/responses",async route=>{
      count++;
      replay={url:route.request().url(),data:route.request().postDataJSON()};
      await route.fetch();
      await route.abort();
    });
    await btn("保存条件").click();
    const detail=page.getByRole("region",{name:"已提交内容"});
    await expect(detail.first()).toContainText("季度");
    await expect(detail.first()).toContainText(marker);
    await expect(btn("提交分析")).toHaveCount(0);
    await expect(right).toHaveValue("月度");
    expect(count).toBe(1);
    await page.unroute("**/cards/*/responses");
    const conflict=await page.request.post(replay!.url,{data:{...replay!.data,request_id:crypto.randomUUID(),values:{period:"周"}}});
    expect(conflict.status()).toBe(409);
    expect(await conflict.text()).not.toContain("P5_PRIVATE_");
    await btn("增加数量").click();
    await expect(page.getByText("预算合计：60",{exact:true})).toBeVisible();
    await btn("继续采购").click();
    await expect(detail.filter({hasText:"继续采购"})).toContainText("60");
    await btn("增加数量").click();
    await expect(detail.filter({hasText:"继续采购"})).toContainText("60");
    await page.getByText("请选择",{exact:true}).first().click();
    await page.getByRole("option",{name:"一小时"}).click();
    await btn("右提交").click();
    await expect(detail.filter({hasText:"右提交"})).toContainText("月度");
    await btn("查询可用时间与会议室").click();
    await expect(detail.filter({hasText:"查询会议"})).toContainText("项目讨论");
    // 受理后还要逐轮出队。等四次投影都抵达再刷新，确保核对的是本次 SSE。
    await expect(page.locator(".chat-submission-receipt")).toHaveCount(4,{timeout:90000});
    expect(events.some(e=>e.includes("已提交表单"))).toBeTruthy();
    await page.reload();
    await expect(page.locator(".chat-submission-receipt")).toHaveCount(4);
    expect(await page.locator(".chat-submission-receipt").allTextContents()).not.toEqual(expect.arrayContaining([expect.stringContaining("P5_PRIVATE_")]));
    // 新窗口落在末尾，滚回原消息才会挂载虚拟行并加载授权详情。
    await page.getByLabel("会话消息",{exact:true}).evaluate(el=>{el.scrollTop=0;});
    await expect(detail).toHaveCount(4);
    await expect(detail.first()).toContainText(marker);
    expect(events.join("")).not.toContain("P5_PRIVATE_");
    const fresh=await page.context().browser()!.newContext();
    try {
      const reopened=await fresh.newPage();
      await reopened.addInitScript(id=>sessionStorage.setItem("session-chat.active-thread",id),thread);
      await reopened.goto(page.url());
      await expect(reopened.locator(".chat-submission-receipt")).toHaveCount(4);
      await reopened.getByLabel("会话消息",{exact:true}).evaluate(el=>{el.scrollTop=0;});
      await expect(reopened.getByRole("region",{name:"已提交内容"}).first()).toContainText(marker);
    } finally {await fresh.close();}
  });
});

for (const mobile of [false,true]) test.describe(mobile?"H5":"PC",()=>{
  test.use(mobile?{viewport:{width:375,height:812},hasTouch:true,isMobile:true}:{});
  test("P6 多卡、三项审批与队列同屏，缩小视口后仍能输入",async({page},info)=>{
    await page.addInitScript(theme=>localStorage.setItem("haizhuo.user-theme",theme),mobile?"light":"dark");
    await page.goto(mobile?"/?view=h5":"/");
    const input=page.locator("[data-copilotkit] textarea").last();
    async function send(text:string){
      await input.fill(text);
      if(mobile) await page.getByRole("button",{name:"发送消息",exact:true}).tap();
      else await input.press("Enter");
      await expect(input).toHaveValue("");
    }
    const first=page.waitForRequest(req=>req.method()==="POST" && req.url().endsWith("/inputs"));
    await send("表单验证");
    const id=new URL((await first).url()).pathname.split("/").at(-2)!;
    await expect.poll(()=>page.evaluate(()=>sessionStorage.getItem("session-chat.active-thread"))).toBe(id);

    const left=page.getByPlaceholder("左侧");
    await expect(left).toBeEnabled();
    await left.fill("季度草稿");
    await page.getByPlaceholder("右侧").fill("月度草稿");
    await send("三项审批");
    const panel=page.locator("section.chat-approval:visible");
    await expect(panel).toContainText("1/3");
    await send("第一条补充");
    await send("第二条补充");
    const queue=page.locator("summary").filter({hasText:"已排队 2 条"});
    await expect(queue).toHaveCount(1);
    await queue.click();
    await input.fill("第三条草稿");
    if(mobile) await page.setViewportSize({width:375,height:465});
    await expect(input).toBeFocused();
    await expect(panel).toHaveCount(1);
    await expect(input).toBeInViewport({ratio:1});
    await expect(queue).toBeInViewport();
    await expect(panel.locator("header")).toBeInViewport();
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy();
    await page.screenshot({path:info.outputPath("combo.png")});
    if(mobile) await page.setViewportSize({width:375,height:812});
    await queue.click();
    const scroll=page.getByLabel("会话消息",{exact:true});
    await scroll.evaluate(el=>{el.scrollTop=0;});
    await expect(left).toHaveValue("季度草稿");
    await expect(page.getByPlaceholder("右侧")).toHaveValue("月度草稿");
    await expect(input).toHaveValue("第三条草稿");
    await page.getByRole("button",{name:mobile?"新对话":"新建对话",exact:true}).first().click();
    await expect(panel).toHaveCount(0);
    await expect(input).toHaveValue("");
    await input.fill("新会话草稿");
    await page.goBack();
    await expect(panel).toContainText("1/3");
    await expect(input).toHaveValue("第三条草稿");
    await scroll.evaluate(el=>{el.scrollTop=0;});
    await expect(left).toHaveValue("季度草稿");
    const before=await page.request.get("/api/sessions/"+id+"/cards?messages=none");
    const revision=(await before.json()).interactionRevision;
    await page.reload();
    await expect(panel).toContainText("1/3");
    await expect(queue).toHaveCount(1);
    await scroll.evaluate(el=>{el.scrollTop=0;});
    await expect(left).toBeEnabled();
    await expect(left).toHaveValue("");
    expect((await (await page.request.get("/api/sessions/"+id+"/cards?messages=none")).json()).interactionRevision).toBeGreaterThanOrEqual(revision);
  });
});
