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

cj = http.cookiejar.CookieJar()
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))

def http_json(method, url, headers=None, body=None, cookie=False):
    data = None
    hdrs = dict(headers or {})
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    r = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    openf = opener.open if cookie else urllib.request.urlopen
    try:
        with openf(r, timeout=60) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, dict(resp.headers), (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8")
        try:
            parsed = json.loads(raw) if raw else None
        except Exception:
            parsed = raw
        return e.code, dict(e.headers), parsed

def wait_info(pred, label, timeout=90):
    t0 = time.perf_counter()
    last = None
    while time.perf_counter() - t0 < timeout:
        st, _, info = http_json("GET", AGUI+"/agui/run/info", cookie=True)
        g = (info or {}).get("governance", {}) if isinstance(info, dict) else {}
        last = g
        log(f"{label} snapshotId={g.get('snapshotId')} tools={g.get('registeredTools')} elapsed_ms={(time.perf_counter()-t0)*1000:.0f}")
        if pred(g):
            return g, (time.perf_counter()-t0)*1000
        time.sleep(2)
    return last, (time.perf_counter()-t0)*1000

log("=== LOGIN ===")
st, _, body = http_json("POST", AGUI+"/api/auth/login", body={"phone":"13636528157","password":"13636528157"}, cookie=True)
log(f"login={st} userId={(body or {}).get('userId')}")

log("=== INFO INITIAL ===")
st, _, info = http_json("GET", AGUI+"/agui/run/info", cookie=True)
g0 = info["governance"]
adopted = g0["snapshotId"]
log(f"adopted={adopted} tools={g0.get('registeredTools')}")

st, _, cur = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
tool_uri = cur["tools"][0]["uri"]
card_id = cur["tools"][0]["cardId"]
log(f"gov={cur['snapshotId']} tools={[t['name'] for t in cur['tools']]}")

# 1) REVOKE
log("=== REVOKE ===")
st, _, grants = http_json("GET", f"{GOV}/api/admin/tenants/{TENANT}/grants?appId=default&subject=agent-reader",
                          headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
gid = next(g["id"] for g in grants if g.get("toolUri")==tool_uri)
http_json("DELETE", f"{GOV}/api/admin/tenants/{TENANT}/grants/{gid}",
          headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
st, _, empty = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
empty_snap = empty["snapshotId"]
log(f"gov_empty={empty_snap} tools={len(empty['tools'])}")

# prove (a) old invoke denied
st, _, inv = http_json("POST", GOV+"/api/agent/invoke",
    headers={"X-Agent-Token": READER},
    body={"uri": tool_uri, "snapshotId": adopted, "arguments": {"ticket_id": "T-1"}})
log(f"old_invoke_status={st} code={(inv or {}).get('code')}")

g1, ms1 = wait_info(lambda g: g.get("snapshotId")==empty_snap or (g.get("registeredTools") in ([], None) or "get_ticket" not in str(g.get("registeredTools"))), "poll_revoke", 95)
log(f"RESULT_REVOKE adopted={g1.get('snapshotId')} tools={g1.get('registeredTools')} ms={ms1:.0f}")

# 2) RE-GRANT recovery
log("=== REGRANT ===")
st, _, gcreate = http_json("POST", f"{GOV}/api/admin/tenants/{TENANT}/grants",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
    body={"appId":"default","subject":"agent-reader","toolUri":tool_uri})
st, _, rec = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
rec_snap = rec["snapshotId"]
log(f"grant={st} gov_rec={rec_snap} tools={[t['name'] for t in rec['tools']]}")
g2, ms2 = wait_info(lambda g: g.get("snapshotId")==rec_snap or (g.get("registeredTools") and "get_ticket" in str(g.get("registeredTools")) and g.get("snapshotId")!=empty_snap), "poll_grant", 95)
log(f"RESULT_GRANT adopted={g2.get('snapshotId')} tools={g2.get('registeredTools')} ms={ms2:.0f}")

# 3) DISABLE
log("=== DISABLE ===")
before = g2.get("snapshotId")
http_json("POST", f"{GOV}/api/admin/tenants/{TENANT}/mcp-cards/{card_id}/disable",
          headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
st, _, b = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
log(f"gov_disabled={b['snapshotId']} tools={len(b['tools'])}")
g3, ms3 = wait_info(lambda g: g.get("snapshotId")==b["snapshotId"] or (g.get("snapshotId")!=before and "get_ticket" not in str(g.get("registeredTools"))), "poll_disable", 95)
log(f"RESULT_DISABLE adopted={g3.get('snapshotId')} tools={g3.get('registeredTools')} ms={ms3:.0f}")

# 4) ENABLE
log("=== ENABLE ===")
http_json("POST", f"{GOV}/api/admin/tenants/{TENANT}/mcp-cards/{card_id}/enable",
          headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
st, _, a2 = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
log(f"gov_enabled={a2['snapshotId']} tools={len(a2['tools'])}")
g4, ms4 = wait_info(lambda g: g.get("snapshotId")==a2["snapshotId"] or (g.get("registeredTools") and "get_ticket" in str(g.get("registeredTools")) and g.get("snapshotId")!=g3.get("snapshotId")), "poll_enable", 95)
log(f"RESULT_ENABLE adopted={g4.get('snapshotId')} tools={g4.get('registeredTools')} ms={ms4:.0f}")

out = r"D:\qwenWork\agentscope-learn-demo\ag-ui\.tmp-dual-process2-evidence.txt"
open(out,"w",encoding="utf-8").write("\n".join(EV)+"\n")
log("WROTE "+out)
