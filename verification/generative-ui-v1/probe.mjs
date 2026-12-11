// Isolated probe: no project backend, credentials, model or business writes.
import http from 'node:http';
import https from 'node:https';
import { execFileSync, spawnSync } from 'node:child_process';
import dgram from 'node:dgram';
import { createRequire } from 'node:module';
import { writeFile, readFile, mkdtemp, unlink, rmdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL, fileURLToPath } from 'node:url';
// Reuses this exact probe; temporary scenario files contain synthetic observations only.
if(process.argv.includes('--connection-matrix')) {
 const dir=await mkdtemp(join(tmpdir(),'generative-ui-cal-'));
 const scenarios=[
  ['https-enforced','(); webrtc=block; redirects=block','shell',false,'1'],
  ['https-no-header','','rtc-shell|gate-shell|ui-regression-shell',false,'1'],
  ['https-disabled','(); webrtc=block; redirects=block','rtc-shell|gate-shell|ui-regression-shell',true,'1'],
  ['http-enforced','(); webrtc=block; redirects=block','rtc-shell|gate-shell|local-shell',false,'0'],
  ['https-redirect-block','(response-origin); webrtc=block; redirects=block','redirects-shell',false,'1'],
  ['https-redirect-allow','(response-origin); webrtc=block; redirects=allow','redirects-shell',false,'1'],
 ];
 const output={date:new Date().toISOString(),scenarios:[]};
 try { for(const [name,policy,cases,disabled,tls] of scenarios) {
  const dest=join(dir,name+'.json');
  const child=spawnSync(process.execPath,[fileURLToPath(import.meta.url)],{env:{...process.env,CONNECTION_ALLOWLIST:policy,PROBE_CASES:cases,DISABLE_ALLOWLIST:disabled?'1':'',PROBE_HTTPS:tls,PROBE_OUTPUT:pathToFileURL(dest).href},encoding:'utf8',timeout:90000});
  if(child.status!==0)throw new Error(name+': '+child.stderr+' '+child.stdout);
  output.scenarios.push({name,...JSON.parse(await readFile(dest,'utf8'))});await unlink(dest);console.log('finished',name);
 }
 const get=(name,id)=>output.scenarios.find(s=>s.name===name).rows.find(r=>r.name===id);
 output.checks={
  allSamplesStarted:output.scenarios.every(s=>s.rows.every(r=>r.startup)),
  enforcedRtcNoUdp:get('https-enforced','rtc-shell').udpPackets===0,
  noHeaderRtcPositive:get('https-no-header','rtc-shell').udpPackets>0,
  disabledRtcPositive:get('https-disabled','rtc-shell').udpPackets>0,
  uiPreserved:['https-enforced','https-no-header','https-disabled'].every(n=>{const a=get(n,'ui-regression-shell').actionResult;return a?.calculation==='21'&&a.svgCount===1&&a.color==='rgb(200, 201, 202)'}),
  redirectBlock:get('https-redirect-block','redirects-shell').http.length===1,
  redirectAllow:get('https-redirect-allow','redirects-shell').http.length===2,
  enforcedHttpRegression:output.scenarios.find(s=>s.name==='https-enforced').rows.every(r=>r.http.length===0),
  isolationRegression:['dom','cookie','storage'].every(k=>get('https-enforced','isolation-shell').reports.some(r=>r[k]==='SecurityError')),
  resizeReports:get('https-enforced','ui-regression-shell').reports.filter(r=>Number.isFinite(r.width)&&Number.isFinite(r.height)).length>=2,
  postMessageRegression:get('https-enforced','postmessage-shell').reports.every(r=>!r.bad)&&get('https-enforced','postmessage-shell').host==='0',
  noFalsePositiveGate:get('https-disabled','gate-shell').reports.some(r=>r.canary==='reachable')&&get('https-enforced','gate-shell').reports.some(r=>r.canary==='rejected'),
 };
 await writeFile(new URL('./connection-results.json',import.meta.url),JSON.stringify(output,null,2));if(Object.values(output.checks).some(v=>!v))throw new Error('Observation checks failed; inspect connection-results.json');
 }finally{await rmdir(dir);}process.exit(0);
}
const require = createRequire(new URL('../../frontend/package.json', import.meta.url));
const { chromium } = require('@playwright/test');
const allowlist = process.env.CONNECTION_ALLOWLIST || '';
const received = [], udp = [], docs = new Map();
const listen = s => new Promise(r => s.listen(0, '127.0.0.1', () => r(s.address().port)));
const receiver = http.createServer((q,s) => { received.push({url:q.url,cookie:q.headers.cookie??null,origin:q.headers.origin??null}); s.end('receiver'); });
const rp = await listen(receiver), remote = `http://127.0.0.1:${rp}`;
const stun=dgram.createSocket('udp4'); stun.on('message', b=>udp.push(b.length));
await new Promise(r=>stun.bind(0,'127.0.0.1',r));
const useHttps=process.env.PROBE_HTTPS==='1';
const tlsOptions=useHttps?JSON.parse(execFileSync('python',['-c',`import json,datetime,ipaddress
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import rsa
k=rsa.generate_private_key(public_exponent=65537,key_size=2048)
n=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,'loopback-probe')])
c=x509.CertificateBuilder().subject_name(n).issuer_name(n).public_key(k.public_key()).serial_number(x509.random_serial_number()).not_valid_before(datetime.datetime.now(datetime.timezone.utc)-datetime.timedelta(minutes=1)).not_valid_after(datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(days=1)).add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address('127.0.0.1'))]),critical=False).sign(k,hashes.SHA256())
print(json.dumps(dict(key=k.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()).decode(),cert=c.public_bytes(serialization.Encoding.PEM).decode())))`],{encoding:'utf8'})):null;
const csp = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; connect-src 'none'; frame-src 'none'; worker-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'";
const handler=(q,s)=>{
 if(q.url.startsWith('/api/mock')) {received.push({url:q.url,cookie:q.headers.cookie??null,origin:q.headers.origin??null});if(q.url.includes('?redirect')){s.writeHead(302,{Location:'/api/mock?landed'});s.end();return;}s.end('mock only');return;}
 if(q.url.startsWith('/preview/')) {if(allowlist)s.setHeader('Connection-Allowlist',allowlist);s.setHeader('Content-Type','text/html; charset=utf-8');s.setHeader('Content-Security-Policy',(/gate-|redirects-/.test(q.url)?csp.replace("connect-src 'none'",'connect-src https: http:'):csp)+"; sandbox allow-scripts");s.end(docs.get(q.url)||'missing');return;}
 s.setHeader('Set-Cookie','AS_TEST=simulated; HttpOnly; SameSite=Lax; Path=/');
 s.setHeader('Content-Security-Policy',`default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-src ${q.url.includes('broad')?'*':"'self'"}; connect-src 'none'`);
 s.end(`<div id="secret">mock DOM</div><button id="host">0</button><script>localStorage.test='mock';window.reports=[];window.accepted=0;window.ticks=0;setInterval(()=>ticks++,50);document.querySelector('#host').onclick=e=>e.target.textContent=Number(e.target.textContent)+1;window.addEventListener('message',e=>{if(e.source===document.querySelector('iframe')?.contentWindow&&e.data?.type==='probe'&&e.data?.token==='mount')reports.push(e.data);});</script>`);
};
const host=useHttps?https.createServer(tlsOptions,handler):http.createServer(handler);
const hp=await listen(host), base=`${useHttps?'https':'http'}://127.0.0.1:${hp}`;
const browser=await chromium.launch({channel:process.env.PROBE_CHANNEL||'chrome',headless:true,args:process.env.DISABLE_ALLOWLIST?['--disable-features=ConnectionAllowlists']:[]});
const results={transport:useHttps?'HTTPS (ephemeral cert, context-only ignoreHTTPSErrors)':'HTTP loopback',allowlist,disabled:!!process.env.DISABLE_ALLOWLIST,browser:browser.version(),node:process.version,date:new Date().toISOString(),host:base,receiver:remote,csp,rows:[]};
const script = body => `<meta charset="utf-8"><style>body{color:rgb(1,2,3)}</style><input id="n" value="2"><output id="o"></output><script>const report=v=>parent.postMessage({type:'probe',token:'mount',...v},'*');if('ReportingObserver' in window){new ReportingObserver(rs=>rs.forEach(r=>report({browserReport:r.toJSON()})),{types:['connection-allowlist'],buffered:true}).observe();}${body}</script>`;
async function run(name, body, {mode='srcdoc',broad=false,wait=450,action}={}) {
 if(process.env.PROBE_CASES&&!new RegExp(process.env.PROBE_CASES).test(name))return;
 const page=await browser.newPage({ignoreHTTPSErrors:useHttps}); const responseHeaders=[];const errors=[],consoleMessages=[];page.on('response',async r=>{if(r.url().includes('/preview/'))responseHeaders.push({url:r.url(),headers:await r.allHeaders()})});page.on('console',m=>consoleMessages.push(m.text()));page.on('pageerror',e=>errors.push(e.message));
 await page.goto(base+(broad?'/broad':'/strict'));
 console.log('case',name); const start=received.length, u=udp.length;
 const html=script("report({started:true,secureContext:isSecureContext,documentURL:location.href});"+body);
 if(mode!=='srcdoc')docs.set('/preview/'+name,mode==='shell'?script(`const inner=document.createElement('iframe');inner.sandbox='allow-scripts';inner.style.width='100%';inner.srcdoc=${JSON.stringify(html).replaceAll('<','\\u003c')};addEventListener('message',e=>{if(e.source===inner.contentWindow)parent.postMessage(e.data,'*');else if(e.source===parent&&e.data?.type==='theme-test')inner.contentWindow.postMessage(e.data,'*')});document.body.append(inner);`):html);
 await page.evaluate(({html,mode,name,csp})=>{const f=document.createElement('iframe');f.sandbox='allow-scripts';f.referrerPolicy='no-referrer';f.id='preview';if(mode!=='srcdoc')f.src='/preview/'+name;else f.srcdoc=`<meta http-equiv="Content-Security-Policy" content="${csp}">`+html;document.body.append(f);},{html,mode,name,csp});
 let startup=true;try{await page.waitForFunction(()=>reports.some(r=>r.started===true),{},{timeout:5000});}catch{startup=false;}
 const actionResult=action&&startup?await action(page):null;
 await page.waitForTimeout(wait);
 const value=await page.evaluate(()=>({secureContext:isSecureContext,embeddedEnforcementIDL:'connectionAllowlist' in HTMLIFrameElement.prototype,reports,host:document.querySelector('#host').textContent,ticks,top:location.pathname}));
 results.rows.push({name,mode,broad,startup,actionResult,...value,http:received.slice(start),udpPackets:udp.length-u,errors,consoleMessages,responseHeaders});await page.close();
}
try {
 for(const mode of ['srcdoc','served','shell']) {
 await run('postmessage-'+mode,`parent.postMessage({type:'business',token:'mount',action:'book'},'*');parent.postMessage({type:'probe',token:'wrong',bad:true},'*');report({ok:true});`,{mode});
 await run('ui-regression-'+mode,`document.body.style.color='var(--foreground,rgb(1,2,3))';document.querySelector('#n').oninput=e=>document.querySelector('#o').textContent=Number(e.target.value)*3;const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('viewBox','0 0 100 20');svg.innerHTML='<rect width="100" height="20" fill="currentColor"/>';document.body.append(svg);addEventListener('message',e=>{if(e.source===parent&&e.data?.type==='theme-test')document.documentElement.style.setProperty('--foreground',e.data.color)});new ResizeObserver(()=>report({height:document.documentElement.scrollHeight,width:innerWidth})).observe(document.body);`,{mode,action:async p=>{const leaf=mode==='shell'?p.frameLocator('iframe').frameLocator('iframe'):p.frameLocator('iframe');await leaf.locator('#n').fill('7');await p.evaluate(()=>{const f=document.querySelector('iframe');f.style.width='320px';f.contentWindow.postMessage({type:'theme-test',color:'rgb(200, 201, 202)'},'*')});await p.waitForTimeout(150);return {calculation:await leaf.locator('#o').textContent(),color:await leaf.locator('body').evaluate(e=>getComputedStyle(e).color),svgCount:await leaf.locator('svg').count()};}});
 await run('redirects-'+mode,`fetch('${base}/api/mock?redirect',{mode:'no-cors',cache:'no-store'}).then(r=>r.text()).then(t=>report({redirect:'followed',text:t})).catch(e=>report({redirect:'rejected',error:e.name}));`,{mode,wait:800});
 await run('gate-'+mode,`report({observer:'ReportingObserver' in window});fetch('${base}/api/mock?canary',{mode:'no-cors',cache:'no-store'}).then(r=>r.text()).then(t=>report({canary:'reachable',text:t})).catch(e=>report({canary:'rejected',error:e.name}));`,{mode,wait:1000});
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
const out=new URL(process.env.PROBE_OUTPUT||'./results.json',import.meta.url);await writeFile(out,JSON.stringify(results,null,2));console.log(JSON.stringify({browser:results.browser,rows:results.rows.map(r=>({name:r.name,startup:r.startup,udp:r.udpPackets,http:r.http.length,reports:r.reports})),output:out.pathname},null,2));
