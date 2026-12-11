// Isolated HTTPS test server: synthetic fixtures only; no model, business backend or credentials.
import { createServer } from "vite";
import { execFileSync } from "node:child_process";
import { readFile } from "node:fs/promises";
const tls = JSON.parse(execFileSync("python", ["-c", `import json,datetime,ipaddress
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import rsa
k=rsa.generate_private_key(public_exponent=65537,key_size=2048)
n=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,'htmlui-isolated-test')])
c=x509.CertificateBuilder().subject_name(n).issuer_name(n).public_key(k.public_key()).serial_number(x509.random_serial_number()).not_valid_before(datetime.datetime.now(datetime.timezone.utc)-datetime.timedelta(minutes=1)).not_valid_after(datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(days=1)).add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address('127.0.0.1'))]),critical=False).sign(k,hashes.SHA256())
print(json.dumps(dict(key=k.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()).decode(),cert=c.public_bytes(serialization.Encoding.PEM).decode())))`], { encoding: "utf8", windowsHide: true }));
const shell = await readFile(new URL("../../ag-ui/src/main/resources/htmlui/preview.html", import.meta.url), "utf8");
const shellMiddleware = (request, response, next) => {
  if (request.url !== "/api/chat/html-preview") return next();
  response.setHeader("Content-Type", "text/html; charset=utf-8");
  response.setHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src 'none'; connect-src 'none'; media-src 'none'; object-src 'none'; frame-src 'self'; worker-src 'none'; base-uri 'none'; form-action 'none'; sandbox allow-scripts");
  response.setHeader("Connection-Allowlist", "(); webrtc=block; redirects=block");
  response.setHeader("Cache-Control", "no-store"); response.end(shell);
};
const server = await createServer({ plugins: [{ name: "isolated-htmlui-shell", configureServer(server) { server.middlewares.use(shellMiddleware); } }], server: { host: "127.0.0.1", port: 15473, strictPort: true, https: tls } });
await server.listen();
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, async () => { await server.close(); process.exit(); });
