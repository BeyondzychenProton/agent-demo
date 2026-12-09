#!/usr/bin/env python3
# -*- coding: utf-8 -*-
import json, time, urllib.request, urllib.error, http.cookiejar, subprocess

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

def req(base, method, path, headers=None, body=None, use_cookies=False):
    url = base + path
    data = None
    hdrs = dict(headers or {})
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    r = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    try:
        openf = opener.open if use_cookies else urllib.request.urlopen
        with openf(r, timeout=60) as resp:
            raw = resp.read().decode("utf-8") if resp.length != 0 else ""
            # length may be None for chunked
            if not raw:
                raw = resp.read().decode("utf-8")
            parsed = json.loads(raw) if raw else None
            return resp.status, dict(resp.headers), parsed
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8")
        try:
            parsed = json.loads(raw) if raw else None
        except Exception:
            parsed = raw
        return e.code, dict(e.headers), parsed

def gov(method, path, headers=None, body=None):
    return req(GOV, method, path, headers, body, False)

def agui(method, path, body=None):
    return req(AGUI, method, path, None, body, True)

def mysql(sql):
    p = subprocess.run(["mysql","-uroot","-p123456","-N","-e",sql], capture_output=True, text=True)
    return (p.stdout or "").strip()

# Fix urlopen read issue with a cleaner helper
def http_json(method, url, headers=None, body=None, cookie_opener=None):
    data = None
    hdrs = dict(headers or {})
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    r = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    openf = cookie_opener.open if cookie_opener else urllib.request.urlopen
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

log("=== LOGIN ===")
st, hdr, body = http_json("POST", AGUI+"/api/auth/login", body={"phone":"13636528157","password":"13636528157"}, cookie_opener=opener)
log(f"login_status={st} body_keys={list(body.keys()) if isinstance(body, dict) else body} set_cookie={hdr.get('Set-Cookie','')[:80]}")

log("=== INFO BEFORE ===")
st, _, info = http_json("GET", AGUI+"/agui/run/info", cookie_opener=opener)
gov_info = (info or {}).get("governance", {}) if isinstance(info, dict) else {}
log(f"status={st} snapshotId={gov_info.get('snapshotId')} tools={gov_info.get('registeredTools')} bound={gov_info.get('boundToolsMounted')}")
adopted = gov_info.get("snapshotId")

log("=== GOV CURRENT ===")
st, _, cur = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
log(f"gov_snapshotId={cur['snapshotId']} tools={[t['name'] for t in cur['tools']]}")
tool_uri = cur["tools"][0]["uri"] if cur["tools"] else "driver://mcp/tenant-a/ticketing/get_ticket"
card_id = cur["tools"][0]["cardId"] if cur["tools"] else 1

# Create thread then we'll mutate governance and create another thread / check info after refresh
log("=== CREATE THREAD A ===")
st, _, th = http_json("POST", AGUI+"/agui/run/threads", body={}, cookie_opener=opener)
log(f"threadA_status={st} body={th}")
thread_a = None
if isinstance(th, dict):
    thread_a = th.get("threadId") or th.get("id") or (th.get("thread") or {}).get("id")

log("=== REVOKE GRANT ===")
st, _, grants = http_json("GET", f"{GOV}/api/admin/tenants/{TENANT}/grants?appId=default&subject=agent-reader",
                          headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
gid = next((g["id"] for g in grants if g.get("toolUri")==tool_uri), None)
log(f"grantId={gid}")
t0 = time.perf_counter()
st, _, _ = http_json("DELETE", f"{GOV}/api/admin/tenants/{TENANT}/grants/{gid}",
                     headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
log(f"revoke_status={st}")
st, _, empty = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
empty_snap = empty["snapshotId"]
log(f"gov_empty_snapshotId={empty_snap} tools={len(empty['tools'])}")

# Poll ag-ui info until snapshot changes (submit-time refresh or 60s poll). Prefer create new thread + info.
# ChatSessions refreshes on poll and when idle before new work; creating thread alone may not refresh.
# Force by waiting up to 70s while polling info every 2s; also try GET that may trigger nothing.

log("=== WAIT AG-UI ADOPT EMPTY/REVOKED ===")
deadline = time.time() + 75
seen = None
while time.time() < deadline:
    st, _, info = http_json("GET", AGUI+"/agui/run/info", cookie_opener=opener)
    g = (info or {}).get("governance", {}) if isinstance(info, dict) else {}
    seen = g.get("snapshotId")
    tools = g.get("registeredTools")
    log(f"poll_info snapshotId={seen} tools={tools} elapsed_ms={(time.perf_counter()-t0)*1000:.0f}")
    if seen and seen != adopted and (tools == [] or tools is None or "get_ticket" not in str(tools)):
        break
    # also try creating a lightweight thread to encourage idle refresh path if any hook exists
    time.sleep(2)

ms_revoke = (time.perf_counter()-t0)*1000
log(f"after_revoke_adopted={seen} publish_to_agui_usable_ms={ms_revoke:.0f} (poll_interval_config=60s)")

# Prove old snapshot invoke denied
log("=== OLD INVOKE DENIED ===")
st, _, inv = http_json("POST", GOV+"/api/agent/invoke",
    headers={"X-Agent-Token": READER},
    body={"uri": tool_uri, "snapshotId": adopted, "arguments": {"ticket_id": "T-1"}})
log(f"invoke_status={st} code={(inv or {}).get('code') if isinstance(inv, dict) else inv}")

log("=== RE-GRANT ===")
t1 = time.perf_counter()
st, _, g = http_json("POST", f"{GOV}/api/admin/tenants/{TENANT}/grants",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT},
    body={"appId":"default","subject":"agent-reader","toolUri":tool_uri})
log(f"regrant_status={st} body={g}")
st, _, rec = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
rec_snap = rec["snapshotId"]
log(f"gov_recovered={rec_snap} tools={[t['name'] for t in rec['tools']]}")

deadline = time.time() + 75
seen2 = None
while time.time() < deadline:
    st, _, info = http_json("GET", AGUI+"/agui/run/info", cookie_opener=opener)
    g = (info or {}).get("governance", {}) if isinstance(info, dict) else {}
    seen2 = g.get("snapshotId")
    tools = g.get("registeredTools")
    log(f"poll_recover snapshotId={seen2} tools={tools} elapsed_ms={(time.perf_counter()-t1)*1000:.0f}")
    if seen2 == rec_snap or (tools and "get_ticket" in str(tools) and seen2 != seen):
        break
    time.sleep(2)
ms_grant = (time.perf_counter()-t1)*1000
log(f"after_grant_adopted={seen2} publish_to_agui_usable_ms={ms_grant:.0f}")

# Disable card path
log("=== DISABLE CARD ===")
st, _, cur = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
card_id = cur["tools"][0]["cardId"] if cur.get("tools") else card_id
before_dis = seen2
t2 = time.perf_counter()
st, _, _ = http_json("POST", f"{GOV}/api/admin/tenants/{TENANT}/mcp-cards/{card_id}/disable",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
st, _, b = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
log(f"gov_disabled_snap={b['snapshotId']} tools={len(b['tools'])}")
deadline = time.time() + 75
seen3 = None
while time.time() < deadline:
    st, _, info = http_json("GET", AGUI+"/agui/run/info", cookie_opener=opener)
    g = (info or {}).get("governance", {}) if isinstance(info, dict) else {}
    seen3 = g.get("snapshotId")
    tools = g.get("registeredTools")
    log(f"poll_disable snapshotId={seen3} tools={tools} elapsed_ms={(time.perf_counter()-t2)*1000:.0f}")
    if seen3 and seen3 != before_dis and (not tools or "get_ticket" not in str(tools)):
        break
    time.sleep(2)
log(f"after_disable_adopted={seen3} publish_to_agui_usable_ms={(time.perf_counter()-t2)*1000:.0f}")

# Re-enable
st, _, _ = http_json("POST", f"{GOV}/api/admin/tenants/{TENANT}/mcp-cards/{card_id}/enable",
    headers={"X-Admin-Token": ADMIN, "X-Tenant-Id": TENANT})
st, _, a2 = http_json("GET", GOV+"/api/agent/snapshot/current", headers={"X-Agent-Token": READER})
log(f"gov_enabled_snap={a2['snapshotId']} tools={len(a2['tools'])}")

out = r"D:\qwenWork\agentscope-learn-demo\ag-ui\.tmp-dual-process-evidence.txt"
open(out, "w", encoding="utf-8").write("\n".join(EV)+"\n")
log(f"WROTE {out}")
