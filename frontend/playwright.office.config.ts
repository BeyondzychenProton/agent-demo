import { defineConfig } from "@playwright/test";
if (!process.env.OFFICE_TEST_IMAGE?.match(/@sha256:[a-f0-9]{64}$/)) throw new Error("请指定已核实的隔离镜像");
export default defineConfig({
  testDir: "./tests/office", timeout: 180000, workers: 1,
  use: { baseURL: "http://127.0.0.1:15179", channel: process.env.PLAYWRIGHT_CHANNEL ?? "chrome" },
  webServer: [
    { command: "node scripts/start-test-backend.mjs --office", url: "http://127.0.0.1:18089/api/auth/me", timeout: 90000 },
    { command: "npm run dev -- --host 127.0.0.1 --port 15179 --strictPort", url: "http://127.0.0.1:15179",
      env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18089" }, timeout: 90000 },
  ],
});
