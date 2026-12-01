import { useState } from "react";
import type { Member } from "../OrganizationDirectory";
import { permissionRequest, type Account, type PermissionSkill } from "../permissions";
import { PermissionDrawer } from "./PermissionDrawer";
import { usePermissionAction } from "./usePermissionAction";
export type PersonDraft = {
  member: Member;
  account: Account;
  role: string;
  status: string;
  overrides: Record<string, string>;
  reason: string;
  expectedRevision: string;
};

export function PersonPermissionDrawer({ initial, currentUserId, skills, deptName, onClose, onSaved }: {
  initial: PersonDraft; currentUserId?: number; skills: PermissionSkill[];
  deptName: (id: string) => string; onClose: () => void; onSaved: (message: string) => Promise<void>;
}) {
  const [person, setPerson] = useState(initial);
  const self = person.account.userId === String(currentUserId);
  const { busy, formError, perform } = usePermissionAction(onClose, onSaved);
  return (
  <PermissionDrawer
    title="配置权限"
    subtitle={
      person.member.name +
      " · " +
      (person.member.employeeNo || person.member.account)
    }
    close={onClose}
    busy={busy}
    footer={
      <>
        <button
          className="cap-secondary"
          disabled={busy}
          onClick={onClose}
        >
          取消
        </button>
        <button
          className="cap-primary"
          disabled={busy || !person.reason.trim()}
          onClick={() =>
            void perform(
              () =>
                permissionRequest(
                  "/users/" + person.account.userId,
                  "PUT",
                  {
                    expectedRevision: person.expectedRevision,
                    role: person.role,
                    status: person.status,
                    overrides: person.overrides,
                    reason: person.reason,
                  },
                ),
              "权限已保存，变更已记录",
            )
          }
        >
          {busy ? "保存中…" : "保存权限"}
        </button>
      </>
    }
  >
    <dl className="permission-person-profile">
      {[
        [
          "所属部门",
          person.member.departmentId
            ? deptName(person.member.departmentId)
            : "未分配",
        ],
        [
          "岗位",
          person.member.posts?.map((p) => p.postName).join("、") ||
            "未提供",
        ],
        ["员工 ID", person.member.id],
        ["在职状态", person.member.employmentStatus || "未提供"],
      ].map(([name, value]) => (
        <div key={name}>
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
    <div className="permission-person-settings">
      <label>
        平台角色
        <select
          aria-label="平台角色"
          disabled={busy || self}
          value={person.role}
          onChange={(e) => setPerson({ ...person, role: e.target.value })}
        >
          <option value="0">普通员工</option>
          <option value="1">平台管理员</option>
        </select>
      </label>
      <label>
        账号状态
        <select
          aria-label="账号状态"
          disabled={busy || self || person.member.status !== "0"}
          value={person.status}
          onChange={(e) =>
            setPerson({ ...person, status: e.target.value })
          }
        >
          <option value="0">已启用</option>
          <option value="1">已停用</option>
        </select>
      </label>
      <label>
        业务数据范围
        <select aria-label="业务数据范围" disabled value="source">
          <option value="source">沿用满天星当前身份范围</option>
        </select>
      </label>
    </div>
    {self && (
      <p className="permission-muted-note">
        当前账号保持管理员身份和启用状态。
      </p>
    )}
    {person.member.status !== "0" && (
      <p className="permission-muted-note">
        来源账号已停用，需先在满天星恢复。
      </p>
    )}
    <div className="permission-section-heading">
      <h3>Skill 授权</h3>
      <small>显示当前生效来源</small>
    </div>
    <div className="permission-skill-list">
      {skills.map((skill) => {
        const access = person.account.skills.find(
          (s) => s.skillId === skill.id,
        );
        const mode = person.overrides[skill.id] ?? "INHERIT";
        return (
          <div className="permission-person-row" key={skill.id}>
            <div>
              <strong>{skill.label}</strong>
              <small className={access?.effective ? "admin-green" : ""}>
                {access?.source ?? "未授权"}
                {mode !== access?.mode ? " · 待保存" : ""}
              </small>
            </div>
            <select
              aria-label={skill.label + "授权方式"}
              disabled={busy}
              value={mode}
              onChange={(e) =>
                setPerson({
                  ...person,
                  overrides: {
                    ...person.overrides,
                    [skill.id]: e.target.value,
                  },
                })
              }
            >
              <option value="INHERIT">跟随部门</option>
              <option value="GRANT">个人授权</option>
              <option value="DENY">个人排除</option>
            </select>
          </div>
        );
      })}
      {!skills.length && (
        <p className="admin-empty">暂无已发布 Skill</p>
      )}
    </div>
    <p className="permission-muted-note">
      个人排除优先生效。部门规则控制 Skill
      可用性，业务数据仍按原有范围校验。
    </p>
    <label className="permission-reason">
      变更原因 <em>*</em>
      <textarea
        aria-label="变更原因"
        maxLength={500}
        value={person.reason}
        disabled={busy}
        onChange={(e) => setPerson({ ...person, reason: e.target.value })}
        placeholder="说明本次权限变更的原因"
      />
    </label>
    {formError && (
      <p className="cap-error" role="alert">
        {formError}
      </p>
    )}
  </PermissionDrawer>
  );
}
