import { defineConfig } from "@playwright/test";
import base from "./playwright.config";

export default defineConfig({ ...base, timeout: 90000,
  testMatch: ["approval-inline.spec.ts", "approval-generic.spec.ts", "admin-mcp-approval.spec.ts", "chat-redesign.spec.ts", "user-theme.spec.ts", "openui-meeting.spec.ts", "openui-shared.spec.ts"],
  use: { ...base.use, baseURL: "http://127.0.0.1:15179" },
  webServer: [
    { command: "node scripts/start-test-backend.mjs", url: "http://127.0.0.1:18091/api/v2/threads", env: { READ_MODEL_TEST_PORT: "18091" }, reuseExistingServer: false, timeout: 120000 },
    { command: "npm run dev -- --host 127.0.0.1 --port 15179 --strictPort", url: "http://127.0.0.1:15179", env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18091" }, reuseExistingServer: false, timeout: 120000 },
  ],
});
