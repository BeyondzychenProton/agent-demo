import { PermissionDrawer } from "./PermissionDrawer";
const mappingRows = [
  [
    "员工唯一标识",
    "用户 ID",
    "满天星稳定用户 ID；跨端匹配及去重，不使用姓名作为标识。",
  ],
  ["工号（可选）", "工号", "用于搜索，需满天星明确提供；缺省不推断。"],
  ["姓名", "姓名", "显示在用户列表，支持姓名搜索。"],
  [
    "部门及组织关系",
    "所属部门",
    "使用部门 ID 关联组织树，部门迁移后按当前归属重新计算授权。",
  ],
  ["岗位", "岗位", "来源于账号岗位关系，支持一人多岗。"],
  [
    "在职状态（可选）",
    "在职状态",
    "只读展示来源值；登录状态同时受来源账号和平台停用控制。",
  ],
  [
    "组织分组（可选）",
    "人员分组",
    "只显示满天星提供的分组，不按岗位名称自动推断公司领导。",
  ],
  [
    "手机号码",
    "不在本页展示",
    "仅用于登录与满天星服务身份，仍沿用现有安全存储与调用链路。",
  ],
  [
    "平台维护",
    "平台角色",
    "平台管理员或普通员工，角色变更持久化并参与管理端鉴权。",
  ],
  [
    "平台维护",
    "账号状态",
    "平台停用立即撤销会话，后续 OA 同步不会自动解除平台停用。",
  ],
  ["平台维护", "Skill 授权", "按部门规则和个人配置计算，显示当前生效来源。"],
  [
    "来源系统校验",
    "业务数据范围",
    "仍由满天星按当前登录身份校验，平台 Skill 授权不会扩大业务数据范围。",
  ],
];
export function PermissionMappingDrawer({ onClose }: { onClose: () => void }) {
  return (
  <PermissionDrawer
    title="通讯录字段映射"
    subtitle="满天星 OA 通讯录与平台维护字段对照"
    close={onClose}
    busy={false}
    footer={
      <button className="cap-secondary" onClick={onClose}>
        关闭
      </button>
    }
  >
    <div className="cap-hint">
      下表展示业务口径。员工唯一
      ID、部门组织关系、在职状态和分组均以来源系统提供的数据为准。
    </div>
    <table className="permission-mapping-table">
      <thead>
        <tr>
          <th>通讯录字段</th>
          <th>平台字段</th>
          <th>处理方式</th>
        </tr>
      </thead>
      <tbody>
        {mappingRows.map(([source, field, description]) => (
          <tr key={field}>
            <td>{source}</td>
            <td>{field}</td>
            <td>{description}</td>
          </tr>
        ))}
      </tbody>
    </table>
  </PermissionDrawer>
  );
}
