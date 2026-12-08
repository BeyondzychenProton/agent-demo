import { defineConfig } from "@playwright/test";
import base from "./playwright.config";
export default defineConfig({ ...base, outputDir: "../ag-ui/target/openui-browser-latency",
  testMatch: ["openui-latency.spec.ts"], timeout: 360000,
  use: { ...base.use, trace: "off", baseURL: "http://127.0.0.1:15183" },
  webServer: [
    { command: "node scripts/start-test-backend.mjs", url: "http://127.0.0.1:18095/api/v2/threads",
      env: { READ_MODEL_TEST_PORT: "18095", READ_MODEL_TEST_OPENUI_MODE: "inline" }, reuseExistingServer: false, timeout: 120000 },
    { command: "node scripts/start-test-backend.mjs", url: "http://127.0.0.1:18097/api/v2/threads",
      env: { READ_MODEL_TEST_PORT: "18097", READ_MODEL_TEST_OPENUI_MODE: "on-demand" }, reuseExistingServer: false, timeout: 120000 },
    { command: "npm run preview -- --host 127.0.0.1 --port 15183 --strictPort", url: "http://127.0.0.1:15183",
      env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18095" }, reuseExistingServer: false, timeout: 120000 },
    { command: "npm run preview -- --host 127.0.0.1 --port 15185 --strictPort", url: "http://127.0.0.1:15185",
      env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18097" }, reuseExistingServer: false, timeout: 120000 },
  ],
});
