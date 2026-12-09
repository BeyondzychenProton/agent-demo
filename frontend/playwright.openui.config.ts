import { defineConfig } from "@playwright/test";
import base from "./playwright.config";

// 为本次链路验证启动独立脚本后端，避免复用旧编译产物或业务服务。
export default defineConfig({
  ...base,
  testMatch: ["openui-meeting.spec.ts", "openui-shared.spec.ts", "openui-portals.spec.ts", "openui-submission.spec.ts", "chat-redesign.spec.ts", "chat-process-narration.spec.ts", "chat-share.spec.ts"],
  use: { ...base.use, baseURL: "http://127.0.0.1:15175" },
  webServer: [
    { command: "node scripts/start-test-backend.mjs", url: "http://127.0.0.1:18089/api/v2/threads",
      env: { READ_MODEL_TEST_PORT: "18089" }, reuseExistingServer: false, timeout: 120000 },
    { command: "npm run dev -- --host 127.0.0.1 --port 15175 --strictPort", url: "http://127.0.0.1:15175",
      env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18089" }, reuseExistingServer: false, timeout: 120000 },
  ],
});
