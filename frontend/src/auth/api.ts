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

export function uploadForm(path: string, file: File, signal: AbortSignal, progress: (percent: number) => void) {
  return new Promise<unknown>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open("POST", path);
    xhr.withCredentials = true;
    xhr.timeout = 60000;
    xhr.upload.onprogress = event => { if (event.lengthComputable) progress(Math.floor(100 * event.loaded / event.total)); };
    xhr.responseType = "json";
    xhr.onload = () => {
      if (xhr.status === 401) return reject(new AuthExpiredError());
      if (xhr.status >= 200 && xhr.status < 300) return resolve(xhr.response);
      const reasons: Record<string, string> = {
        INVALID_PDF: "PDF 损坏或结构不受支持", ENCRYPTED_PDF: "请先解除 PDF 加密",
        INVALID_UTF8: "请使用 UTF-8 编码", INVALID_CSV: "请检查 CSV 引号和列数",
        INVALID_OFFICE_OR_ENCRYPTED: "文档损坏、含宏或已加密", ZIP_LIMIT: "文档展开后超限",
        FILE_FORMAT_DISABLED: "当前格式未开放", INVALID_TEXT: "文本内容无效", FORMAT_MISMATCH: "格式与内容不符",
      };
      const reason = reasons[xhr.response?.error];
      if (reason) return reject(new Error(reason));
      reject(new Error(xhr.status === 429 ? "上传繁忙" : xhr.status === 409 ? "存储空间不足或文件数量超限" :
        xhr.status === 400 || xhr.status === 413 ? "请检查文件格式、内容和大小" : "上传失败"));
    };
    xhr.onabort = xhr.onerror = xhr.ontimeout = () => reject(new Error("上传中断"));
    signal.addEventListener("abort", () => xhr.abort(), { once: true });
    const body = new FormData();
    body.append("file", file);
    xhr.send(body);
  });
}

export class AuthExpiredError extends Error {
  constructor() {
    super("登录已失效");
    this.name = "AuthExpiredError";
  }
}
