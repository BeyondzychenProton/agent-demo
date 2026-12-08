import { defineConfig } from "@playwright/test";
import base from "./playwright.config";

export default defineConfig({
  ...base, outputDir: "../ag-ui/target/openui-browser-catalog", testMatch: ["openui-catalog.spec.ts"],
  use: { ...base.use, baseURL: "http://127.0.0.1:15181" },
  webServer: [
    { command: "node scripts/start-test-backend.mjs", url: "http://127.0.0.1:18093/api/v2/threads",
      env: { READ_MODEL_TEST_PORT: "18093", READ_MODEL_TEST_OPENUI_MODE: "on-demand" }, reuseExistingServer: false, timeout: 120000 },
    { command: "npm run dev -- --host 127.0.0.1 --port 15181 --strictPort", url: "http://127.0.0.1:15181",
      env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18093" }, reuseExistingServer: false, timeout: 120000 },
  ],
});
