// 只按通讯录唯一匹配，发布时使用平台用户 ID，禁止将组织来源 ID 当作登录身份。
export function prepare(template, snapshot, name) {
  const members = snapshot.directory.users.filter(m => m.name === name)
  if (!name || members.length !== 1 || members[0].status !== "0") throw new Error("员工不是唯一有效匹配，未授权。")
  const candidates = snapshot.accounts.filter(a => a.sourceId === members[0].id)
  const id = Number(candidates[0]?.userId)
  if (candidates.length !== 1 || candidates[0].status !== "0" || !Number.isSafeInteger(id)
      || id < 1 || String(id) !== candidates[0].userId) throw new Error("平台账号无法唯一确认，未授权。")
  const role = template.definition
  const tools = role.tools
  if (role.enabled !== false || role.knowledgeBases.length || tools.length !== 2
      || tools.some(t=>t.provider !== "mantianxing")
      || !tools.some(t=>t.name === "room.reserve" && t.requireApproval === true)
      || !tools.some(t=>t.name === "calendar.verify" && t.requireApproval === false))
    throw new Error("模板范围不符，未授权。")
  const audience = {users:[id], departments:[], deniedUsers:[]}
  return {...role,enabled:true,audience,tools:tools.map(t=>({...t,direct:audience}))}
}

export function same(a,b) {
  if (a === b) return true
  if (!a || !b || typeof a !== "object" || typeof b !== "object" || Array.isArray(a) !== Array.isArray(b)) return false
  return Object.keys(a).length === Object.keys(b).length && Object.keys(a).every(k=>Object.hasOwn(b,k) && same(a[k],b[k]))
}
