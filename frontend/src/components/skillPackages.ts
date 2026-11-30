import { apiFetch } from "@/auth/api";

/** 刷新 Skill 深链接时恢复管理页；仅决定展示，管理员鉴权仍由外层和后端负责。 */
export function hasSkillManagementRoute() {
  const params = new URLSearchParams(window.location.search);
  return (
    params.has("changes") ||
    ["import", "version", "skill"].some((key) => Boolean(params.get(key)))
  );
}

export function clearSkillManagementRoute() {
  const url = new URL(window.location.href);
  for (const key of ["import", "version", "draft", "skill", "changes"])
    url.searchParams.delete(key);
  window.history.replaceState(null, "", url.pathname + url.search + url.hash);
}

export type PackageView = {
  importId: string | null;
  versionId: string | null;
  revision: string;
  name: string;
  displayName: string;
  description: string;
  packageVersion: string | null;
  currentPlatformVersion: string | null;
  nextPlatformVersion: string;
  status: string | null;
  ownerName: string;
  state: string;
  files: { path: string; byteSize: number }[];
  tools: {
    sourceKey: string;
    providerKey: string | null;
    providerName: string | null;
    toolKey: string | null;
    description: string | null;
    write: boolean | null;
    matched: boolean;
    available: boolean;
    required: boolean;
  }[];
  archive: {
    archived: boolean;
    revision: string;
    archivedAt: string | null;
    actorName: string | null;
  };
};

export class SkillRequestError extends Error {
  code: string;
  constructor(message: string, code = "") {
    super(message);
    this.code = code;
  }
}

export async function packageRequest<T>(
  url: string,
  init?: RequestInit,
): Promise<T> {
  const response = await apiFetch(url, init);
  if (!response.ok) {
    const body = (await response.json().catch(() => ({}))) as {
      error?: string;
      code?: string;
      details?: { blockers?: { message: string; sourceKey?: string }[] };
    };
    const reasons = body.details?.blockers
      ?.map(
        (item) =>
          `${item.sourceKey ? `${item.sourceKey}：` : ""}${item.message}`,
      )
      .join("；");
    throw new SkillRequestError(
      reasons || body.error || `请求失败（${response.status}）`,
      body.code,
    );
  }
  return response.status === 204
    ? (undefined as T)
    : (response.json() as Promise<T>);
}

export function postJson(value: unknown): RequestInit {
  return {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(value),
  };
}

export const skillDate = (value: string | null) =>
  value
    ? new Date(
        /(?:Z|[+-]\d\d:\d\d)$/.test(value) ? value : `${value}+08:00`,
      ).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false })
    : "—";
