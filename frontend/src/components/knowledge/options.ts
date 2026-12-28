import type { PermissionSnapshot } from "../permissions";
import type { Rules } from "./api";

export type Option = { id: string; name: string; hint?: string; disabled: boolean };
export type Choices = ReturnType<typeof choicesFor>;

export function choicesFor(snapshot: PermissionSnapshot | null) {
  const departments = new Map(snapshot?.directory.departments.map(d => [d.id, d]));
  const members = new Map(snapshot?.directory.users.map(u => [u.id, u]));
  const people: Option[] = (snapshot?.accounts ?? []).map(a => {
    const u = members.get(a.sourceId);
    const dept = departments.get(u?.departmentId ?? "");
    return { id: a.userId, name: u?.name || a.userId, hint: [dept?.name, u?.account].filter(Boolean).join(" · "),
      disabled: a.status !== "0" || u?.status !== "0" || dept?.status !== "0" };
  });
  const skills: Option[] = (snapshot?.skills ?? []).map(s => ({
    id: s.id, name: s.label || s.name, hint: s.name, disabled: s.status !== "0",
  }));
  const teams: Option[] = Array.from(departments.values(), d => ({
    id: d.id, name: d.name, hint: departments.get(d.parentId ?? "")?.name, disabled: d.status !== "0",
  }));
  return { people, skills, teams };
}

export function nameOf(options: Option[], id: string) {
  return options.find(o => o.id === id)?.name || "ID " + id;
}

export function summary({ allow, exclude }: Rules, choices: Choices) {
  const names = [
    ...(allow.all ? ["全员"] : []),
    ...allow.departmentIds.map(id => nameOf(choices.teams, id)),
    ...allow.userIds.map(id => nameOf(choices.people, id)),
    ...allow.roles.map(id => id === "1" ? "平台管理员" : "普通员工"),
  ];
  if (!names.length) return "未授权";
  const denied = [...exclude.departmentIds.map(id => nameOf(choices.teams, id)),
    ...exclude.userIds.map(id => nameOf(choices.people, id))];
  return names.join("、") + (denied.length ? "（排除 " + denied.join("、") + "）" : "");
}
