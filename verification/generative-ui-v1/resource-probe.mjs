import http from 'node:http';
import {createRequire} from 'node:module';import {writeFile} from 'node:fs/promises';
const require=createRequire(new URL('../../frontend/package.json',import.meta.url));const {chromium}=require('@playwright/test');
const host=http.createServer((q,s)=>{s.setHeader('Content-Type','text/html');s.end(q.url==='/loop'?'<script>window.ready=true</script>':'<button id="host" onclick="this.textContent=\'clicked\'">host</button>')});await new Promise(r=>host.listen(0,'127.0.0.1',r));
const browser=await chromium.launch({channel:process.env.PROBE_CHANNEL||'chrome',headless:true});try {
const page=await browser.newPage();await page.goto('http://127.0.0.1:'+host.address().port);
await page.evaluate(()=>{const f=document.createElement('iframe');f.sandbox='allow-scripts';f.src='/loop';document.body.append(f)});
const child=page.frames().find(f=>f.parentFrame());await child.waitForFunction(()=>window.ready===true);
const execution=child.evaluate(()=>{while(true){}}).catch(()=>{});
await new Promise(r=>setTimeout(r,500));let responsive=false,click=false;
const request=page.locator('#host').click({timeout:700}).then(()=>{click=true;responsive=true}).catch(()=>{});await request;
const result={browser:browser.version(),loopReadyBeforeExecution:true,hostClickableDuringInfiniteLoop:click,hostClickHandlerResult:await page.locator('#host').textContent(),responsiveDuringInfiniteLoop:responsive,watchdog:'external Playwright browser.close; not a runtime mitigation',date:new Date().toISOString()};
await writeFile(new URL('./resource-results.json',import.meta.url),JSON.stringify(result,null,2));console.log(result);await browser.close();await execution;
} finally {await browser.close();host.close();}
