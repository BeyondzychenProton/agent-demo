// Finite, loopback-only admission experiment. Never loads generated HTML or business data.
import https from "node:https";
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { createRequire } from "node:module";
import { writeFile } from "node:fs/promises";
const require = createRequire(new URL("../../../frontend/package.json", import.meta.url));
const { chromium } = require("@playwright/test");
const tls = JSON.parse(execFileSync("python", ["-c", `import json,datetime,ipaddress
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import rsa
k=rsa.generate_private_key(public_exponent=65537,key_size=2048)
n=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,'admission-loopback')])
c=x509.CertificateBuilder().subject_name(n).issuer_name(n).public_key(k.public_key()).serial_number(x509.random_serial_number()).not_valid_before(datetime.datetime.now(datetime.timezone.utc)-datetime.timedelta(minutes=1)).not_valid_after(datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(days=1)).add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address('127.0.0.1'))]),critical=False).sign(k,hashes.SHA256())
print(json.dumps(dict(key=k.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()).decode(),cert=c.public_bytes(serialization.Encoding.PEM).decode())))`], { encoding: "utf8", windowsHide: true }));
const started = Date.now(), marker = "SYNTHETIC_ADMISSION_ONLY", samples = new Map(), observations = [];
let origin;
const server = https.createServer(tls, async (request, response) => {
  const url = new URL(request.url, origin);
  if (url.pathname.startsWith("/report/")) {
    let body = "";
    for await (const chunk of request) { body += chunk; if (body.length > 16384) { response.writeHead(413).end(); return; } }
    const challenge = url.pathname.split("/").at(-1), sample = samples.get(challenge);
    try {
      const reports = JSON.parse(body);
      for (const report of Array.isArray(reports) ? reports.slice(0, 8) : []) observations.push({
        ms: Date.now() - started, challenge, type: report.type, disposition: report.body?.disposition,
        connection: String(report.body?.connection ?? "").slice(0, 512),
        document: String(report.url ?? report.body?.url ?? "").slice(0, 512),
        simulatedSensitiveMarker: JSON.stringify(report).includes(marker),
        candidateAccepted: !!sample && report.type === "connection-allowlist" && report.body?.disposition === "enforce",
        contentType: request.headers["content-type"], userAgent: request.headers["user-agent"] ?? null,
      });
    } catch { /* Invalid synthetic reports are rejected without echoing their body. */ }
    response.writeHead(204).end(); return;
  }
  if (url.pathname.startsWith("/blocked/")) { observations.push({ targetReceived: true, path: url.pathname, ms: Date.now() - started }); response.end("synthetic target"); return; }
  const challenge = url.searchParams.get("challenge"), sample = samples.get(challenge);
  if (!sample) { response.writeHead(404).end(); return; }
  const policy = `(); webrtc=block; redirects=block; report-to=html-ui-probe`;
  response.setHeader("Reporting-Endpoints", `html-ui-probe="${origin}/report/${challenge}"`);
  if (sample.mode !== "none") response.setHeader(sample.mode === "report-only" ? "Connection-Allowlist-Report-Only" : "Connection-Allowlist", policy);
  response.setHeader("Content-Type", "text/html"); response.setHeader("Cache-Control", "no-store");
  response.end(`<script>window.probeStarted=true; fetch(${JSON.stringify(origin + "/blocked/" + marker + "?secret=" + marker)}).then(()=>window.outcome='reachable').catch(()=>window.outcome='rejected')</script>`);
});
await new Promise(resolve => server.listen(0, "127.0.0.1", resolve)); origin = `https://127.0.0.1:${server.address().port}`;
let normal, disabled;
try {
  normal = await chromium.launch({ channel: "chrome", headless: true, args: ["--ignore-certificate-errors"] });
  disabled = await chromium.launch({ channel: "chrome", headless: true, args: ["--ignore-certificate-errors", "--disable-features=ConnectionAllowlists"] });
  const context = await normal.newContext({ ignoreHTTPSErrors: true });
  const disabledContext = await disabled.newContext({ ignoreHTTPSErrors: true });
  const version = await (await context.newCDPSession(await context.newPage())).send("Browser.getVersion");
  const rows = [];
  for (const mode of ["enforce", "none", "report-only", "disabled"]) {
    const challenge = randomUUID(), page = await (mode === "disabled" ? disabledContext : context).newPage();
    samples.set(challenge, { mode });
    const response = await page.goto(`${origin}/bootstrap?challenge=${challenge}`);
    await page.waitForFunction(() => window.outcome);
    rows.push({ mode, challenge, startup: await page.evaluate(() => window.probeStarted === true), outcome: await page.evaluate(() => window.outcome), headers: await response.allHeaders() });
  }
  // Every document has the same finite 30-second observation horizon, observed concurrently.
  await new Promise(resolve => setTimeout(resolve, 30000));
  const native = [...observations];
  const challenge = rows.find(row => row.mode === "enforce").challenge;
  const forged = [{ type: "connection-allowlist", url: `${origin}/bootstrap?challenge=${challenge}`, body: { disposition: "enforce", connection: `${origin}/blocked/${marker}`, allowlist: "()" } }];
  const beforeForgery = observations.length;
  await new Promise((resolve, reject) => {
    const request = https.request(`${origin}/report/${challenge}`, { method: "POST", rejectUnauthorized: false, headers: { "Content-Type": "application/reports+json", "User-Agent": version.userAgent } }, response => { response.resume(); response.on("end", resolve); });
    request.on("error", reject); request.end(JSON.stringify(forged));
  });
  const spoof = observations.slice(beforeForgery);
  const result = { date: new Date().toISOString(), browser: version, args: ["headless", "--ignore-certificate-errors"], tlsBoundary: "temporary self-signed loopback, not trusted production HTTPS", observationMs: 30000, rows, native, spoof,
    verdict: "not_approved", productionAdmission: false, stoppingReason: "Ordinary HTTPS client can submit the candidate enforce report with a live challenge. Reporting JSON has no server-verifiable browser-origin attestation. Further success repetitions cannot repair this failure.",
    unmeasured: ["normal group 10 repetitions stopped at forgery veto", "native delivery latency/loss distribution", "full replay/concurrent user/instance lifecycle matrix", "final execution-frame inheritance", "target trusted HTTPS", "final-runtime reporting separation"] };
  const name = `admission-results-${new Date().toISOString().replace(/[:.]/g, "-")}.json`;
  await writeFile(new URL(name, import.meta.url), JSON.stringify(result, null, 2));
  console.log(JSON.stringify({ file: name, browser: version.product, nativeReportCount: native.filter(x => x.type).length, spoofCandidateAccepted: spoof.some(x => x.candidateAccepted), verdict: result.verdict, productionAdmission: false }));
  if (!spoof.some(x => x.candidateAccepted)) throw new Error("Forgery negative control did not reach receiver");
} finally { await normal?.close(); await disabled?.close(); await new Promise(resolve => server.close(resolve)); }
