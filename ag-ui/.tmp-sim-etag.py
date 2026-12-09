import json, urllib.request, urllib.error
BASE='http://127.0.0.1:8091'
READER='dev-agent-reader-token'

def get(inm=None):
    h={'X-Agent-Token': READER}
    if inm:
        h['If-None-Match'] = f'"{inm}"'
    req=urllib.request.Request(BASE+'/api/agent/snapshot/current', headers=h)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            body=json.loads(r.read().decode())
            return r.status, r.headers.get('ETag'), body['snapshotId'], len(body.get('tools',[])), body.get('etag')
    except urllib.error.HTTPError as e:
        raw=e.read().decode()
        body=json.loads(raw) if raw else None
        sid=body.get('snapshotId') if isinstance(body,dict) else None
        return e.code, e.headers.get('ETag'), sid, (len(body.get('tools',[])) if isinstance(body,dict) else None), (body.get('etag') if isinstance(body,dict) else None)

st,http,sid,n,fp=get()
print('current', st, 'http', http, 'sid', sid, 'tools', n, 'fp', fp)
st2,http2,sid2,n2,fp2=get('snap_82e0de5665e34296bf3f2fe26d8cebe9')
print('inm_old', st2, 'http', http2, 'sid', sid2, 'tools', n2)
st3,http3,sid3,n3,fp3=get(sid)
print('inm_cur', st3, 'http', http3, 'sid', sid3)
