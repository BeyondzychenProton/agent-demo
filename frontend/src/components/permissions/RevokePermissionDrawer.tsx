import { useState } from "react";
import { permissionRequest, type Rule } from "../permissions";
import { PermissionDrawer } from "./PermissionDrawer";
import { usePermissionAction } from "./usePermissionAction";
export type RevokeDraft = { rule: Rule; reason: string; revision: string };
export function RevokePermissionDrawer({ initial, skillName, deptName, onClose, onSaved }: {
  initial: RevokeDraft; skillName: (id: string) => string; deptName: (id: string) => string;
  onClose: () => void; onSaved: (message: string) => Promise<void>;
}) {
  const [revoke, setRevoke] = useState(initial);
  const { busy, formError, perform } = usePermissionAction(onClose, onSaved);
  return (
  <PermissionDrawer
    title="撤销部门授权"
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
          className="cap-primary permission-danger"
          disabled={busy || !revoke.reason.trim()}
          onClick={() =>
            void perform(
              () =>
                permissionRequest(
                  "/rules/" + revoke.rule.id + "/revoke",
                  "POST",
                  {
                    expectedRevision: revoke.revision,
                    reason: revoke.reason,
                  },
                ),
              "部门授权已撤销",
            )
          }
        >
          {busy ? "撤销中…" : "确认撤销"}
        </button>
      </>
    }
  >
    <div className="cap-hint">
      {skillName(revoke.rule.skillId)} ·{" "}
      {revoke.rule.departmentIds.map(deptName).join("、")}
    </div>
    <p className="permission-muted-note">
      撤销当前规则。其他部门规则或个人授权仍可能提供该 Skill 的使用权限。
    </p>
    <label className="permission-reason">
      变更原因 <em>*</em>
      <textarea
        aria-label="撤销原因"
        value={revoke.reason}
        disabled={busy}
        maxLength={500}
        onChange={(e) => setRevoke({ ...revoke, reason: e.target.value })}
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
