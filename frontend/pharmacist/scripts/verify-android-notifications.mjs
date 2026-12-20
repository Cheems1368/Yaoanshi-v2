import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import { readFile, writeFile, mkdir } from 'node:fs/promises'
import { createHash } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'
import { adminHeaders, appHeaders, createPatientIdentity, createPatientSession, professionalLogin, requestJson } from '../../huanzhe/scripts/e2e-shared.mjs'

const exec = promisify(execFile)
const root = resolve(dirname(fileURLToPath(import.meta.url)), '../../..')
const adbPath = process.env.ADB_PATH
if (!adbPath) throw new Error('ADB_PATH is required')
const required = (key) => { if (!process.env[key]) throw new Error(`${key} is required`); return process.env[key] }
const base = 'http://127.0.0.1:8080'
const minutes = Number(process.env.E2E_LOCK_MINUTES || 10)
if (!Number.isFinite(minutes) || minutes <= 0) throw new Error('E2E_LOCK_MINUTES must be positive')
const output = resolve(root, 'tmp/pharmacist-android/lock-screen-results.json')
const adb = async (...args) => (await exec(adbPath, args, { encoding: 'utf8' })).stdout
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, Math.max(0, ms)))
const report = { startedAt: new Date().toISOString(), requestedMinutes: minutes, events: [], lockSamples: [], success: false }
let monitor

async function notificationPresent(orderId) {
  const dump = await adb('shell', 'dumpsys', 'notification', '--package', 'com.yaoanshi.pharmacist')
  return dump.split('\n').some((line) => line.includes('NotificationRecord') && line.includes('com.yaoanshi.pharmacist') && line.includes(`id=${1000 + orderId} `))
}
async function locked() {
  return /\bshowing=true\b/.test(await adb('shell', 'dumpsys', 'window', 'policy'))
}
async function sampleLock() {
  report.lockSamples.push({ at: new Date().toISOString(), locked: await locked() })
}
async function eventCheck(name, action, orderId) {
  const submittedAt = Date.now()
  const result = await action()
  const id = orderId || (Array.isArray(result.payload.data) ? result.payload.data[0]?.workOrderId : result.payload.data.id)
  if (!id) throw new Error(`${name}: response did not identify its work order`)
  let present = false
  while (Date.now() - submittedAt <= 5000) {
    if (await notificationPresent(id)) { present = true; break }
    await sleep(100)
  }
  const row = { name, orderId: id, submittedAt: new Date(submittedAt).toISOString(), observedAfterMs: Date.now() - submittedAt, notificationPresent: present, locked: await locked() }
  report.events.push(row)
  await writeFile(output, JSON.stringify(report, null, 2))
  console.log(JSON.stringify(row))
  if (!present) throw new Error(`${name}: notification not observed within 5 seconds`)
}

try {
  await mkdir(dirname(output), { recursive: true })
  const apk = await readFile(resolve(root, 'frontend/pharmacist/android/app/build/outputs/apk/debug/app-debug.apk'))
  report.apkSha256 = createHash('sha256').update(apk).digest('hex')
  report.model = (await adb('shell', 'getprop', 'ro.product.model')).trim()
  if (await locked()) throw new Error('Unlock the phone and log into the pharmacist app before starting this check')
  const pharmacist = await professionalLogin(base, { username: required('E2E_PHARMACIST_USERNAME'), password: required('E2E_PHARMACIST_PASSWORD'), role: 'pharmacist' })
  const doctor = await professionalLogin(base, { username: required('E2E_DOCTOR_USERNAME'), password: required('E2E_DOCTOR_PASSWORD'), role: 'doctor' })
  const identity = createPatientIdentity(Date.now().toString().slice(-8), '锁屏验收患者')
  const patient = await createPatientSession(base, identity)
  const createOrder = (title) => requestJson(`${base}/app-api/help-orders`, { method: 'POST', headers: appHeaders(patient.accessToken), body: { category: 'MEDICATION_CONSULTATION', title, description: '仅用于软件验收的模拟记录。', priority: 'NORMAL', requiresOfflineEmergency: false } })
  const followup = (await createOrder('锁屏验收：患者追问')).payload.data
  const decision = (await createOrder('锁屏验收：医生结论')).payload.data
  for (const order of [followup, decision]) {
    await requestJson(`${base}/admin-api/help-orders/${order.id}/claim`, { method: 'POST', headers: adminHeaders(pharmacist.accessToken) })
    const saved = (await requestJson(`${base}/admin-api/help-orders/${order.id}`, { headers: adminHeaders(pharmacist.accessToken) })).payload.data
    if (!saved.responsiblePharmacistId || saved.responsiblePharmacistId !== saved.currentHandlerId) throw new Error('Claim did not persist the responsible pharmacist')
  }
  await requestJson(`${base}/admin-api/help-orders/${decision.id}/escalate`, { method: 'POST', headers: adminHeaders(pharmacist.accessToken), body: { note: '软件验收升级说明' } })
  // Remove setup notifications so subsequent events must create new system notifications.
  await adb('shell', 'am', 'start', '-n', 'com.yaoanshi.pharmacist/.MainActivity', '--el', 'orderId', String(followup.id))
  await sleep(1000)
  await adb('shell', 'am', 'start', '-n', 'com.yaoanshi.pharmacist/.MainActivity', '--el', 'orderId', String(decision.id))
  await sleep(1000)
  if (await notificationPresent(followup.id) || await notificationPresent(decision.id)) throw new Error('Setup notifications were not cleared by opening their orders')
  await adb('shell', 'input', 'keyevent', '223')
  for (let i = 0; i < 20 && !(await locked()); i++) await sleep(250)
  if (!(await locked())) throw new Error('Phone did not enter keyguard lock state')
  const lockStarted = Date.now()
  report.lockStartedAt = new Date(lockStarted).toISOString()
  await sampleLock()
  let sampling = false
  monitor = setInterval(async () => {
    if (sampling) return
    sampling = true
    try { await sampleLock(); await writeFile(output, JSON.stringify(report, null, 2)) }
    catch { report.lockSamples.push({ at: new Date().toISOString(), locked: false, error: 'device-unavailable' }) }
    finally { sampling = false }
  }, 30000)
  console.log(JSON.stringify({ stage: 'lock-start', at: report.lockStartedAt, minutes }))
  const until = async (fraction) => sleep(lockStarted + minutes * 60000 * fraction - Date.now())
  await until(0.01)
  await eventCheck('new-order', () => createOrder('锁屏验收：新工单'))
  await until(0.12)
  await eventCheck('new-medication-review', () => requestJson(`${base}/app-api/self-reported-medications`, { method: 'POST', headers: appHeaders(patient.accessToken), body: { drugs: [{ drugName: '锁屏验收自报药', dosage: '软件验收用' }], notes: '仅用于通知验收的模拟记录。' } }))
  await until(0.33)
  await eventCheck('patient-followup', () => requestJson(`${base}/app-api/help-orders/${followup.id}/reply`, { method: 'POST', headers: appHeaders(patient.accessToken), body: { content: '锁屏期间的模拟追问' } }), followup.id)
  await until(0.66)
  await eventCheck('doctor-decision', () => requestJson(`${base}/admin-api/help-orders/${decision.id}/doctor-decision`, { method: 'POST', headers: adminHeaders(doctor.accessToken), body: { decisionResult: 'ADOPTED', content: '软件验收的模拟医生结论，不作医学建议。' } }), decision.id)
  await until(0.97)
  await eventCheck('late-new-order', () => createOrder('锁屏验收：末段新工单'))
  await until(1)
  await sampleLock()
  report.lockDurationMs = Date.now() - lockStarted
  report.completedAt = new Date().toISOString()
  report.success = report.lockSamples.every((sample) => sample.locked) && report.events.every((event) => event.notificationPresent && event.observedAfterMs <= 5000 && event.locked)
  report.acceptanceDurationMet = report.success && report.lockDurationMs >= 10 * 60000
  console.log(JSON.stringify({ stage: 'complete', success: report.success, acceptanceDurationMet: report.acceptanceDurationMet }))
  if (!report.success) process.exitCode = 1
} catch (error) {
  report.error = error.message
  process.exitCode = 1
  console.error(error.message)
} finally {
  clearInterval(monitor)
  await mkdir(dirname(output), { recursive: true })
  await writeFile(output, JSON.stringify(report, null, 2))
}
