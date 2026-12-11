import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "./tests/e2e", testMatch: ["html-artifact.spec.ts", "html-preview.spec.ts"], timeout: 60000, expect: { timeout: 20000 }, workers: 1,
  use: { baseURL: "https://127.0.0.1:15473", ignoreHTTPSErrors: true, channel: "chrome", screenshot: "only-on-failure" },
  webServer: { command: "node scripts/start-htmlui-test.mjs", url: "https://127.0.0.1:15473/tests/fixtures/html-artifact.html", ignoreHTTPSErrors: true, reuseExistingServer: false, timeout: 120000 },
});
