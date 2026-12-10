import { defineConfig } from "@playwright/test";
import isolated from "./playwright.openui.config";

export default defineConfig({
  ...isolated,
  testMatch: ["openui-form-style.spec.ts", "openui-shared.spec.ts", "openui-portals.spec.ts", "openui-submission.spec.ts"],
});
