import { test, expect, type Page } from "@playwright/test";

const captchaImage = `data:image/svg+xml,${encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="160" height="48"><rect width="160" height="48" fill="#f2f5fb"/><path d="M0 16L160 34M0 42L160 8" stroke="#bfcef1"/><text x="13" y="34" fill="#4564bc" font-family="sans-serif" font-weight="bold" font-size="28" letter-spacing="4">ABCDE</text></svg>')}`;
const user = { userId: 1, name: "测试用户", departmentName: "AI研发中心", phone: "13900000000", admin: true, mustChangePassword: false };
async function captchaRoute(page: Page) {
  let count = 0;
  await page.route("**/api/auth/captcha**", route => route.fulfill({ json: { id: `captcha-${++count}`, image: captchaImage, expiresInSeconds: 120 } }));
}

test("登录失败显示服务端剩余次数与锁定时间，刷新验证码后仍可重试", async ({ page }) => {
  await page.route("**/api/auth/me", route => route.fulfill({ status: 401, json: {} }));
  await captchaRoute(page);
  const errors = ["手机号或密码错误，还可尝试 1 次", "登录失败次数过多，请于 10 分钟后重试"];
  let index = 0;
  await page.route("**/api/auth/login", route => route.fulfill({
    status: index === 0 ? 401 : 429, json: { error: errors[index++] },
  }));
  await page.goto("/");
  await page.getByLabel("账号", { exact: true }).fill(user.phone);
  await page.getByLabel("登录密码", { exact: true }).fill("wrong");
  for (const message of errors) {
    const code = page.getByLabel("验证码", { exact: true });
    await code.fill("ABCDE");
    await page.getByRole("button", { name: "登录", exact: true }).click();
    await expect(page.getByRole("alert")).toHaveText(message);
    await expect(code).toHaveValue("");
  }
});

test("登录页支持验证码刷新、错误重试、记住我，并通过账户菜单进出管理端", async ({ page }) => {
  await page.route("**/api/auth/me", route => route.fulfill({ status: 401, json: {} }));
  await captchaRoute(page);
  const attempts: Record<string, unknown>[] = [];
  await page.route("**/api/auth/login", async route => {
    attempts.push(route.request().postDataJSON());
    await route.fulfill(attempts.length === 1 ? { status: 400, json: { error: "验证码错误或已过期，请刷新后重试" } } : { json: user });
  });
  await page.route("**/api/auth/logout", route => route.fulfill({ status: 204 }));
  await page.goto("/");
  await expect(page.getByRole("form", { name: "账号登录" })).toBeVisible();
  await expect(page.getByText("二维码登录")).toHaveCount(0);
  await expect(page.getByRole("checkbox", { name: /记住我/ })).not.toBeChecked();
  await expect(page.getByRole("img", { name: "登录验证码", exact: true })).toBeVisible();
  await expect(page.getByRole("img", { name: "海豚 Logo" })).toHaveJSProperty("naturalWidth", 193);
  await page.screenshot({ path: "test-results/login-desktop.png", fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole("button", { name: "登录", exact: true })).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
  await page.screenshot({ path: "test-results/login-mobile.png", fullPage: true });
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.getByLabel("账号", { exact: true }).fill(user.phone);
  await page.getByLabel("登录密码", { exact: true }).fill("test-password");
  await page.getByRole("button", { name: "显示密码", exact: true }).click();
  await expect(page.getByLabel("登录密码", { exact: true })).toHaveAttribute("type", "text");
  await page.getByRole("button", { name: "隐藏密码", exact: true }).click();
  await page.getByLabel("验证码", { exact: true }).fill("ZZZZZ");
  await page.getByRole("button", { name: "刷新验证码" }).click();
  await expect(page.getByLabel("验证码", { exact: true })).toHaveValue("");
  await page.getByLabel("验证码", { exact: true }).fill("WRONG");
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await expect(page.getByRole("alert")).toContainText("验证码错误或已过期");
  await expect(page.getByLabel("验证码", { exact: true })).toHaveValue("");
  await expect(page.getByLabel("登录密码", { exact: true })).toHaveValue("test-password");
  await page.getByLabel("验证码", { exact: true }).fill("ABCDE");
  await page.getByRole("checkbox", { name: /记住我/ }).check();
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await expect(page.getByRole("button", { name: "账户菜单" })).toBeVisible();
  const profile = page.locator(".sidebar-account");
  await expect(profile.locator("strong")).toHaveText(user.name);
  await expect(profile.locator("small")).toHaveText(user.departmentName);
  await expect(profile).not.toContainText(user.phone);
  expect(attempts).toHaveLength(2);
  expect(attempts[0].rememberMe).toBe(false); expect(attempts[1].rememberMe).toBe(true);
  expect(attempts[0].captchaId).not.toBe(attempts[1].captchaId);
  expect(attempts[1]).toMatchObject({ phone: user.phone, password: "test-password", captchaCode: "ABCDE" });
  await expect(page.getByRole("button", { name: "退出登录", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.screenshot({ path: "test-results/account-menu.png", fullPage: true });
  await page.getByRole("menuitem", { name: "管理界面" }).click();
  await expect(page.locator(".admin-app")).toBeVisible();
  await expect(page.locator(".admin-sidebar .sidebar-account small")).toHaveText(user.departmentName);
  await page.getByRole("button", { name: "账户菜单" }).click();
  await expect(page.getByRole("menuitem", { name: "退出登录" })).toBeVisible();
  await page.keyboard.press("Escape");
  await page.getByRole("button", { name: "返回会话" }).click();
  await page.getByRole("button", { name: "账户菜单" }).click();
  await page.getByRole("menuitem", { name: "退出登录" }).click();
  await expect(page.getByRole("form", { name: "账号登录" })).toBeVisible();
  expect(await page.evaluate(() => sessionStorage.getItem("session-chat.active-thread"))).toBeNull();
});

test("普通用户可切换主题和退出，菜单支持键盘及点击外部关闭，退出失败可重试", async ({ page }) => {
  await page.route("**/api/auth/me", route => route.fulfill({ json: { ...user, admin: false } }));
  await captchaRoute(page);
  let calls = 0;
  await page.route("**/api/auth/logout", route => route.fulfill(++calls === 1 ? { status: 503, json: {} } : { status: 204 }));
  await page.goto("/");
  const trigger = page.getByRole("button", { name: "账户菜单" });
  await trigger.press("ArrowDown");
  const menu = page.getByRole("menu", { name: "账户操作" });
  await expect(menu.getByRole("menuitem")).toHaveCount(2);
  await expect(page.getByRole("menuitem", { name: "管理界面" })).toHaveCount(0);
  await page.getByRole("menuitem", { name: "退出登录" }).press("Escape");
  await expect(menu).toBeHidden(); await expect(trigger).toBeFocused();
  await trigger.click(); await trigger.click(); await expect(menu).toBeHidden();
  await trigger.click(); await page.getByText("最近对话", { exact: true }).click(); await expect(menu).toBeHidden();
  await trigger.click(); await page.getByRole("menuitem", { name: "退出登录" }).click();
  await expect(page.getByRole("alert")).toContainText("退出登录失败");
  await expect(trigger).toBeVisible();
  await page.getByRole("button", { name: "关闭", exact: true }).click();
  await trigger.click(); await page.getByRole("menuitem", { name: "退出登录" }).click();
  await expect(page.getByRole("form", { name: "账号登录" })).toBeVisible();
});

test("验证码加载失败可重试，登录中禁止重复提交", async ({ page }) => {
  await page.route("**/api/auth/me", route => route.fulfill({ status: 401, json: {} }));
  await page.route("**/api/auth/captcha**", route => route.fulfill({ status: 503, json: {} }));
  await page.goto("/");
  await expect(page.getByRole("alert")).toContainText("验证码加载失败");
  await expect(page.getByRole("button", { name: "登录", exact: true })).toBeDisabled();
  await captchaRoute(page);
  await page.getByRole("button", { name: "刷新验证码" }).click();
  await expect(page.getByRole("button", { name: "登录", exact: true })).toBeEnabled();
  let finish!: () => void; const gate = new Promise<void>(resolve => { finish = resolve; });
  let count = 0;
  await page.route("**/api/auth/login", async route => { count++; await gate; await route.fulfill({ json: user }); });
  await page.getByLabel("账号", { exact: true }).fill(user.phone);
  await page.getByLabel("登录密码", { exact: true }).fill("test-password");
  await page.getByLabel("验证码", { exact: true }).fill("ABCDE");
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await expect(page.getByRole("button", { name: "登录中…" })).toBeDisabled();
  await page.getByLabel("登录密码", { exact: true }).press("Enter");
  expect(count).toBe(1); finish();
  await expect(page.getByRole("button", { name: "账户菜单" })).toBeVisible();
});
