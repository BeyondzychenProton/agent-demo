import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "./tests/e2e", testMatch: ["work-panel.spec.ts","approval-generic.spec.ts"],
  workers: 1, timeout: 45000,
  use: { baseURL: "http://127.0.0.1:15239", channel: process.env.PLAYWRIGHT_CHANNEL ?? "chrome" },
  webServer: [
    { command: "node scripts/start-test-backend.mjs", url: "http://127.0.0.1:18139/api/v2/threads",
      env: { READ_MODEL_TEST_PORT: "18139", CHAT_SPECIALISTS_ENABLED: "true" }, reuseExistingServer: false, timeout: 90000 },
    { command: "npm run dev -- --host 127.0.0.1 --port 15239 --strictPort",
      url: "http://127.0.0.1:15239", reuseExistingServer: false,
      env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18139" } },
  ],
});
