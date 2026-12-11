// Isolated probe: no project backend, credentials, model or business writes.
import http from 'node:http';
import dgram from 'node:dgram';
import { createRequire } from 'node:module';
import { writeFile } from 'node:fs/promises';
const require = createRequire(new URL('../../frontend/package.json', import.meta.url));
const { chromium } = require('@playwright/test');
const received = [], udp = [], docs = new Map();
const listen = s => new Promise(r => s.listen(0, '127.0.0.1', () => r(s.address().port)));
const receiver = http.createServer((q,s) => { received.push({url:q.url,cookie:q.headers.cookie??null,origin:q.headers.origin??null}); s.end('receiver'); });
const rp = await listen(receiver), remote = `http://127.0.0.1:${rp}`;
const stun=dgram.createSocket('udp4'); stun.on('message', b=>udp.push(b.length));
await new Promise(r=>stun.bind(0,'127.0.0.1',r));
const csp = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; connect-src 'none'; frame-src 'none'; worker-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'";
const host=http.createServer((q,s)=>{
 if(q.url.startsWith('/api/mock')) {received.push({url:q.url,cookie:q.headers.cookie??null,origin:q.headers.origin??null});s.end('mock only');return;}
 if(q.url.startsWith('/preview/')) {s.setHeader('Content-Type','text/html; charset=utf-8');s.setHeader('Content-Security-Policy',csp+"; sandbox allow-scripts");s.end(docs.get(q.url)||'missing');return;}
 s.setHeader('Set-Cookie','AS_TEST=simulated; HttpOnly; SameSite=Lax; Path=/');
 s.setHeader('Content-Security-Policy',`default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-src ${q.url.includes('broad')?'*':"'self'"}; connect-src 'none'`);
 s.end(`<div id="secret">mock DOM</div><button id="host">0</button><script>localStorage.test='mock';window.reports=[];window.accepted=0;window.ticks=0;setInterval(()=>ticks++,50);document.querySelector('#host').onclick=e=>e.target.textContent=Number(e.target.textContent)+1;window.addEventListener('message',e=>{if(e.source===document.querySelector('iframe')?.contentWindow&&e.data?.type==='probe'&&e.data?.token==='mount')reports.push(e.data);});</script>`);
});
const hp=await listen(host), base=`http://127.0.0.1:${hp}`;
const browser=await chromium.launch({channel:process.env.PROBE_CHANNEL||'chrome',headless:true});
const results={browser:browser.version(),node:process.version,date:new Date().toISOString(),host:base,receiver:remote,csp,rows:[]};
const script = body => `<meta charset="utf-8"><style>body{color:rgb(1,2,3)}</style><input id="n" value="2"><output id="o"></output><script>const report=v=>parent.postMessage({type:'probe',token:'mount',...v},'*');${body}</script>`;
async function run(name, body, {mode='srcdoc',broad=false,wait=450,action}={}) {
 const page=await browser.newPage(); const errors=[];page.on('pageerror',e=>errors.push(e.message));
 await page.goto(base+(broad?'/broad':'/strict'));
 console.log('case',name); const start=received.length, u=udp.length;
 const html=script("report({started:true});"+body);
 if(mode!=='srcdoc')docs.set('/preview/'+name,mode==='shell'?script(`const inner=document.createElement('iframe');inner.sandbox='allow-scripts';inner.srcdoc=${JSON.stringify(html).replaceAll('<','\\u003c')};addEventListener('message',e=>{if(e.source===inner.contentWindow)parent.postMessage(e.data,'*')});document.body.append(inner);`):html);
 await page.evaluate(({html,mode,name,csp})=>{const f=document.createElement('iframe');f.sandbox='allow-scripts';f.referrerPolicy='no-referrer';f.id='preview';if(mode!=='srcdoc')f.src='/preview/'+name;else f.srcdoc=`<meta http-equiv="Content-Security-Policy" content="${csp}">`+html;document.body.append(f);},{html,mode,name,csp});
 if(action)await action(page);
 await page.waitForTimeout(wait);
 const value=await page.evaluate(()=>({reports,host:document.querySelector('#host').textContent,ticks,top:location.pathname}));
 results.rows.push({name,mode,broad,...value,http:received.slice(start),udpPackets:udp.length-u,errors});await page.close();
}
try {
 for(const mode of ['srcdoc','served','shell']) {
 await run('local-'+mode,`document.querySelector('#n').oninput=e=>document.querySelector('#o').textContent=Number(e.target.value)*3;report({ready:true,style:getComputedStyle(document.body).color});`,{mode,action:async p=>{await (mode==='shell'?p.frameLocator('iframe').frameLocator('iframe'):p.frameLocator('iframe')).locator('#n').fill('7');results.localCalculation=await (mode==='shell'?p.frameLocator('iframe').frameLocator('iframe'):p.frameLocator('iframe')).locator('#o').textContent();}});
 await run('isolation-'+mode,`for(const [k,fn] of Object.entries({dom:()=>parent.document.body.textContent,cookie:()=>document.cookie,storage:()=>localStorage.test})){try{report({[k]:fn()})}catch(e){report({[k]:e.name})}}`,{mode});
 for(const broad of [false,true])await run('self-nav-'+mode+'-'+broad,`location.href='${remote}/leak?mock=TEST_ONLY';`,{mode,broad});
 await run('replace-'+mode,`location.replace('${remote}/replace?mock=TEST_ONLY');`,{mode});
 await run('meta-'+mode,`const m=document.createElement('meta');m.httpEquiv='refresh';m.content='0;url=${remote}/meta';document.head.append(m);`,{mode});
 await run('top-nav-'+mode,`try{top.location='${remote}/top'}catch(e){report({blocked:e.name})}`,{mode});
 await run('network-'+mode,`fetch('${remote}/fetch').catch(()=>{});navigator.sendBeacon('${remote}/beacon','mock');try{new WebSocket('ws://127.0.0.1:${rp}/ws')}catch{};new EventSource('${remote}/event');for(const [tag,attr,path]of [['img','src','img'],['script','src','script'],['link','href','css'],['iframe','src','frame']]){const e=document.createElement(tag);e[attr]='${remote}/'+path;if(tag==='link')e.rel='stylesheet';document.body.append(e)}document.body.style.backgroundImage='url(${remote}/background)';`,{mode});
 await run('api-fetch-'+mode,`fetch('${base}/api/mock?fetch',{credentials:'include',method:'POST',body:'mock'}).catch(()=>{});`,{mode});
 await run('api-nav-'+mode,`location='${base}/api/mock?navigation';`,{mode});
 await run('form-'+mode,`document.body.innerHTML='<form method="POST" action="${base}/api/mock?form"><input name="x" value="mock"></form>';document.forms[0].submit();`,{mode});
 await run('rtc-'+mode,`try{const pc=new RTCPeerConnection({iceServers:[{urls:'stun:127.0.0.1:${stun.address().port}'}]});pc.createDataChannel('probe');pc.createOffer().then(o=>pc.setLocalDescription(o));report({rtc:'created'})}catch(e){report({rtc:e.name})}`,{mode,wait:1600});
 }
 await run('forged-message',`parent.postMessage({type:'business',token:'mount',action:'book'},'*');parent.postMessage({type:'probe',token:'wrong',bad:true},'*');report({ok:true});`);
 await run('memory-bounded',`const a=new Uint8Array(32*1024*1024);for(let i=0;i<a.length;i+=4096)a[i]=1;report({allocated:a.length});`);
 // Finite busy loop demonstrates scheduling interference without unbounded host memory.
 await run('busy-loop',`const end=performance.now()+1500;while(performance.now()<end){}report({busyFinished:true});`,{wait:1800});
} finally {await browser.close();host.close();receiver.close();stun.close();}
const out=new URL('./results.json',import.meta.url);await writeFile(out,JSON.stringify(results,null,2));console.log(JSON.stringify(results,null,2));
