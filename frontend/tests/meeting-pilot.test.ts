import test from "node:test"
import assert from "node:assert/strict"
import {readFileSync} from "node:fs"
import {prepare,same} from "../scripts/meeting-pilot.mjs"

const template=JSON.parse(readFileSync(new URL("../../ag-ui/src/test/resources/pilot/会议服务试点.json",import.meta.url),"utf8"))
const person={name:"测试员工",id:"101",status:"0"}
const account={sourceId:"101",userId:"202",status:"0"}
const data=(users=[person],accounts=[account])=>({directory:{users},accounts})

test("单人试点只取平台账号，岗位和两项工具范围一致，回读拒绝新增授权",()=>{
  const def=prepare(template,data(),person.name)
  assert.equal(template.definition.enabled,false)
  assert.equal(def.enabled,true)
  for(const item of [def.audience,...def.tools.map(t=>t.direct)]) assert.deepEqual(item,{users:[202],departments:[],deniedUsers:[]})
  const copy=JSON.parse(JSON.stringify(def))
  assert.ok(same(copy,def))
  copy.tools[0].direct.users.push(203)
  assert.ok(!same(copy,def))
})

test("同名、停用、缺失、账号不唯一或编号溢出均拒绝发布",()=>{
  for(const bad of [data([]),data([person,person]),data([{...person,status:"1"}]),data([person],[]),
      data([person],[account,account]),data([person],[{...account,status:"1"}]),
      data([person],[{...account,userId:"9007199254740993"}])])
    assert.throws(()=>prepare(template,bad,person.name))
  const changed=structuredClone(template)
  changed.definition.tools[0].requireApproval=false
  assert.throws(()=>prepare(changed,data(),person.name))
})
