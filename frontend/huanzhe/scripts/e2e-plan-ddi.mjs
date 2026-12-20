import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { chromium } from 'playwright'
import {
  adminHeaders, appHeaders, createPatientIdentity, createPatientSession, createRunId,
  primeProfessionalPage, professionalLogin, requestJson
} from './e2e-shared.mjs'

// Only run against the disposable phase-1.1 stack. The rule table is temporarily
// unavailable for the four server-failure cases.
const { DDI_CONTAINER: db, E2E_BACKEND_BASE_URL: api, E2E_PHARMACIST_BASE_URL: web } = process.env
assert.equal(api, 'http://127.0.0.1:28080')
assert.equal(web, 'http://127.0.0.1:23013')
assert.match(db, /^[a-f0-9]{64}$/)
const inspect = execFileSync('docker', ['inspect', '--format', '{{.Name}} {{.HostConfig.AutoRemove}}', db], { encoding: 'utf8' })
assert.match(inspect.trim(), /^\/yas1[12]-[a-f0-9]{8}-mysql true$/)
function sql(input) {
  return execFileSync('docker', ['exec', '-i', db, 'sh', '-c',
    'MYSQL_PWD=$MYSQL_PASSWORD mysql -N -uyas0 yas0'], { input, encoding: 'utf8' }).trim()
}
function snapshot(patientId) {
  assert.ok(Number.isSafeInteger(patientId))
  const plans = 'SELECT id FROM medication_plan WHERE patient_id=' + patientId
  const rows = sql(`
    SELECT 'plan', id, status, confirmed_at FROM medication_plan WHERE patient_id=${patientId} ORDER BY id;
    SELECT 'orphanItems', COUNT(*) FROM medication_plan_item i LEFT JOIN medication_plan p ON i.plan_id=p.id WHERE p.id IS NULL;
    SELECT 'item', id, plan_id FROM medication_plan_item WHERE plan_id IN (${plans}) ORDER BY id;
    SELECT 'event', plan_id, event_type, id FROM medication_plan_event WHERE plan_id IN (${plans}) ORDER BY id;
    SELECT 'task', t.* FROM medication_dose_task t WHERE patient_id=${patientId} ORDER BY id;
  `).split('\n')
  const tasks = rows.filter(row => row.startsWith('task'))
  return { rows: rows.filter(row => !row.startsWith('task')), tasks: tasks.length,
    taskHash: createHash('sha256').update(tasks.join('\n')).digest('hex') }
}

const session = await professionalLogin(api, {
  username: 'pharmacist', password: process.env.E2E_PHARMACIST_PASSWORD, role: 'pharmacist'
})
const headers = adminHeaders(session.accessToken)
const plans = api + '/admin-api/medication-plans'
const browser = await chromium.launch()
const page = await browser.newPage()
page.setDefaultTimeout(15000)
const button = name => page.getByRole('button', { name, exact: true })
const cases = ['timeout', 'offline', 'http', 'business', 'null', 'missing', 'type', 'invalidCard', 'clear',
  'cancel', 'confirm', 'recheck', 'direct', 'create', 'update', 'switch', 'double', 'retry', 'save', 'saveClear', 'server']
try {
  await primeProfessionalPage(page, web, session)
  for (const name of process.env.DDI_CASES ? process.env.DDI_CASES.split(',') : cases) {
    assert.ok(cases.includes(name))
    console.error('DDI', name)
    const patient = await createPatientSession(api, createPatientIdentity(createRunId()))
    const patientId = (await requestJson(api + '/app-api/patients/me', { headers: appHeaders(patient.accessToken) })).payload.data.id
    const body = { patientId, planName: 'DDI ' + name, status: 'ACTIVE', sourceType: 'MANUAL',
      effectiveFrom: new Date().toISOString(), items: [{ drugName: 'Amlodipine', dosage: '5mg',
        frequencyCode: 'QD', timePoints: ['09:00'], route: 'PO' }] }
    const old = (await requestJson(plans, { method: 'POST', headers, body })).payload.data.id
    const risk = ['cancel', 'confirm'].includes(name)
    const items = risk ? ['阿司匹林', '华法林'].map(drugName => ({ ...body.items[0], drugName })) : body.items
    const draft = (await requestJson(plans, { method: 'POST', headers, body: { ...body, items, status: 'DRAFT' } })).payload.data.id
    const before = snapshot(patientId)
    assert.ok(before.tasks > 0 && before.rows.includes(`plan\t${draft}\tDRAFT\tNULL`))
    const calls = []
    const fault = ['recheck', 'direct', 'create', 'update'].includes(name)
    let broken = false
    function interrupt() {
      sql('RENAME TABLE ddi_rule TO ddi_rule_test_offline')
      broken = true
    }
    try {
      if (['direct', 'create', 'update'].includes(name)) {
        interrupt()
        const suffix = { direct: '/' + draft + '/activate', create: '', update: '/' + draft }[name]
        const result = await requestJson(plans + suffix, { method: name === 'update' ? 'PUT' : 'POST',
          headers, body: name === 'direct' ? { expectedActivePlanId: old } : { ...body, expectedActivePlanId: old }, allowFailure: true })
        calls.push([suffix, result.payload.code])
        assert.equal(result.response.status, 400)
        assert.equal(result.payload.code, 40038)
        assert.equal(result.payload.msg, 'MED_PLAN_DDI_SCREENING_FAILED')
      } else {
        await page.goto(web + '/patient/info?id=' + patientId + '&focus=plan')
        await page.waitForLoadState('networkidle')
        await page.getByText('V2 / #' + draft, { exact: true }).waitFor()
        const activate = button('启用当前版本')
        let release
        const gate = new Promise(resolve => { release = resolve })
        await page.route('**/medication-plans/*/activate', async route => {
          calls.push(new URL(route.request().url()).pathname.split('/').slice(-2).join('/'))
          await route.continue()
        })
        await page.route('**/medication-plans/*/ddi-check', async route => {
          calls.push('check')
          if (name === 'timeout') return route.abort('timedout')
          if (name === 'offline') return route.abort('internetdisconnected')
          if (name === 'http') return route.fulfill({ status: 500, json: {} })
          if (name === 'business') return route.fulfill({ json: { code: 40038 } })
          if (['null', 'missing', 'type', 'invalidCard', 'save'].includes(name) || (name === 'retry' && calls.length === 1)) {
            const data = { null: null, type: { alerts: 'bad' }, invalidCard: { alerts: [null] } }
            return route.fulfill({ json: { code: 0, data: name in data ? data[name] : {} } })
          }
          if (['switch', 'double'].includes(name)) await gate
          if (name === 'recheck') {
            const response = await route.fetch()
            assert.deepEqual((await response.json()).data.alerts, [])
            interrupt()
            return route.fulfill({ response })
          }
          await route.continue()
        })
        if (name === 'server') interrupt()
        const checked = page.waitForRequest('**/medication-plans/*/ddi-check')
        await (name.startsWith('save') ? button('保存并启用') : activate).click()
        const request = await checked
        const checkedId = Number(new URL(request.url()).pathname.split('/').at(-2))
        if (name.startsWith('save')) assert.ok(checkedId > draft)
        else assert.equal(checkedId, draft)
        if (name === 'server') assert.equal((await (await request.response()).json()).code, 40038)
        if (name === 'switch' || name === 'double') {
          if (name === 'switch') await button('新建草稿').click()
          else await activate.evaluate(el => el.click())
          release()
        }
        if (name === 'cancel') await button('取消启用').click()
        else if (name === 'confirm') await button('已知晓风险，确认启用').click()
        const error = page.locator('.panel .el-alert').filter({ hasText: '用药风险筛查未完成' })
        if (name === 'retry') {
          await error.waitFor()
          await activate.click()
        }
        if (name === 'switch' || name === 'cancel') await page.waitForLoadState('networkidle')
        else if (['clear', 'confirm', 'double', 'retry', 'saveClear'].includes(name)) {
          await page.locator('.panel .summary-card').getByText('状态：已启用', { exact: true }).waitFor()
          assert.equal(calls.at(-1), checkedId + '/activate')
        } else await error.waitFor()
        await page.unrouteAll({ behavior: 'wait' })
      }
    } finally {
      if (broken) sql('RENAME TABLE ddi_rule_test_offline TO ddi_rule')
    }
    const after = snapshot(patientId)
    console.log(JSON.stringify({ name, old, draft, calls, before, after }))
    if (['clear', 'confirm', 'double', 'retry', 'saveClear'].includes(name)) {
      const target = name === 'saveClear' ? Number(calls.at(-1).split('/')[0]) : draft
      assert.deepEqual(calls, [...(name === 'retry' ? ['check'] : []), 'check', target + '/activate'])
      assert.ok(after.rows.some(row => row.startsWith(`plan\t${target}\tACTIVE\t`) && !row.endsWith('NULL')))
      assert.ok(after.tasks > before.tasks)
      assert.ok(after.rows.some(row => row.startsWith(`plan\t${old}\tREPLACED\t`)))
      assert.equal(after.rows.filter(row => row.startsWith(`event\t${target}\tACTIVATED\t`)).length, 1)
    } else if (name === 'save') {
      assert.deepEqual(calls, ['check'])
      assert.equal(after.taskHash, before.taskHash)
      assert.ok(before.rows.every(row => after.rows.includes(row)))
      assert.deepEqual(after.rows.filter(row => !before.rows.includes(row)).map(row => row.split('\t')[0]), ['plan', 'item', 'event'])
      assert.ok(after.rows.some(row => row !== `plan\t${draft}\tDRAFT\tNULL` && row.endsWith('\tDRAFT\tNULL')))
      assert.ok(after.rows.some(row => !before.rows.includes(row) && row.includes('\tCREATED\t')))
    } else {
      if (!fault) assert.deepEqual(calls, ['check'])
      if (name === 'recheck') assert.deepEqual(calls, ['check', draft + '/activate'])
      assert.deepEqual(after, before)
    }
  }
} finally {
  await browser.close()
}
