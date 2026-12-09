import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readResult, clearResultReads } from '../src/components/openui/resultReads.ts';
import { readDraft, writeDraft, draftKey, clearUiDrafts } from '../src/components/openui/drafts.ts';
import { checkProgram } from '../src/components/openui/policy.ts';
import { actionMessage } from '../src/components/openui/actions.ts';
function storage() {
  const s = Object.create(null);
  Object.defineProperties(s, { getItem: { value: (k: string) => s[k] ?? null }, setItem: { value: (k: string, v: string) => { s[k] = v; } }, removeItem: { value: (k: string) => { delete s[k]; } } });
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: s }); return s;
}
const source = 'root=Form("conditions",buttons,[field])\nfield=FormControl("内部访问口令",Input("keyword","填写","text"))\nbuttons=Buttons([Button("继续",Action([@ToAssistant("继续")]))])';
test('unapproved keyword/subject values stay in memory for valid Forms', () => {
  const s = storage(); clearUiDrafts(); assert.equal(checkProgram(source).ok, true);
  try {
    for (const name of ['keyword', 'subject']) for (const value of ['SynthPass_7z!', 'person@example.test', '普通规划']) {
      const key = draftKey('u', 't', name + value, 0), state = { conditions: { [name]: { value, componentType: 'input' } } };
      writeDraft(key, { source, state }); assert.deepEqual(readDraft(key, source).state, state);
      assert.ok(!s.getItem(key).includes(value));
    }
  } finally { clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});
test('legacy format2 drops values, preserves submitted marker and unrelated storage', () => {
  const s = storage(); clearUiDrafts(); const key = draftKey('u', 't', 'legacy', 0);
  try {
    writeDraft(key, { source, state: {} }); const record = JSON.parse(s.getItem(key)); clearUiDrafts();
    s.setItem('login', 'untouched'); s.setItem(key + '-unmounted', JSON.stringify({ ...record, format: 2, state: { subject: 'NeverPersist_9!' } })); s.setItem(key, JSON.stringify({ ...record, format: 2, submitted: true, state: { conditions: { keyword: { value: 'SynthPass_7z!' }, subject: { value: 'person@example.test' } } } }));
    const restored = readDraft(key, source); assert.deepEqual(restored.state, {}); assert.equal(restored.submitted, true);
    assert.ok(!s.getItem(key).includes('SynthPass')); assert.ok(!s.getItem(key).includes('example.test'));
    writeDraft(draftKey('u', 't', 'new', 0), { source, state: {} });
    assert.ok(!Object.values(s).join('').includes('NeverPersist_9!'));
    clearUiDrafts(); assert.equal(s.getItem('login'), 'untouched');
  } finally { clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});
test('storage failure, logout and account separation preserve memory and submission', () => {
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, get() { throw Error('unavailable'); } });
  try {
    clearUiDrafts(); const key = draftKey('u', 't', 'm', 0); writeDraft(key, { source, state: { f: { subject: { value: 'ordinary' } } }, submitted: true });
    assert.equal(readDraft(key, source).submitted, true); assert.deepEqual(readDraft(draftKey('other', 't', 'm', 0), source).state, {});
    clearUiDrafts(); assert.equal(readDraft(key, source).submitted, undefined);
  } finally { Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});
function controlled() {
  let c!: ReadableStreamDefaultController<Uint8Array>;
  const response = new Response(new ReadableStream<Uint8Array>({ start(v) { c = v; } }));
  return { response, put: (s: string) => c.enqueue(new TextEncoder().encode(s)), end: () => c.close(), fail: () => c.error(Error('network')) };
}
const tick = () => new Promise(r => setTimeout(r, 0));
for (const cross of [false, true]) test(`interleaved Chinese JSON aggregate budget crossGroup=${cross}`, async () => {
  clearResultReads(); const a = controlled(), b = controlled(); let calls = 0;
  const p = readResult('a', 't', 'a', async () => { calls++; return a.response; });
  assert.equal(p, readResult('a', 't', 'a', async () => { throw Error('dedup'); }));
  const q = readResult(cross ? 'b' : 'a', 't', 'b', async () => b.response); const all = Promise.allSettled([p, q]);
  const chunk = '中'.repeat(200000); a.put('{"text":"' + chunk); b.put('{"text":"' + chunk); await tick();
  a.put(chunk + '"}'); a.end(); b.put(chunk + '"}'); b.end();
  assert.equal((await all).filter(x => x.status === 'fulfilled').length, 1); assert.equal(calls, 1); clearResultReads();
});
for (const failure of ['network', 'json', 'cancel', 'expire']) test(`budget reclaimed after ${failure} and stale completion isolated`, async () => {
  clearResultReads(); const a = controlled(); const p = readResult('a', 't', 'old', async () => a.response); const settled = Promise.allSettled([p]);
  a.put('{"text":"' + '中'.repeat(400000)); await tick();
  if (failure === 'network') a.fail(); else if (failure === 'json') a.end(); else {
    if (failure === 'cancel') clearResultReads('t'); else {
      const now = Date.now; Date.now = () => now() + 300001;
      try { await readResult('a', 't', 'fresh', async () => new Response('{}')); } finally { Date.now = now; }
    }
    try { a.put('"}'); a.end(); } catch { /* cancellation closes the stream */ }
  }
  assert.equal((await settled)[0].status, 'rejected');
  assert.ok(await readResult('b', 'other', 'ok', async () => new Response(JSON.stringify({ text: '中'.repeat(400000) })))); clearResultReads();
});
test('small responses retain two concurrency, queue, four sources and dedup', async () => {
  clearResultReads(); const streams = Array.from({ length: 4 }, controlled); let started = 0;
  const ps = streams.map((s, i) => readResult('a', 't', String(i), async () => { started++; return s.response; }));
  await tick(); assert.equal(started, 2); streams[0].put('{}'); streams[0].end(); await tick(); assert.equal(started, 3);
  for (const s of streams.slice(1)) { s.put('{}'); s.end(); } await Promise.all(ps);
  await assert.rejects(readResult('a', 't', 'fifth', async () => new Response('{}'))); clearResultReads();
});

test('oversize cancels its stream and releases reservation while successful cache stays charged', async () => {
  clearResultReads(); let cancelled = false;
  const tooLarge = new Response(new ReadableStream<Uint8Array>({ start(c) { c.enqueue(new Uint8Array(2097153)); }, cancel() { cancelled = true; } }));
  await assert.rejects(readResult('a','t','big',async()=>tooLarge)); await tick(); assert.equal(cancelled,true);
  await readResult('a','t','ok',async()=>new Response(JSON.stringify({text:'中'.repeat(400000)})));
  await assert.rejects(readResult('b','other','blocked',async()=>new Response(JSON.stringify({text:'中'.repeat(400000)}))));
  clearResultReads('t'); assert.ok(await readResult('b','other','next',async()=>new Response(JSON.stringify({text:'中'.repeat(400000)})))); clearResultReads();
});
test('clear aborts active and queued reads; ignored fetch abort cannot write into new group', async () => {
  clearResultReads(); let release!: (r:Response)=>void;
  const old=readResult('same','t','a',()=>new Promise<Response>(r=>{release=r;}));
  const pending=readResult('same','t','b',signal=>new Promise<Response>((_,reject)=>signal.addEventListener('abort',()=>reject(Error('cancelled')))));
  const queued=readResult('same','t','c',async()=>new Response('{}'));
  // A real fetch rejects on abort. Model that contract for the second active request separately.
  clearResultReads('t'); const q=Promise.allSettled([old,pending,queued]);
  await readResult('same','t','a',async()=>new Response('{}')); release(new Response(JSON.stringify({text:'中'.repeat(400000)})));
  assert.deepEqual((await q).map(r=>r.status),['rejected','rejected','rejected']);
  clearResultReads();
});

test('bounded slider and multi-select values survive an in-memory remount without persistence', () => {
  const s = storage(); clearUiDrafts();
  try {
    const key = draftKey('u', 't', 'collections', 0);
    const state = { conditions: { quantity: { value: [6], componentType: 'Slider' },
      choices: { value: ['alpha', 'beta'], componentType: 'Chips' } } };
    writeDraft(key, { source, state });
    assert.deepEqual(readDraft(key, source).state, state);
    assert.ok(!s.getItem(key).includes('alpha'));
    clearUiDrafts();
    assert.deepEqual(readDraft(key, source).state, {});
  } finally { clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});

test('in-memory draft values and submitted markers expire at the same 24-hour boundary', () => {
  const s = storage(); clearUiDrafts(); const now = Date.now;
  let time = now(); Date.now = () => time;
  try {
    s.setItem('login', 'untouched');
    const key = draftKey('u', 't', 'expires', 0), state = { conditions: { keyword: { value: 'memory-only' } } };
    writeDraft(key, { source, state, submitted: true });
    time += 24 * 3600_000 - 1;
    assert.deepEqual(readDraft(key, source).state, state);
    time++;
    assert.deepEqual(readDraft(key, source), { source, state: {} });
    assert.equal(s.getItem(key), null); assert.equal(s.getItem('login'), 'untouched');
  } finally { Date.now = now; clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});

test('collection draft recovery rejects partial, nested and oversized selections', () => {
  const s = storage(); clearUiDrafts(); const key = draftKey('u', 't', 'bounded-collections', 0);
  try {
    for (const value of [['valid', NaN], [['nested']], [{ source: 'not a form scalar' }],
      Array.from({ length: 1001 }, () => 'x'), Array.from({ length: 10 }, () => '中'.repeat(2000))]) {
      writeDraft(key, { source, state: { conditions: { choices: { value, componentType: 'Chips' } } } });
      const recovered = readDraft(key, source).state;
      assert.equal((recovered.conditions as Record<string, unknown> | undefined)?.choices, undefined);
      assert.ok(!s.getItem(key).includes('valid'));
    }
  } finally { clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});

test('memory TTL remains enforced when sessionStorage is unavailable', () => {
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, get() { throw Error('unavailable'); } });
  clearUiDrafts(); const now = Date.now; let time = now(); Date.now = () => time;
  try {
    const key = draftKey('u', 't', 'no-storage-expiry', 0);
    writeDraft(key, { source, state: { form: { value: ['alpha'] } } });
    assert.deepEqual(readDraft(key, source).state, { form: { value: ['alpha'] } });
    time += 24 * 3600_000;
    assert.deepEqual(readDraft(key, source).state, {});
  } finally { Date.now = now; clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});

test('official untyped field envelopes still submit scalar values after memory recovery', () => {
  const s = storage(); clearUiDrafts();
  try {
    const key = draftKey('u', 't', 'official-envelope', 0);
    writeDraft(key, { source, state: { conditions: { quantity: { value: [6], componentType: undefined },
      keyword: { value: 'ordinary', componentType: undefined } } } });
    const formState = readDraft(key, source).state;
    const message = actionMessage({ type: 'continue_conversation', humanFriendlyMessage: '继续', formName: 'conditions', formState });
    assert.deepEqual(JSON.parse(message.split('\n\n')[1]!).form, { quantity: [6], keyword: 'ordinary' });
    assert.ok(!s.getItem(key).includes('ordinary'));
  } finally { clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});

test('clearing one answer result group cancels only its requests in the same thread', async () => {
  clearResultReads(); const a = controlled(), b = controlled(); let keptSignal!: AbortSignal;
  const old = readResult('old-answer', 'same-thread', 'call', async () => a.response);
  const kept = readResult('other-answer', 'same-thread', 'call', async signal => { keptSignal = signal; return b.response; });
  const settled = Promise.allSettled([old, kept]);
  a.put('{"part":"' + '中'.repeat(400000)); await tick();
  // The second argument scopes disposal to the replaced/unmounted answer.
  Reflect.apply(clearResultReads, undefined, ['same-thread', 'old-answer']);
  assert.equal(keptSignal.aborted, false);
  b.put('{"kept":true}'); b.end();
  const result = await settled;
  assert.equal(result[0].status, 'rejected'); assert.equal(result[1].status, 'fulfilled');
  assert.ok(await readResult('new-answer','same-thread','new',async()=>new Response(JSON.stringify({ text:'中'.repeat(400000) }))));
  clearResultReads();
});

test('official calendar dates and ranges survive memory remount and submit the selected local days', () => {
  const s = storage(); clearUiDrafts(); const key = draftKey('u', 't', 'dates', 0);
  try {
    const single = new Date(2027,0,2), from = new Date(2027,0,3), to = new Date(2027,0,5);
    const state = { conditions: { day: { value: single, componentType: undefined },
      period: { value: { from, to }, componentType: undefined } } };
    writeDraft(key, { source, state }); const restored = readDraft(key, source).state;
    assert.deepEqual(restored, state);
    const message = actionMessage({ type:'continue_conversation',humanFriendlyMessage:'继续',formName:'conditions',formState:restored });
    assert.deepEqual(JSON.parse(message.split('\n\n')[1]!).form, { day:'2027-01-02',period:{from:'2027-01-03',to:'2027-01-05'} });
    assert.ok(!s.getItem(key).includes('2027')); assert.ok(!s.getItem(key).includes('period'));
  } finally { clearUiDrafts(); Reflect.deleteProperty(globalThis, 'sessionStorage'); }
});

test('date normalization is limited to form fields and never executes custom serialization', () => {
  const event = { type:'continue_conversation',humanFriendlyMessage:'继续',formName:'f' } as const;
  const date = new Date(2027,0,2);
  assert.equal(JSON.parse(actionMessage({ ...event, formState:{f:{date:{value:date,componentType:undefined}}} }).split('\n\n')[1]!).form.date, '2027-01-02');
  assert.throws(()=>actionMessage({...event,params:{context:{date}}}));
  assert.throws(()=>actionMessage({...event,formState:{f:{date:{value:new Date(NaN),componentType:undefined}}}}));
  let called = false; const custom = new Date(); custom.toJSON = () => { called = true; return 'unexpected'; };
  assert.throws(()=>actionMessage({...event,formState:{f:{date:{value:custom,componentType:undefined}}}}));
  assert.equal(called,false);
});
