import { apiFetch } from "@/auth/api";
import type { Directory } from "./OrganizationDirectory";

export type Access = {
  skillId: string;
  mode: "INHERIT" | "GRANT" | "DENY";
  effective: boolean;
  source: string;
};
export type Account = {
  sourceId: string;
  userId: string;
  role: string;
  status: string;
  skills: Access[];
};
export type PermissionSkill = {
  id: string;
  name: string;
  label: string;
  status: string;
  bound: boolean;
};
export type Rule = {
  id: string;
  skillId: string;
  departmentIds: string[];
  reason: string;
  covered: number;
  effective: number;
};
export type PermissionSnapshot = {
  revision: string;
  directory: Directory;
  accounts: Account[];
  skills: PermissionSkill[];
  rules: Rule[];
  lastSyncAt: string | null;
};
export type RuleDraft = {
  id?: string;
  skillId: string;
  departmentIds: string[];
  reason: string;
  expectedRevision: string;
};
export type Preview = {
  added: number;
  existing: number;
  removed: number;
  skipped: number;
  members: {
    id: string;
    name: string;
    departmentId: string | null;
    before: boolean;
    after: boolean;
    result: string;
  }[];
};
export type Change = {
  id: string;
  type: string;
  action: string;
  target: string;
  actor: string;
  time: string;
  reason: string;
  before: unknown;
  after: unknown;
};
export type History = {
  items: Change[];
  total: number;
  page: number;
  size: number;
};
export async function permissionRequest<T>(
  path = "",
  method = "GET",
  body?: unknown,
): Promise<T> {
  const response = await apiFetch("/api/admin/permissions" + path, {
    method,
    ...(body === undefined
      ? {}
      : {
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
        }),
  });
  if (!response.ok) {
    const error = (await response.json().catch(() => ({}))) as {
      error?: string;
      message?: string;
    };
    throw new Error(
      error.error ||
        error.message ||
        "操作失败（" + response.status + "），请刷新后重试",
    );
  }
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}
export function formatPermissionTime(time: string | null) {
  if (!time) return "暂无同步记录";
  const date = new Date(time);
  return Number.isNaN(date.getTime())
    ? time
    : date.toLocaleString("zh-CN", { hour12: false });
}
