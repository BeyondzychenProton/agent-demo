import { defineConfig } from "@playwright/test";
import catalog from "./playwright.openui-catalog.config";
export default defineConfig({ ...catalog, outputDir: "../ag-ui/target/openui-browser-evaluation", testMatch: ["openui-evaluation.spec.ts", "openui-benchmark.spec.ts"],
  webServer: [catalog.webServer![0], { command: "npm run preview -- --host 127.0.0.1 --port 15181 --strictPort",
    url: "http://127.0.0.1:15181", env: { AGENT_SCOPE_BACKEND: "http://127.0.0.1:18093" }, reuseExistingServer: false, timeout: 120000 }],
});
