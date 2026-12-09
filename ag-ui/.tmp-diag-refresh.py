#!/usr/bin/env python3
import json, time, urllib.request, urllib.error, http.cookiejar

AGUI='http://127.0.0.1:8087'
GOV='http://127.0.0.1:8091'
READER='dev-agent-reader-token'
ADMIN='dev-admin-token'
TENANT='tenant-a'
cj=http.cookiejar.CookieJar()
op=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))

def http(method, url, headers=None, body=None, cookie=False):
    data=None; hdr=dict(headers or {})
    if body is not None:
        data=json.dumps(body).encode(); hdr.setdefault('Content-Type','application/json')
    r=urllib.request.Request(url, data=data, headers=hdr, method=method)
    openf=op.open if cookie else urllib.request.urlopen
    try:
        with openf(r, timeout=60) as resp:
            raw=resp.read().decode()
            return resp.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        raw=e.read().decode()
        try: return e.code, json.loads(raw)
        except: return e.code, raw

def info():
    st, body = http('GET', AGUI+'/agui/run/info', cookie=True)
    g=body.get('governance',{})
    print(json.dumps({'status':st, **{k:g.get(k) for k in ['snapshotId','registeredTools','adoptedEtag','lastRefreshAt','lastRefreshFailure','autoRefreshEnabled','pollIntervalSeconds']}}, ensure_ascii=False))
    return g

print('LOGIN', http('POST', AGUI+'/api/auth/login', body={'phone':'13636528157','password':'13636528157'}, cookie=True)[0])
print('BEFORE')
before=info()
st, cur = http('GET', GOV+'/api/agent/snapshot/current', headers={'X-Agent-Token':READER})
tool_uri=cur['tools'][0]['uri']
print('GOV', cur['snapshotId'], 'tools', len(cur['tools']))
st, grants = http('GET', f'{GOV}/api/admin/tenants/{TENANT}/grants?appId=default&subject=agent-reader', headers={'X-Admin-Token':ADMIN,'X-Tenant-Id':TENANT})
gid=next(g['id'] for g in grants if g.get('toolUri')==tool_uri)
print('REVOKE', http('DELETE', f'{GOV}/api/admin/tenants/{TENANT}/grants/{gid}', headers={'X-Admin-Token':ADMIN,'X-Tenant-Id':TENANT})[0])
st, empty = http('GET', GOV+'/api/agent/snapshot/current', headers={'X-Agent-Token':READER})
print('GOV_EMPTY', empty['snapshotId'], 'tools', len(empty['tools']))
print('WAIT 70s for poll...')
for i in range(14):
    time.sleep(5)
    print(f'-- t={(i+1)*5}s')
    info()
