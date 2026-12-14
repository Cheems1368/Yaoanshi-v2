import assert from 'node:assert/strict'
import { mkdir, writeFile } from 'node:fs/promises'
import { appLogin, appHeaders, createPatientIdentity, createFamilyIdentity, createPatientSession, requestJson } from './e2e-shared.mjs'

const base = process.env.E2E_BACKEND_BASE_URL || 'http://127.0.0.1:8080'
const run = Date.now().toString().slice(-7)
const checks = []
const call = async (session, path, body, method, allowFailure = false) => requestJson(`${base}${path}`, {
  method: method || (body ? 'POST' : 'GET'), headers: appHeaders(session.accessToken), body, allowFailure
})
const data = async (...args) => (await call(...args)).payload.data
const expectFailure = async (name, session, path, body, method) => {
  const result = await call(session, path, body, method, true)
  assert.equal(result.success, false, name)
  checks.push({ name, result: result.payload.msg })
}
const patient = async suffix => {
  const identity = createPatientIdentity(`${run}${suffix}`, `Family Acceptance ${suffix}`)
  return { ...await createPatientSession(base, identity), identity }
}
const family = async suffix => {
  const identity = createFamilyIdentity(`${run}${suffix}`)
  return { ...await appLogin(base, identity), identity }
}
const invite = (owner, recipient, name = '照护者甲', relationship = '女儿') => data(owner, '/app-api/patients/me/family-bindings', {
  familyMobile: recipient.identity.mobile, familyDisplayName: name, relationshipType: relationship
})
const accept = (recipient, id, name = '照护者甲确认', relationship = '女儿') => data(recipient, `/app-api/family-invitations/${id}/accept`, {
  familyDisplayName: name, relationshipType: relationship
})

const ownerA = await patient('1')
const ownerB = await patient('2')
const caregiverA = await family('3')
const caregiverB = await family('4')
const caregiverC = await family('5')
const invitationA = await invite(ownerA, caregiverA)
assert.equal(invitationA.status, 'PENDING')
assert.equal((await data(caregiverA, '/app-api/auth/me')).accountType, 'PATIENT')
await expectFailure('pending invitation grants no patient data', caregiverA, '/app-api/dose-tasks/today')
await expectFailure('another family cannot accept the invitation', caregiverB, `/app-api/family-invitations/${invitationA.id}/accept`, { familyDisplayName: '其他人', relationshipType: '家属' })
await expectFailure('existing patient identity cannot be converted', ownerA, '/app-api/patients/me/family-bindings', {
  familyMobile: ownerB.identity.mobile, familyDisplayName: '患者本人', relationshipType: '配偶'
})
await expectFailure('duplicate pending invitation is rejected', ownerA, '/app-api/patients/me/family-bindings', {
  familyMobile: caregiverA.identity.mobile, familyDisplayName: '重复', relationshipType: '女儿'
})
await invite(ownerB, caregiverA)
await accept(caregiverA, invitationA.id)
assert.equal((await data(caregiverA, '/app-api/auth/me')).accountType, 'FAMILY')
assert.equal((await data(ownerB, '/app-api/patients/me/family-bindings')).length, 0)
assert.equal((await data(caregiverA, '/app-api/family-invitations')).length, 0)
checks.push({ name: 'acceptance invalidates other invitations and releases capacity', result: 'pass' })

const invitationB = await invite(ownerA, caregiverB, '照护者乙', '儿子')
await expectFailure('pending invitation consumes the second slot', ownerA, '/app-api/patients/me/family-bindings', {
  familyMobile: caregiverC.identity.mobile, familyDisplayName: '第三位', relationshipType: '陪护'
})
await data(caregiverB, `/app-api/family-invitations/${invitationB.id}/reject`, {})
const replacement = await invite(ownerA, caregiverB, '照护者乙', '儿子')
await accept(caregiverB, replacement.id, '照护者乙', '儿子')
await expectFailure('family cannot manage another caregiver', caregiverA, `/app-api/patients/me/family-bindings/${replacement.id}`, null, 'DELETE')
await expectFailure('family cannot enroll as their own patient', caregiverA, '/app-api/patients/bind', {
  mobile: caregiverA.identity.mobile, hospitalPatientId: `FAMILY-SELF-${run}`, name: '不能创建本人档案'
})

const identifier = '11010519491231002X'
const profile = await data(caregiverA, '/app-api/patients/me/profile', { name: '家属完善患者资料', idCard: identifier, idType: '身份证', realNameVerified: true }, 'PUT')
assert.equal(profile.realNameVerified, true)
assert.equal(profile.idCard, null)
assert.equal(JSON.stringify(profile).includes(identifier), false)
assert.equal(profile.careOperator.name, '照护者甲确认')
assert.equal((await data(caregiverA, '/app-api/auth/me')).mobile, caregiverA.identity.mobile)
await data(caregiverA, '/app-api/patients/me/health-profile', { layer1: { allergy: '无', diagnosis: '测试资料' } }, 'PUT')
const report = await data(caregiverA, '/app-api/self-reported-medications', { drugs: [{ drugName: '家属协助记录测试药', dosage: '1片' }], notes: '亲情号验收' })
assert.equal(report[0].careOperator.name, '照护者甲确认')
await data(caregiverA, `/app-api/self-reported-medications/${report[0].id}/withdraw`, {})
const help = await data(caregiverA, '/app-api/help-orders', { category: 'MEDICATION_CONSULT', title: '亲情号求助验收', description: '家属协助提交', priority: 'NORMAL' })
assert.equal(help.events[0].operatorName, '亲情号 · 照护者甲确认（女儿）')
await data(caregiverA, `/app-api/help-orders/${help.id}/reply`, { content: '家属补充说明' })
checks.push({ name: 'shared profile, identity confirmation, health, medication and help flows retain the actual actor', result: 'pass' })

await data(caregiverA, `/app-api/patients/me/family-bindings/${invitationA.id}`, null, 'DELETE')
await expectFailure('old bearer cannot read data after self-unbind', caregiverA, '/app-api/dose-tasks/today')
await expectFailure('old bearer cannot submit operations after self-unbind', caregiverA, '/app-api/self-reported-medications', { drugs: [{ drugName: '不得写入' }] })
const rebound = await invite(ownerA, caregiverA, '更名后的家属', '陪护')
await accept(caregiverA, rebound.id, '更名后的家属', '陪护')
const historical = await data(ownerA, `/app-api/help-orders/${help.id}`)
assert.equal(historical.careOperator.name, '照护者甲确认')
assert.equal(historical.events[0].operatorName, '亲情号 · 照护者甲确认（女儿）')
checks.push({ name: 'history stays frozen after unbind and rebind with a new name', result: 'pass' })

const ownerC = await patient('6')
const ownerD = await patient('7')
const pendingC = await invite(ownerC, caregiverC)
const pendingD = await invite(ownerD, caregiverC)
const simultaneous = await Promise.all([pendingC, pendingD].map(invitation => call(caregiverC, `/app-api/family-invitations/${invitation.id}/accept`, { familyDisplayName: '并发验收家属', relationshipType: '家属' }, 'POST', true)))
assert.equal(simultaneous.filter(result => result.success).length, 1)
assert.equal((await data(caregiverC, '/app-api/patients/me/family-bindings')).length, 1)
checks.push({ name: 'simultaneous acceptance permits exactly one active patient', result: 'pass' })

const ownerE = await patient('8')
const contenders = await Promise.all(['0', '1', '2'].map(family))
const capacityRace = await Promise.all(contenders.map(recipient => call(ownerE, '/app-api/patients/me/family-bindings', {
  familyMobile: recipient.identity.mobile, familyDisplayName: '并发名额验收', relationshipType: '家属'
}, 'POST', true)))
assert.equal(capacityRace.filter(result => result.success).length, 2)
assert.equal((await data(ownerE, '/app-api/patients/me/family-bindings')).length, 2)
checks.push({ name: 'simultaneous invitations cannot exceed two occupied slots', result: 'pass' })

const output = { run, checkedAt: new Date().toISOString(), checks, patientIds: [profile.patientId], helpOrderId: help.id }
await mkdir(new URL('../../../tmp/family-account/', import.meta.url), { recursive: true })
await writeFile(new URL('../../../tmp/family-account/api-acceptance.json', import.meta.url), JSON.stringify(output, null, 2))
console.log(JSON.stringify({ checks: checks.length, result: 'PASS' }))
