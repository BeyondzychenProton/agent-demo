export type AuthUser = {
  userId: number;
  name: string;
  departmentName?: string;
  phone: string;
  admin?: boolean;
  mustChangePassword?: boolean;
  expiresAt?: number;
  token?: string;
};

async function parseJson<T>(response: Response): Promise<T> {
  const text = await response.text();
  if (!text) return {} as T;
  return JSON.parse(text) as T;
}

export async function fetchMe(): Promise<AuthUser | null> {
  const response = await fetch("/api/auth/me", { credentials: "include" });
  if (response.status === 401) return null;
  if (!response.ok) throw new Error("无法获取当前用户");
  return parseJson<AuthUser>(response);
}

export type LoginCaptcha = { id: string; image: string; expiresInSeconds: number };

export async function fetchCaptcha(previousId?: string, signal?: AbortSignal): Promise<LoginCaptcha> {
  const query = previousId ? `?previousId=${encodeURIComponent(previousId)}` : "";
  const response = await fetch(`/api/auth/captcha${query}`, { credentials: "include", cache: "no-store", signal });
  if (!response.ok) throw new Error("验证码加载失败，请点击重试");
  return parseJson<LoginCaptcha>(response);
}

export async function login(phone: string, password: string, captchaId: string, captchaCode: string, rememberMe: boolean): Promise<AuthUser> {
  const response = await fetch("/api/auth/login", {
    method: "POST",
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ phone, password, captchaId, captchaCode, rememberMe }),
  });
  if (!response.ok) {
    const body = await parseJson<{ error?: string }>(response);
    throw new Error(body.error || (response.status === 401 ? "手机号或密码错误" : "登录失败"));
  }
  return parseJson<AuthUser>(response);
}

export async function logout(): Promise<void> {
  const response = await fetch("/api/auth/logout", { method: "POST", credentials: "include" });
  if (!response.ok && response.status !== 401) throw new Error("退出登录失败，请重试");
}

/** 带 Cookie 的 fetch；401 时抛出 AuthExpiredError。 */
export async function apiFetch(input: RequestInfo | URL, init: RequestInit = {}): Promise<Response> {
  const response = await fetch(input, { ...init, credentials: "include" });
  if (response.status === 401) throw new AuthExpiredError();
  return response;
}

export class AuthExpiredError extends Error {
  constructor() {
    super("登录已失效");
    this.name = "AuthExpiredError";
  }
}
