import { apiFetch, AuthExpiredError } from "@/auth/api";

export type Rules = {
  allow: { all: boolean; departmentIds: string[]; includeChildren: boolean; userIds: string[]; roles: string[] };
  exclude: { departmentIds: string[]; userIds: string[] };
  skillIds: string[];
};
export type Draft = Rules & { revision: number };
type Metadata = {
  datasetId: string; name: string; description: string | null;
  documentCount: number | null; sourceUpdatedAt: string | null;
};
export type Source = Metadata & { adopted: boolean };
export type Base = Metadata & Draft & {
  id: string; kbKey: string; enabled: boolean; status: "PENDING" | "DISABLED" | "ENABLED";
  sourceStatus: "AVAILABLE" | "UNAVAILABLE"; refreshFailed: boolean; refreshedAt: string;
};
export type Page = { items: Base[]; page: number; size: number; total: number };
export type Sources = { items: Source[]; page: number; size: number; mayHaveMore: boolean };
export type Adoption = { id: string; kbKey: string; datasetId: string; outcome: "CREATED" | "REUSED" | "EXISTING" };
type Invalid = { effect: string; type: "DEPARTMENT" | "USER" | "SKILL"; id: string };
export type Detail = { item: Base; invalidTargets: Invalid[] };
export type Preview = {
  revision: number; total: number; hasAllow: boolean; invalidTargets: Invalid[];
  departments: { departmentId: string; name: string; count: number }[];
  lastUnbindSkillIds: string[];
};
type Withdrawal = { id: string; revision: number; removedRules: number; removedSkillIds: string[]; lastUnbindSkillIds: string[] };

export class RequestError extends Error {
  constructor(readonly status: number, message: string) { super(message); }
}

export function uncertain(error: unknown) {
  return !(error instanceof AuthExpiredError) && (!(error instanceof RequestError) || error.status >= 500);
}

export function message(error: unknown) {
  return error instanceof RequestError || error instanceof AuthExpiredError
    ? error.message : "网络异常，暂时无法读取数据";
}

async function request<T>(path: string, method = "GET", body?: unknown): Promise<T> {
  const response = await apiFetch("/api/admin/knowledge-bases" + path, {
    method,
    ...(body === undefined ? {} : { headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }),
  });
  if (!response.ok) {
    const info = await response.json().catch(() => null);
    throw new RequestError(response.status, info?.error || "请求失败（" + response.status + "）");
  }
  return response.json();
}

const path = (id: string) => "/" + encodeURIComponent(id);
export const kb = {
  list: (keyword: string, status: string, page: number) =>
    request<Page>("?" + new URLSearchParams({ keyword, status, page: String(page), size: "20" })),
  sources: (keyword: string, page: number, size = 10) =>
    request<Sources>("/sources?" + new URLSearchParams({ keyword, page: String(page), size: String(size) })),
  adopt: (datasetIds: string[]) => request<Adoption[]>("/adoptions", "POST", { datasetIds }),
  detail: (id: string) => request<Detail>(path(id)),
  preview: (id: string, draft: Draft) => request<Preview>(path(id) + "/preview", "POST", draft),
  configure: (id: string, draft: Draft, confirmedLastUnbindSkillIds: string[]) =>
    request<Detail>(path(id) + "/configuration", "PUT", { ...draft, confirmedLastUnbindSkillIds }),
  enabled: (item: Base) => request<Detail>(path(item.id) + "/enabled", "PUT",
    { revision: item.revision, enabled: !item.enabled }),
  withdraw: (item: Base, confirmedLastUnbindSkillIds: string[]) =>
    request<Withdrawal>(path(item.id) + "/withdraw", "POST", { revision: item.revision, confirmedLastUnbindSkillIds }),
};

export function draftOf({ allow, exclude, skillIds, revision }: Base): Draft {
  return { allow, exclude, skillIds, revision };
}

// 只接受恰好下一版的完整回读。服务端会重新排序数组，未选部门时包含下级开关不落库。
export function matchesSave(item: Base, draft: Draft) {
  const same = (a: string[], b: string[]) => a.length === b.length && a.every(id => b.includes(id));
  return item.revision === draft.revision + 1 && item.allow.all === draft.allow.all
    && (!draft.allow.departmentIds.length || item.allow.includeChildren === draft.allow.includeChildren)
    && same(item.allow.departmentIds, draft.allow.departmentIds) && same(item.allow.userIds, draft.allow.userIds)
    && same(item.allow.roles, draft.allow.roles) && same(item.exclude.departmentIds, draft.exclude.departmentIds)
    && same(item.exclude.userIds, draft.exclude.userIds) && same(item.skillIds, draft.skillIds);
}

// 目录没有单独的详情接口。按名称缩小分页范围后仍须核对源库 ID。
export async function checkSource(item: Metadata) {
  for (let page = 1; ; page++) {
    const data = await kb.sources(item.name, page, 100);
    const row = data.items.find(source => source.datasetId === item.datasetId);
    if (row || !data.mayHaveMore || !data.items.length) return row;
  }
}
