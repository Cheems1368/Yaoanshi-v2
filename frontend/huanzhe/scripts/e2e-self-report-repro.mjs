import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { chromium } from 'playwright'
import {
  adminHeaders, appHeaders, createPatientIdentity, createPatientSession, createRunId,
  primePatientPage, primeProfessionalPage, professionalLogin, requestJson
} from './e2e-shared.mjs'

// Diagnostic run only. A10 and B06 temporarily rename the rule table in a disposable MySQL.
const { DDI_CONTAINER: db, E2E_BACKEND_BASE_URL: api, E2E_PHARMACIST_BASE_URL: web,
  E2E_PATIENT_BASE_URL: app, EVIDENCE_DIR: out } = process.env
assert.equal(api, 'http://127.0.0.1:28080')
assert.equal(web, 'http://127.0.0.1:23013')
assert.equal(app, 'http://127.0.0.1:3001')
assert.match(db, /^[a-f0-9]{64}$/)
const info = execFileSync('docker', ['inspect', '--format',
  '{{.Name}} {{.HostConfig.AutoRemove}} {{(index (index .NetworkSettings.Ports "3306/tcp") 0).HostPort}}', db], { encoding: 'utf8' })
assert.match(info.trim(), /^\/yas12-[a-f0-9]{8}-mysql true 28306$/)
mkdirSync(out, { recursive: true })
function sql(input) {
  return execFileSync('docker', ['exec', '-i', db, 'sh', '-c',
    'MYSQL_PWD=$MYSQL_PASSWORD mysql --default-character-set=utf8mb4 -NB -uyas0 yas0'],
  { input, encoding: 'utf8' }).trim().split('\n').filter(Boolean).map(line => line.split('\t'))
}
const A = '阿司匹林'
const B = '华法林'
const C = '模拟药C'
const rules = sql("SELECT rule_code,drug_a_name,drug_b_name,severity,status FROM ddi_rule WHERE deleted=0 AND status='ACTIVE' AND severity='HIGH'")
assert.ok(rules.some(row => row.includes(A) && row.includes(B)))
const plans = api + '/admin-api/medication-plans'
const orders = api + '/admin-api/help-orders'
const reports = api + '/app-api/self-reported-medications'
const session = await professionalLogin(api, {
  username: 'pharmacist', password: process.env.E2E_PHARMACIST_PASSWORD, role: 'pharmacist'
})
const headers = adminHeaders(session.accessToken)
const browser = await chromium.launch()
const page = await browser.newPage({ viewport: { width: 1440, height: 1050 } })
page.setDefaultTimeout(12000)
const button = name => page.getByRole('button', { name, exact: true })
const drug = (drugName, dosage = '模拟量A') => ({ drugName, dosage })
const cards = alerts => alerts?.map(({ drugA, drugB, severity }) => ({ drugA, drugB, severity })) ?? null
// Re-login can invalidate the first pharmacist session. Run B02 last.
const verifyTransfer = process.env.DDI_VERIFY_TRANSFER === '1'
const verifyScreening = process.env.DDI_VERIFY_SCREENING === '1'
const all = ['A01', 'A02', 'A03', 'A04', 'A05', 'A06', 'A07', 'A08', 'A09', 'A10', 'A11', 'A12',
  'B01', 'B03', 'B04', 'B05', 'B06', 'B07', 'B08', 'B09', 'B10', 'B11', 'B12',
  'B03F', 'B03C', 'B03R', 'C01', 'B02']

const checks = [...all.slice(0, 12), 'A13', 'A14']
const transferCases = [...all.filter(id => id.startsWith('B') && id !== 'B02'), 'D01', 'D02', 'D03', 'D04', 'D05', 'D06', 'D07', 'D08', 'D09', 'B02']
async function run(id) {
  assert.ok((verifyTransfer ? transferCases : verifyScreening ? checks : all).includes(id))
  const file = join(out, id)
  assert.ok(!existsSync(file + '.json'), 'Choose a new evidence directory')
  const identity = createPatientIdentity(createRunId(), 'Case' + id)
  const user = await createPatientSession(api, identity)
  const auth = appHeaders(user.accessToken)
  const pid = (await requestJson(api + '/app-api/patients/me', { headers: auth })).payload.data.id
  assert.ok(Number.isSafeInteger(pid))
  const result = { id, pid, rules, calls: [], states: [] }
  const shot = (target, label) => {
    if (verifyTransfer && !['B03-draft', 'B03-after', 'B10-form', 'D07-dose'].includes(id + '-' + label)) return
    return target.screenshot({ path: file + '-' + label + '.png' })
  }
  const recordWrite = response => {
    const path = new URL(response.url()).pathname
    if (response.request().method() !== 'GET' && /^\/admin-api\/medication-plans(\/\d+)?$/.test(path)) {
      result.calls.push([path, response.status(), response.request().method()])
    }
  }
  page.on('response', recordWrite)
  const post = async (url, body, h = headers) => {
    const { response, payload } = await requestJson(url, { method: 'POST', headers: h, body, allowFailure: true })
    result.calls.push([url.slice(api.length), response.status, payload.code])
    return payload
  }
  const report = async (names, priority = 'NORMAL') => {
    const url = reports + '?priority=' + priority
    const body = { drugs: names.map(n => drug(n)) }
    let response = await post(url, body, auth)
    if (verifyScreening && id === 'A11' && names[0] === B) {
      assert.equal(response.code, 409)
      assert.equal(response.msg, 'DDI_CONFIRMATION_REQUIRED')
      assert.equal(sql(`SELECT count(*) FROM help_order WHERE patient_id=${pid}`)[0][0], '1')
      body.confirmationToken = response.data.confirmationToken
      const [first, replay] = await Promise.all([post(url, body, auth), post(url, body, auth)])
      assert.equal(first.data[0].workOrderId, replay.data[0].workOrderId)
      response = first
    }
    assert.equal(response.code, 200)
    return response.data[0]
  }
  const action = record => orders + '/' + record.workOrderId + '/self-reported-medications/' + record.id
  const acknowledge = async record => assert.equal((await post(action(record) + '/acknowledge')).code, 200)
  const plan = async (items, status = 'DRAFT', patientId = pid) => {
    const response = await post(plans, { patientId, planName: 'Plan ' + id, status, sourceType: 'MANUAL',
      effectiveFrom: new Date().toISOString(), items: items.map(item => ({
        ...item, frequencyCode: 'QD', timePoints: ['09:00'], route: 'PO' })) })
    assert.equal(response.code, 200)
    return response.data
  }
  async function snapshot(stage, probe = false) {
    const state = { stage }
    if (probe) {
      const response = await post(api + '/app-api/ddi/screen', { newDrugNames: [B] }, auth)
      assert.equal(response.code, 200)
      state.probe = cards(response.data.alerts)
    }
    const p = 'SELECT id FROM medication_plan WHERE patient_id=' + pid
    state.rows = sql(`
      SELECT 'report',id,drug_name,dosage,status,work_order_id,transferred_plan_item_id FROM self_reported_medication WHERE patient_id=${pid} ORDER BY id;
      SELECT 'order',id,category,priority,status,closed_at FROM help_order WHERE patient_id=${pid} ORDER BY id;
      SELECT 'reply',id,help_order_id,event_type,to_status FROM help_order_event WHERE help_order_id IN (SELECT id FROM help_order WHERE patient_id=${pid}) ORDER BY id;
      SELECT 'plan',id,version_no,status,confirmed_at FROM medication_plan WHERE patient_id=${pid} ORDER BY id;
      SELECT 'item',id,plan_id,drug_name,dosage,sort_order FROM medication_plan_item WHERE plan_id IN (${p}) ORDER BY id;
      SELECT 'tasks',plan_id,status,deleted+0,COUNT(*) FROM medication_dose_task WHERE patient_id=${pid} GROUP BY plan_id,status,deleted;
      SELECT 'event',id,plan_id,event_type FROM medication_plan_event WHERE plan_id IN (${p}) ORDER BY id;
    `)
    if (verifyScreening) {
      state.screening = sql(`SELECT priority,screening_status,screening_risk_level,screening_failure_code
        FROM help_order WHERE patient_id=${pid} ORDER BY id`)
    }
    if (verifyTransfer) {
      state.sources = sql(`SELECT id,source_self_reported_medication_id FROM medication_plan_item WHERE plan_id IN (${p}) ORDER BY id`)
    }
    result.states.push(state)
  }
  let offline = false
  function fault() {
    sql('RENAME TABLE ddi_rule TO ddi_rule_yas12_unavailable')
    offline = true
  }
  function restore() {
    if (offline) sql('RENAME TABLE ddi_rule_yas12_unavailable TO ddi_rule')
    offline = false
  }
  async function detail(orderId) {
    const response = await requestJson(orders + '/' + orderId, { headers, allowFailure: true })
    return { code: response.payload.code, alerts: cards(response.payload.data?.patientContext?.medicationRiskCards) }
  }
  async function openOrder(orderId) {
    await page.goto(web + '/workorders', { waitUntil: 'networkidle' })
    const queue = page.locator('.queue-card')
    const current = queue.filter({ hasText: identity.patientName }).first()
    await current.waitFor()
    result.queue = { rank: 1 + (await queue.locator('.queue-card__name').allTextContents()).indexOf(identity.patientName),
      urgent: (await current.innerText()).includes('紧急'),
      badges: (await queue.allTextContents()).map(text => text.includes('紧急')) }
    await shot(page, 'queue')
    await current.click()
    await page.waitForURL(url => url.searchParams.get('id') === String(orderId))
    await page.locator('.srm-panel .srm-item').first().waitFor()
    await page.waitForLoadState('networkidle')
    result.detail = await detail(orderId)
    await shot(page, 'detail')
  }
  async function batch() {
    if (id === 'A04') await plan([drug(A)], 'ACTIVE')
    if (['A05', 'A06', 'A09', 'A10', 'A11'].includes(id)) {
      const record = await report([A])
      if (id !== 'A06') await acknowledge(record)
    }
    const names = { A01: [A], A02: [A, B], A03: [B, A], A07: [A, B, C], A08: [A, A, B], A12: [C] }[id] || [B]
    result.input = names
    await snapshot('initial')
    let orderId
    if (['A11', 'A12'].includes(id)) {
      const screen = await post(api + '/app-api/ddi/screen', { newDrugNames: names }, auth)
      result.alerts = cards(screen.data.alerts)
      result.priority = id === 'A11' ? 'NORMAL' : 'URGENT'
      orderId = (await report(names, result.priority)).workOrderId
    } else {
      const patient = await browser.newPage({ viewport: { width: 430, height: 932 } })
      try {
        await primePatientPage(patient, app, user, { bound: true, hasActivePlan: id === 'A04' })
        await patient.goto(app + '/self-reported-medications', { waitUntil: 'networkidle' })
        for (const [i, name] of names.entries()) {
          if (i) await patient.locator('.add-drug-btn').click()
          await patient.locator('.drug-input-wrap input').nth(i).fill(name)
        }
        if (id === 'A09') await patient.route('**/app-api/ddi/screen', route => route.abort('timedout'))
        if (id === 'A10') fault()
        const screened = patient.waitForRequest('**/app-api/ddi/screen')
        if (verifyScreening && ['A09', 'A10'].includes(id)) patient.once('dialog', dialog => dialog.accept())
        let submitted = patient.waitForResponse(r => r.url().includes('/app-api/self-reported-medications') && r.request().method() === 'POST')
        await patient.locator('.form-card .submit-btn').click()
        const request = await screened
        const response = await request.response()
        const payload = response && await response.json()
        result.calls.push(['screen', response?.status() ?? request.failure()?.errorText, payload?.code])
        result.alerts = cards(payload?.data?.alerts)
        if (verifyScreening && id === 'A09') {
          const retry = await (await submitted).json()
          assert.equal(retry.code, 409)
          result.alerts = cards(retry.data.alerts)
          submitted = patient.waitForResponse(r => r.url().includes('/app-api/self-reported-medications') && r.request().method() === 'POST')
        }
        if (verifyScreening && id === 'A06') assert.ok(payload.data.alerts[0].sources.includes('PENDING'))
        if (result.alerts?.length) {
          await patient.locator('ion-modal .ddi-alert').first().waitFor()
          await shot(patient, 'alert')
          await patient.getByText('已知晓，继续提交', { exact: true }).click()
        }
        const saved = await submitted
        const data = await saved.json()
        result.priority = new URL(saved.url()).searchParams.get('priority')
        result.submitted = saved.request().postDataJSON().drugs.map(d => d.drugName)
        result.calls.push(['submit', saved.status(), data.code])
        assert.equal(data.code, 200)
        orderId = data.data[0].workOrderId
        await patient.locator('.med-item .med-name').filter({ hasText: names[0] }).first().waitFor()
        await shot(patient, 'patient')
        if (offline) result.detailWhileOffline = await detail(orderId)
      } finally {
        restore()
        await patient.close()
      }
    }
    result.orderId = orderId
    await snapshot('submitted')
    await openOrder(orderId)
    await snapshot('opened')
    if (verifyScreening) {
      const pending = id === 'A10'
      const high = !pending && !['A01', 'A12'].includes(id)
      const state = result.states.at(-1)
      assert.deepEqual(state.screening.at(-1).slice(0, 3), [
        high ? 'URGENT' : 'NORMAL', pending ? 'PENDING_RECHECK' : 'COMPLETED', pending ? 'NULL' : high ? 'HIGH' : 'NONE'
      ])
      assert.equal(result.queue.urgent, high)
      assert.equal(result.detail.alerts.length, high ? 1 : 0)
      if (!pending) assert.equal(result.alerts.length, high ? 1 : 0)
      if (pending) {
        assert.equal(result.detailWhileOffline.code, 200)
        const row = state.rows.filter(r => r[0] === 'report').at(-1)
        const prefix = orders + '/' + orderId + '/self-reported-medications'
        for (const route of ['/acknowledge', '/mark-transferred?planItemId=1']) {
          assert.equal((await post(prefix + '/' + row[1] + route)).msg, 'DDI_RECHECK_REQUIRED')
        }
        assert.ok(await button('已知晓').first().isDisabled())
        await button('重新筛查').click()
        await page.locator('.srm-panel .ddi-risk-card').first().waitFor()
        await snapshot('rescreened')
        assert.deepEqual(result.states.at(-1).screening.at(-1).slice(0, 3), ['URGENT', 'COMPLETED', 'HIGH'])
        await shot(page, 'rescreened')
      }
    }
  }
  async function queueChecks() {
    const pair = rules.find(row => row.includes(A) && row.includes(B))
    assert.match(pair[0], /^[A-Za-z0-9_-]+$/)
    const setSeverity = level => sql(`UPDATE ddi_rule SET severity='${level}' WHERE rule_code='${pair[0]}'`)
    let medium
    try {
      setSeverity('MEDIUM')
      const body = { drugs: [drug(A), drug(B)] }
      const preview = await post(reports, body, auth)
      assert.equal(preview.code, 409)
      assert.equal(preview.data.alerts[0].severity, 'MEDIUM')
      const confirmed = await post(reports, { ...body, confirmationToken: preview.data.confirmationToken }, auth)
      medium = confirmed.data[0]
      assert.equal(medium.screeningRiskLevel, 'MEDIUM')
    } finally {
      setSeverity('HIGH')
    }
    fault()
    const pending = await post(reports, { drugs: [drug(C), drug(B)] }, auth)
    const [first, second] = pending.data
    const url = orders + '/' + first.workOrderId
    const retry = url + '/self-reported-medications/rescreen'
    assert.equal((await post(retry)).data, 'PENDING_RECHECK')
    assert.equal((await post(url + '/claim')).code, 200)
    assert.equal((await post(url + '/close', {})).msg, 'DDI_RECHECK_REQUIRED')
    assert.equal((await post(reports + '/' + first.id + '/withdraw', {}, auth)).code, 200)
    restore()
    const normal = await report([C])
    const queue = []
    for (let n = 1; n <= 30; n++) {
      const { payload } = await requestJson(orders + '?status=SUBMITTED,PHARMACIST_IN_PROGRESS&pageSize=3&pageNo=' + n, { headers })
      queue.push(...payload.data.list)
      if (queue.length >= payload.data.total) break
    }
    const ranks = queue.map(row => row.priority === 'URGENT' ? 0 : row.screeningStatus === 'PENDING_RECHECK'
      ? 1 : row.screeningRiskLevel === 'MEDIUM' ? 2 : 3)
    assert.deepEqual(ranks, [...ranks].sort())
    assert.deepEqual([...new Set(ranks)], [0, 1, 2, 3])
    assert.equal(new Set(queue.map(row => row.id)).size, queue.length)
    result.ranks = ranks
    assert.ok(queue.findIndex(row => row.id === medium.workOrderId) < queue.findIndex(row => row.id === normal.workOrderId))
    await page.setViewportSize({ width: 412, height: 915 })
    await page.goto(web + '/mobile/workorders', { waitUntil: 'networkidle' })
    await page.locator('.order-card').filter({ hasText: '筛查待核' }).first().waitFor()
    await page.locator('.order-card').filter({ hasText: '中风险' }).first().waitFor()
    await shot(page, 'mobile-queue')
    await page.goto(web + '/mobile/workorders/' + first.workOrderId, { waitUntil: 'networkidle' })
    await page.locator('.srm-panel .srm-item').first().waitFor()
    assert.equal(await page.locator('.srm-panel .srm-item').count(), 1)
    assert.ok(await button('已知晓').first().isDisabled())
    await page.locator('.srm-panel').scrollIntoViewIfNeeded()
    await shot(page, 'mobile-pending')
    await snapshot('partial')
    const [retryResult, ack] = await Promise.all([post(retry), post(action(second) + '/acknowledge')])
    assert.equal(retryResult.data, 'COMPLETED')
    assert.ok([200, 409].includes(ack.code))
    if (ack.code === 409) await acknowledge(second)
    await snapshot('resolved')
    assert.equal(result.states.at(-1).rows.find(row => row[0] === 'report' && Number(row[1]) === second.id)[4], 'ACTIVE')
    await page.setViewportSize({ width: 1440, height: 1050 })
  }
  async function failureChecks() {
    const migration = readFileSync(new URL('../../../backend-v2/src/main/resources/db/migration/V16__self_report_screening.sql', import.meta.url), 'utf8')
    result.migration = sql(`
      CREATE TEMPORARY TABLE help_order (
        id INT, tenant_id BIGINT, category VARCHAR(64), status VARCHAR(40), priority VARCHAR(16), deleted INT
      );
      INSERT INTO help_order VALUES
        (1,1,'NEW_MEDICATION_REVIEW','SUBMITTED','URGENT',0),
        (2,1,'NEW_MEDICATION_REVIEW','PHARMACIST_IN_PROGRESS','NORMAL',0),
        (3,1,'NEW_MEDICATION_REVIEW','CLOSED','NORMAL',0),
        (4,1,'OTHER','SUBMITTED','NORMAL',0);
      ${migration}
      SELECT priority,screening_status FROM help_order ORDER BY id;`)
    assert.deepEqual(result.migration, [['URGENT', 'PENDING_RECHECK'], ['NORMAL', 'PENDING_RECHECK'],
      ['NORMAL', 'NULL'], ['NORMAL', 'NULL']])
    const body = { drugs: [drug(A), drug(B)] }
    const pair = rules.find(row => row.includes(A) && row.includes(B))
    assert.match(pair[0], /^[A-Za-z0-9_-]+$/)
    let preview
    try {
      sql(`UPDATE ddi_rule SET severity='MEDIUM' WHERE rule_code='${pair[0]}'`)
      preview = await post(reports, body, auth)
      assert.equal(preview.code, 409)
    } finally {
      sql(`UPDATE ddi_rule SET severity='HIGH' WHERE rule_code='${pair[0]}'`)
    }
    const changed = await post(reports, { ...body, confirmationToken: preview.data.confirmationToken }, auth)
    assert.equal(changed.code, 409)
    assert.equal(changed.data.alerts[0].severity, 'HIGH')
    sql(`ALTER TABLE self_reported_medication ADD CONSTRAINT yas13_write_check CHECK (patient_id <> ${pid})`)
    try {
      const failed = await post(reports, { ...body, confirmationToken: changed.data.confirmationToken }, auth)
      assert.notEqual(failed.code, 200)
      await snapshot('rolled-back')
      assert.equal(result.states.at(-1).rows.length, 0)
    } finally {
      sql('ALTER TABLE self_reported_medication DROP CHECK yas13_write_check')
    }
    const saved = await post(reports, { ...body, confirmationToken: changed.data.confirmationToken }, auth)
    assert.equal(saved.code, 200)
    await snapshot('retried')
    const other = await createPatientSession(api, createPatientIdentity(createRunId(), 'OtherA14'))
    const denied = await post(reports + '/' + saved.data[0].id + '/withdraw', {}, appHeaders(other.accessToken))
    assert.notEqual(denied.code, 200)
    sql('RENAME TABLE ddi_rule TO ddi_rule_yas13_slow')
    try {
      sql('CREATE VIEW ddi_rule AS SELECT * FROM ddi_rule_yas13_slow WHERE IF(id=(SELECT MIN(id) FROM ddi_rule_yas13_slow), SLEEP(7), 0)=0')
      const started = Date.now()
      const delayed = await post(reports, { drugs: [drug(C)] }, auth)
      result.delayMs = Date.now() - started
      assert.equal(delayed.code, 200)
      assert.equal(delayed.data[0].screeningStatus, 'PENDING_RECHECK')
      await snapshot('timeout')
    } finally {
      sql('DROP VIEW IF EXISTS ddi_rule; RENAME TABLE ddi_rule_yas13_slow TO ddi_rule')
    }
  }
  async function transfer() {
    if (id === 'C01') {
      const old = await plan([drug(A)], 'ACTIVE')
      await snapshot('one-active', true)
      const draft = await plan([drug(C)])
      const url = plans + '/' + draft.id + '/activate'
      const expected = { expectedActivePlanId: old.id }
      assert.equal((await post(url, expected)).code, 200)
      await snapshot('replaced', true)
      const replaced = result.states.at(-1)
      assert.deepEqual(result.states.map(state => state.probe.length), [1, 0])
      assert.deepEqual(replaced.rows.filter(row => row[0] === 'plan').map(row => row[3]), ['REPLACED', 'ACTIVE'])
      const taskRows = () => sql('SELECT id,plan_id,deleted+0,status,last_effective_checkin_id FROM medication_dose_task WHERE patient_id=' + pid + ' ORDER BY id')
      const tasks = taskRows()
      assert.ok(tasks.some(row => row[1] === String(old.id) && row[2] === '1'))
      assert.ok(tasks.some(row => row[1] === String(draft.id) && row[2] === '0'))
      assert.equal((await post(url, expected)).code, 200)
      await snapshot('retry', true)
      assert.deepEqual(result.states.at(-1).rows, replaced.rows)
      assert.deepEqual(taskRows(), tasks)
      await page.goto(web + '/patient/info?id=' + pid + '&focus=plan', { waitUntil: 'networkidle' })
      await shot(page, 'latest')
      return
    }
    const active = id.startsWith('B03')
    const record = await report([A])
    result.orderId = record.workOrderId
    if (active) await acknowledge(record)
    const bound = { ...drug(A), sourceSelfReportedMedicationId: record.id }
    const activate = (draft, body) => post(plans + '/' + draft.id + '/activate', body)
    if (id === 'D08') {
      const item = { ...bound, frequencyCode: 'QD', timePoints: ['09:00'] }
      for (const [status, items] of [['ACTIVE', [item]], ['DRAFT', [item, item]], ['DRAFT', [{ ...item, drugName: C }]]]) {
        const denied = await post(plans, { patientId: pid, planName: 'Malformed', status, items })
        assert.equal(denied.code, 400)
      }
      await snapshot('denied', true)
      assert.ok(!result.states[0].rows.some(row => row[0] === 'plan'))
      return
    }
    if (id.startsWith('D') && !['D07', 'D09'].includes(id)) {
      const second = id === 'D04' ? await report([C]) : null
      const items = second ? [bound, { ...drug(C), sourceSelfReportedMedicationId: second.id }] : [bound]
      if (id === 'D01') bound.dosage = '模拟量B'
      const draft = await plan(items)
      const item = draft.items[0]
      const mark = () => post(action(record) + '/mark-transferred?planItemId=' + item.id)
      assert.notEqual((await mark()).code, 200)
      await snapshot('draft', true)
      if (id === 'D01') {
        const confirmation = { planItemId: item.id, sourceSelfReportedMedicationId: record.id,
          originalDosage: '模拟量A', targetDosage: '模拟量B' }
        for (const dosageConfirmations of [[], [confirmation, confirmation], [{ ...confirmation, originalDosage: '伪造' }],
          [{ ...confirmation, targetDosage: '旧剂量' }], [{ ...confirmation, planItemId: item.id + 1 }]]) {
          assert.notEqual((await activate(draft, { dosageConfirmations })).code, 200)
        }
        await snapshot('denied', true)
        assert.deepEqual(result.states[1].rows, result.states[0].rows)
        assert.equal((await activate(draft, { dosageConfirmations: [confirmation] })).code, 200)
        assert.equal((await activate(draft)).code, 200)
        assert.equal((await mark()).code, 200)
      } else if (id === 'D02') {
        const other = await plan(items)
        const outcomes = await Promise.all([activate(draft), activate(other)])
        assert.equal(outcomes.filter(o => o.code === 200).length, 1)
        const winner = outcomes.find(o => o.code === 200).data
        assert.equal(sql(`SELECT transferred_plan_item_id FROM self_reported_medication WHERE id=${record.id}`)[0][0], String(winner.items[0].id))
      } else if (id === 'D03') {
        const outcomes = await Promise.all([activate(draft), post(reports + '/' + record.id + '/withdraw', undefined, auth)])
        assert.equal(outcomes.filter(o => o.code === 200).length, 1)
        assert.deepEqual(sql(`SELECT status,deleted+0 FROM self_reported_medication WHERE id=${record.id}`)[0],
          outcomes[0].code === 200 ? ['TRANSFERRED', '0'] : ['PENDING', '1'])
      } else if (id === 'D06') {
        await acknowledge(record)
        assert.equal((await post(reports + '/' + record.id + '/stop', undefined, auth)).code, 200)
        assert.notEqual((await activate(draft)).code, 200)
      } else {
        const table = second ? 'help_order_event' : 'medication_dose_task'
        const condition = second
          ? `help_order_id = ${second.workOrderId} AND event_type = 'PHARMACIST_REPLY'`
          : `plan_id = ${draft.id}`
        sql(`ALTER TABLE ${table} ADD CONSTRAINT fail_transfer CHECK (NOT (${condition}))`)
        try {
          assert.notEqual((await activate(draft)).code, 200)
        } finally { sql(`ALTER TABLE ${table} DROP CHECK fail_transfer`) }
        await snapshot('rolled-back', true)
        assert.deepEqual(result.states[1].rows, result.states[0].rows)
        assert.equal((await activate(draft)).code, 200)
      }
      await snapshot('final', true)
      const rows = result.states.at(-1).rows
      const completed = rows.filter(row => row[0] === 'report' && row[4] === 'TRANSFERRED')
      assert.equal(rows.filter(row => row[0] === 'event' && row[3] === 'ACTIVATED').length, completed.length ? 1 : 0)
      if (id !== 'D06') assert.equal(rows.filter(row => row[0] === 'reply' && row[3] === 'PHARMACIST_REPLY').length, completed.length)
      assert.equal(result.states.at(-1).probe.length, completed.length ? 1 : 0)
      return
    }
    if (id === 'B09') await plan([drug(C)])
    if (id === 'B10') await plan([drug(A, '模拟量B'), drug(A)])
    await snapshot('before', true)
    await openOrder(record.workOrderId)
    const panel = page.locator('.srm-panel')
    const transferButton = panel.getByRole('button', { name: '转入正式计划' })
    result.transferVisible = await transferButton.isVisible()
    if (['B11', 'B12'].includes(id)) {
      const target = verifyTransfer && id === 'B12' ? await plan([bound]) : await plan([drug(id === 'B11' ? C : A)], 'ACTIVE')
      if (verifyTransfer && id === 'B12') assert.equal((await activate(target)).code, 200)
      const mark = itemId => post(action(record) + '/mark-transferred?planItemId=' + itemId)
      if (id === 'B12') {
        const other = await createPatientSession(api, createPatientIdentity(createRunId()))
        const otherId = (await requestJson(api + '/app-api/patients/me', { headers: appHeaders(other.accessToken) })).payload.data.id
        assert.notEqual(otherId, pid)
        const foreignPlan = await plan([drug(A)], 'ACTIVE', otherId)
        result.cross = (await mark(foreignPlan.items[0].id)).code
        await snapshot('cross-patient', true)
      }
      result.mark = (await mark(target.items[0].id)).code
      await snapshot('marked', true)
      if (id === 'B12') {
        result.repeat = (await mark(target.items[0].id)).code
        await snapshot('repeat', true)
      }
      if (verifyTransfer && id === 'B11') assert.notEqual(result.mark, 200)
      if (verifyTransfer && id === 'B12') {
        assert.notEqual(result.cross, 200)
        assert.equal(result.mark, 200)
        assert.equal(result.repeat, 200)
        assert.deepEqual(result.states.at(-1).rows, result.states.at(-3).rows)
      }
      await page.reload({ waitUntil: 'networkidle' })
      await shot(page, 'final')
      return
    }
    const trace = async route => {
      const url = new URL(route.request().url())
      const response = await route.fetch()
      const payload = await response.json()
      result.calls.push([url.pathname + url.search, response.status(), payload.code])
      if (url.pathname.endsWith('/ddi-check')) {
        result.planAlerts = cards(payload.data?.alerts)
        if (id === 'B06' || id === 'B03R') fault()
      }
      return route.fulfill({ response })
    }
    await page.route('**/self-reported-medications/*/mark-transferred*', trace)
    await page.route('**/medication-plans/*/activate', trace)
    await page.route('**/medication-plans/*/ddi-check', async route => {
      if (id === 'B04' || id === 'B03F') {
        result.calls.push([new URL(route.request().url()).pathname, 'timedout'])
        return route.abort('timedout')
      }
      return trace(route)
    })
    const prefill = page.waitForResponse('**/self-reported-medications/*/transfer-prefill')
    if (active) {
      assert.equal(result.transferVisible, false)
      await page.goto(web + '/patient/info?id=' + pid + '&focus=plan&workOrderId=' + record.workOrderId +
        '&selfReportedMedicationId=' + record.id)
    } else {
      await transferButton.click()
    }
    const prefilled = await prefill
    result.calls.push([new URL(prefilled.url()).pathname, prefilled.status(), 'GET'])
    assert.equal(prefilled.status(), 200)
    await page.waitForFunction(name => Array.from(document.querySelectorAll('input[placeholder="药品名称"]'))
      .some(input => input.value === name), A)
    await page.waitForLoadState('networkidle')
    const items = page.locator('.item-card')
    const add = async name => {
      await button('新增药品').click()
      await items.last().getByPlaceholder('药品名称').fill(name)
      await items.last().getByPlaceholder('剂量').fill('模拟量C')
    }
    if (verifyTransfer && id === 'B10') {
      assert.equal(await items.locator('.source-line').count(), 0)
      await button('选择此行').nth(1).click()
    }
    if (id === 'D09') {
      await items.first().getByPlaceholder('药品名称').fill(C)
      await items.first().getByPlaceholder(/^服药时间/).fill('09:00')
      assert.equal(await items.locator('.source-line').count(), 0)
      await button('保存并启用').click()
      await page.locator('.panel .summary-card').getByText('状态：已启用', { exact: true }).waitFor()
      await snapshot('renamed', true)
      const state = result.states.at(-1)
      assert.equal(state.sources[0][1], 'NULL')
      assert.equal(state.rows.find(row => row[0] === 'report')[4], 'PENDING')
      assert.equal(state.rows.find(row => row[0] === 'item')[3], C)
      return
    }
    if (id === 'D07') await items.first().getByPlaceholder('剂量').fill('模拟量B')
    if (['B05', 'B03C'].includes(id)) await add(B)
    if (['B08', 'B09'].includes(id)) {
      await add(id === 'B08' ? C : '模拟药D')
      await items.first().getByText('删除').click()
    }
    for (const field of await items.getByPlaceholder(/^服药时间/).all()) {
      if (!await field.inputValue()) await field.fill('08:00,20:00')
    }
    result.form = await items.evaluateAll(nodes => nodes.map(n => Array.from(n.querySelectorAll('input'))
      .filter(input => ['药品名称', '剂量'].includes(input.placeholder)).map(input => input.value)))
    await button('保存草稿').scrollIntoViewIfNeeded()
    await shot(page, 'form')
    const marked = page.waitForResponse(r => verifyTransfer
      ? /\/admin-api\/medication-plans(\/\d+)?$/.test(r.url()) && ['POST', 'PUT'].includes(r.request().method())
      : r.url().includes('/mark-transferred'))
    await button('保存草稿').click()
    const status = await Promise.race([marked.then(r => r.status()),
      page.locator('.panel .el-alert--error').innerText()])
    assert.equal(status, 200)
    await page.waitForLoadState('networkidle')
    await snapshot('draft', true)
    await shot(page, 'draft')
    if (verifyTransfer) {
      const draft = result.states.at(-1)
      const source = draft.rows.find(row => row[0] === 'report')
      assert.equal(source[4], active ? 'ACTIVE' : 'PENDING')
      assert.equal(source[6], 'NULL')
      assert.equal(draft.probe.length, active ? 1 : 0)
      assert.ok(!result.calls.some(call => call[0].includes('mark-transferred')))
      const targets = draft.sources.filter(row => row[1] === String(record.id))
      assert.equal(targets.length, id === 'B08' ? 0 : 1)
      if (targets.length) {
        const target = draft.rows.find(row => row[0] === 'item' && row[1] === targets[0][0])
        assert.equal(target[3], A)
        assert.equal(target[4], id === 'D07' ? '模拟量B' : '模拟量A')
      }
    }
    if (id === 'B02') {
      const fresh = await browser.newPage()
      try {
        const login = await professionalLogin(api, { username: 'pharmacist',
          password: process.env.E2E_PHARMACIST_PASSWORD, role: 'pharmacist' })
        await primeProfessionalPage(fresh, web, login)
        await fresh.goto(web + '/patient/info?id=' + pid + '&focus=plan', { waitUntil: 'networkidle' })
        await fresh.getByText('状态：草稿', { exact: true }).first().waitFor()
        if (verifyTransfer) await fresh.locator('.item-card .source-line').waitFor()
        await shot(fresh, 'relogin')
        await snapshot('relogin', true)
      } finally { await fresh.close() }
    } else if (active || ['B04', 'B05', 'B06', 'B07'].includes(id) || (verifyTransfer && ['B08', 'B09', 'B10', 'D07'].includes(id))) {
      await button('启用当前版本').click()
      if (id === 'D07') {
        await button('确认剂量').waitFor()
        await page.getByText(/原剂量：模拟量A，计划剂量：模拟量B/).waitFor()
        await page.waitForFunction(() => {
          const box = document.querySelector('.el-message-box')
          return box && getComputedStyle(box).opacity === '1' && getComputedStyle(box.closest('.el-overlay')).opacity === '1'
        })
        await shot(page, 'dose')
        await button('取消启用').click()
        await snapshot('cancelled', true)
        assert.deepEqual(result.states.at(-1).rows, result.states.at(-2).rows)
        await button('启用当前版本').click()
        await button('确认剂量').click()
      }
      if (['B05', 'B03C'].includes(id)) {
        await button('取消启用').waitFor()
        await shot(page, 'cancel')
        await button('取消启用').click()
      } else if (['B03', 'B07', 'B08', 'B09', 'B10', 'D07'].includes(id)) {
        await page.locator('.panel .summary-card').getByText('状态：已启用', { exact: true }).waitFor()
      } else {
        await page.getByText('用药风险筛查未完成，计划未启用，请重试', { exact: true }).first().waitFor()
      }
      restore()
      await snapshot('after', true)
      await shot(page, 'after')
      if (verifyTransfer) {
        const final = result.states.at(-1)
        const success = ['B03', 'B07', 'B09', 'B10', 'D07'].includes(id)
        const source = final.rows.find(row => row[0] === 'report')
        assert.equal(source[4], success ? 'TRANSFERRED' : active ? 'ACTIVE' : 'PENDING')
        assert.equal(final.probe.length, success || active ? 1 : 0)
        if (success) {
          assert.equal(source[6], final.sources.find(row => row[1] === String(record.id))[0])
          assert.ok(final.rows.some(row => row[0] === 'tasks'))
        } else if (id !== 'B08') assert.deepEqual(final.rows, result.states[1].rows)
      }
    }
  }
  try {
    if (id === 'A14') await failureChecks()
    else if (id === 'A13') await queueChecks()
    else if (id.startsWith('A')) await batch()
    else await transfer()
    writeFileSync(file + '.json', JSON.stringify(result, null, 2), { flag: 'wx' })
    console.log(id, 'recorded')
  } finally {
    restore()
    page.off('response', recordWrite)
    await page.unrouteAll({ behavior: 'wait' })
  }
}
try {
  await primeProfessionalPage(page, web, session)
  for (const id of process.env.DDI_CASES ? process.env.DDI_CASES.split(',') : verifyTransfer ? transferCases : verifyScreening ? checks : all) await run(id)
} finally {
  await browser.close()
}
