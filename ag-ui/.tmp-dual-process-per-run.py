#!/usr/bin/env python3
# -*- coding: utf-8 -*-
import json, time, urllib.request, urllib.error, http.cookiejar

AGUI = "http://127.0.0.1:8087"
GOV = "http://127.0.0.1:8091"
READER = "dev-agent-reader-token"
ADMIN = "dev-admin-token"
TENANT = "tenant-a"
EV = []

def log(m):
    print(m, flush=True)
    EV.append(m)

def call(method, url, headers=None, body=None, opener=None):
    data = None
    hdrs = dict(headers or {})
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    r = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    openf = opener.open if opener else urllib.request.urlopen
    try:
        with openf(r, timeout=60) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, raw

cj = http.cookiejar.CookieJar()
op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
st, body = call("POST", AGUI + "/api/auth/login", body={"phone": "13636528157", "password": "13636528157"}, opener=op)
log(f"loginA={st} userId={(body or {}).get('userId')}")

st, info = call("GET", AGUI + "/agui/run/info", opener=op)
g = (info or {}).get("governance", {})
adopted = g.get("snapshotId")
log(f"info_before snapshotId={adopted} tools={g.get('registeredTools')} lastFail={g.get('lastRefreshFailure')}")

st, cur = call("GET", GOV + "/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
tool_uri = cur["tools"][0]["uri"]
card_id = cur["tools"][0]["cardId"]
old_snap = cur["snapshotId"]
log(f"gov_before={old_snap} tools={[t['name'] for t in cur['tools']]}")

st, grants = call(
    "GET",
    f"{GOV}/api/admin/tenants/{TENANT}/grants?appId=default&subject=agent-reader",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
)
gid = next(x["id"] for x in grants if x.get("toolUri") == tool_uri)
rev = call(
    "DELETE",
    f"{GOV}/api/admin/tenants/{TENANT}/grants/{gid}",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
)[0]
log(f"revoke_status={rev}")
st, empty = call("GET", GOV + "/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
empty_snap = empty["snapshotId"]
log(f"gov_empty={empty_snap} tools={len(empty['tools'])}")

st, inv = call(
    "POST",
    GOV + "/api/agent/invoke",
    headers={"X-Agent-Token": READER},
    body={"uri": tool_uri, "snapshotId": old_snap, "arguments": {"ticket_id": "T-1"}},
)
log(f"old_invoke status={st} code={(inv or {}).get('code')}")

t0 = time.time()
adopted_empty = None
while time.time() - t0 < 95:
    st, info = call("GET", AGUI + "/agui/run/info", opener=op)
    g = (info or {}).get("governance", {})
    log(f"poll_revoke t={time.time()-t0:.0f}s snap={g.get('snapshotId')} tools={g.get('registeredTools')}")
    tools = g.get("registeredTools")
    if g.get("snapshotId") == empty_snap or tools in ([], None) or "get_ticket" not in str(tools):
        if tools in ([], None) or "get_ticket" not in str(tools):
            adopted_empty = g.get("snapshotId")
            break
    time.sleep(2)
log(f"RESULT_REVOKE adopted={adopted_empty} ms={(time.time()-t0)*1000:.0f}")

st, _ = call(
    "POST",
    f"{GOV}/api/admin/tenants/{TENANT}/grants",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
    body={"appId": "default", "subject": "agent-reader", "toolUri": tool_uri},
)
log(f"regrant={st}")
st, rec = call("GET", GOV + "/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
rec_snap = rec["snapshotId"]
log(f"gov_recovered={rec_snap} tools={[t['name'] for t in rec['tools']]}")
t1 = time.time()
adopted_rec = None
while time.time() - t1 < 95:
    st, info = call("GET", AGUI + "/agui/run/info", opener=op)
    g = (info or {}).get("governance", {})
    log(f"poll_grant t={time.time()-t1:.0f}s snap={g.get('snapshotId')} tools={g.get('registeredTools')}")
    if g.get("snapshotId") == rec_snap or (g.get("registeredTools") and "get_ticket" in str(g.get("registeredTools"))):
        adopted_rec = g.get("snapshotId")
        break
    time.sleep(2)
log(f"RESULT_GRANT adopted={adopted_rec} ms={(time.time()-t1)*1000:.0f}")

call(
    "POST",
    f"{GOV}/api/admin/tenants/{TENANT}/mcp-cards/{card_id}/disable",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
)
st, dis = call("GET", GOV + "/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
log(f"gov_disabled={dis['snapshotId']} tools={len(dis['tools'])}")
t2 = time.time()
while time.time() - t2 < 95:
    st, info = call("GET", AGUI + "/agui/run/info", opener=op)
    g = (info or {}).get("governance", {})
    log(f"poll_disable t={time.time()-t2:.0f}s snap={g.get('snapshotId')} tools={g.get('registeredTools')}")
    tools = g.get("registeredTools")
    if g.get("snapshotId") == dis["snapshotId"] or tools in ([], None) or "get_ticket" not in str(tools):
        if tools in ([], None) or "get_ticket" not in str(tools):
            log(f"RESULT_DISABLE adopted={g.get('snapshotId')} ms={(time.time()-t2)*1000:.0f}")
            break
    time.sleep(2)

call(
    "POST",
    f"{GOV}/api/admin/tenants/{TENANT}/mcp-cards/{card_id}/enable",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
)
st, gr = call(
    "GET",
    f"{GOV}/api/admin/tenants/{TENANT}/grants?appId=default&subject=agent-reader",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
)
if not any(x.get("toolUri") == tool_uri for x in (gr or [])):
    call(
        "POST",
        f"{GOV}/api/admin/tenants/{TENANT}/grants",
        headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
        body={"appId": "default", "subject": "agent-reader", "toolUri": tool_uri},
    )

cj2 = http.cookiejar.CookieJar()
op2 = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj2))
stB, bodyB = call(
    "POST",
    AGUI + "/api/auth/login",
    body={"phone": "13971566117", "password": "13971566117"},
    opener=op2,
)
log(f"loginB={stB} body={bodyB if stB != 200 else {k: bodyB.get(k) for k in ['userId','phone','name']}}")

out = r"D:\qwenWork\agentscope-learn-demo\ag-ui\.tmp-dual-process-per-run-evidence.txt"
open(out, "w", encoding="utf-8").write("\n".join(EV) + "\n")
log("WROTE " + out)
