import { beforeEach, afterEach, describe, it, expect, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  values: new Map<string, string>(),
  cancel: vi.fn(), schedule: vi.fn(), submit: vi.fn(), correct: vi.fn(), getWindow: vi.fn(),
  today: vi.fn(), auth: 'authenticated', permission: 'granted', exact: 'granted',
  patientCareBridge: false, configure: vi.fn(), removeAllDeliveredNotifications: vi.fn(),
  generation: 0, careGeneration: 0,
  account: { accountId: 3, mobile: 'demo-patient', patient: { id: 1 }, bound: true, accountType: 'PATIENT', careBindingId: 4 }
}))
vi.mock('@/utils/patientNative', () => ({
  usesNativePatientSession: () => mocks.patientCareBridge, patientNative: { configure: mocks.configure }
}))
vi.mock('@capacitor/core', () => ({ Capacitor: { getPlatform: () => 'android' } }))
vi.mock('@capacitor/app', () => ({ App: { addListener: vi.fn() } }))
vi.mock('@/modules/patient/reminders/reminderStorage', () => ({ reminderStorage: {
  get: async ({ key }: {key: string}) => ({ value: mocks.values.get(key) ?? null }),
  set: async ({ key, value }: {key: string; value: string}) => { mocks.values.set(key, value) },
  remove: async ({ key }: {key: string}) => { mocks.values.delete(key) }
} }))
vi.mock('@capacitor/local-notifications', () => ({ LocalNotifications: {
  getPending: async () => ({ notifications: [] }), cancel: mocks.cancel,
  removeAllDeliveredNotifications: mocks.removeAllDeliveredNotifications,
  getDeliveredNotifications: async () => ({notifications: []}),
  removeDeliveredNotifications: vi.fn(), checkPermissions: async () => ({ display: mocks.permission }),
  checkExactNotificationSetting: async () => ({ exact_alarm: mocks.exact }),
  createChannel: vi.fn(), schedule: mocks.schedule, addListener: vi.fn()
} }))
vi.mock('@/app/session', () => ({ patientSession: {
  getAuthStatus: () => mocks.auth,
  getSessionGeneration: () => mocks.generation,
  getCareGeneration: () => mocks.careGeneration
} }))
vi.mock('@/shared/http/client', () => ({ httpService: { restoreSession: vi.fn() } }))
vi.mock('@/modules/patient/api/mvp', () => ({
  appAuthService: {getCurrentAccount: async () => ({ data: mocks.account })},
  medicationService: { getReminderWindow: mocks.getWindow, submitCheckin: mocks.submit,
    correctCheckin: mocks.correct, getTodayDoseTasks: mocks.today }
}))

describe('native reminder persistence and replay', () => {
  beforeEach(() => {
    vi.resetModules(); vi.clearAllMocks(); mocks.values.clear()
    mocks.auth = 'authenticated'
    mocks.patientCareBridge = false
    mocks.generation = mocks.careGeneration = 0
    mocks.account = { accountId: 3, mobile: 'demo-patient', patient: { id: 1 }, bound: true, accountType: 'PATIENT', careBindingId: 4 }
    mocks.permission = 'granted'; mocks.exact = 'granted'
    Object.defineProperty(navigator, 'onLine', {value: true, configurable: true})
    vi.stubGlobal('crypto', { randomUUID: () => '018b3786-550e-48ed-a2b9-8f5b81783735' })
    mocks.cancel.mockImplementation(async ({notifications}) => {
      if (!notifications.length) throw new Error('Must provide notifications array as notifications option')
    })
    mocks.getWindow.mockResolvedValue({ data: { patientId: 1, planId: 2, planVersion: 1,
      windowStart: '2026-10-06', windowEnd: '2026-10-12', tasks: [{ id: 1, planId: 2,
        patientId: 1, drugName: '演示药品', dosage: '1片', status: 'PENDING',
        scheduledAt: new Date(Date.now() + 60000).toISOString(), taskDate: '2026-10-06' }] } })
  })
  afterEach(() => { vi.unstubAllGlobals(); vi.clearAllTimers(); vi.useRealTimers() })

  it('uses the bridge for family reminders and does not clear patient alarms on role change', async () => {
    mocks.patientCareBridge = true
    mocks.account.accountType = 'FAMILY'
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    expect(mocks.configure).toHaveBeenLastCalledWith(expect.objectContaining({ enabled: true }))

    mocks.account.accountType = 'PATIENT'
    await runtime.syncReminders()
    expect(runtime.reminderState.ready).toBe(false)
    expect(mocks.configure).toHaveBeenLastCalledWith(expect.objectContaining({ enabled: false }))
    expect(mocks.schedule).not.toHaveBeenCalled()
    expect(mocks.removeAllDeliveredNotifications).not.toHaveBeenCalled()
  })

  it.each([null, 5])('clears the family slot of a revoked binding after cold startup (replacement=%s)', async replacement => {
    mocks.account.accountType = 'FAMILY'
    mocks.account.bound = replacement !== null
    if (replacement !== null) mocks.account.careBindingId = replacement
    mocks.values.set('medication-reminders-owner', '3:1:family:4')
    mocks.values.set('medication-reminders:3:1:family:4', '{"pending":[{"doseTaskId":1}]}')

    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()

    expect(mocks.values.has('medication-reminders:3:1:family:4')).toBe(false)
    expect(mocks.values.get('medication-reminders-owner')).toBe(replacement === null ? undefined : '3:1:family:5')
    expect(runtime.reminderState.cache.pending).toEqual([])
    expect(mocks.submit).not.toHaveBeenCalled()
  })

  it('clears the saved family slot when the next Android startup is for a patient', async () => {
    mocks.patientCareBridge = true
    mocks.values.set('medication-reminders-owner', '3:1:family:4')
    mocks.values.set('medication-reminders:3:1:family:4', '{"pending":[{"doseTaskId":1}]}')
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    expect(mocks.values.has('medication-reminders:3:1:family:4')).toBe(false)
    expect(mocks.values.has('medication-reminders-owner')).toBe(false)
    expect(mocks.configure).toHaveBeenLastCalledWith(expect.objectContaining({ enabled: false }))
    expect(mocks.submit).not.toHaveBeenCalled()
  })

  it('initializes Android with no existing alarms without calling the SDK empty cancel', async () => {
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    expect(runtime.reminderState.ready).toBe(true)
    expect(mocks.cancel).not.toHaveBeenCalled()
    expect(mocks.schedule).toHaveBeenCalledTimes(1)
    expect(mocks.values.get('medication-reminders-owner')).toBe('3:1')
  })

  it('durably stores offline taken time without sending a request', async () => {
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    Object.defineProperty(navigator, 'onLine', {value: false, configurable: true})
    await runtime.recordTaken(runtime.reminderState.cache.window!.tasks[0])
    const saved = JSON.parse(mocks.values.get('medication-reminders:3:1')!)
    expect(saved.pending).toHaveLength(1)
    expect(saved.pending[0].actualTakenAt).toBeTruthy()
    expect(saved.pending[0].expectedLastEffectiveCheckinId).toBeNull()
    expect(mocks.submit).not.toHaveBeenCalled()
  })

  it('retains the same request ID after a network failure and removes it after replay', async () => {
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    mocks.submit.mockRejectedValueOnce(new Error('Network error'))
    await runtime.recordTaken(runtime.reminderState.cache.window!.tasks[0])
    expect(runtime.reminderState.cache.pending).toHaveLength(1)
    mocks.submit.mockResolvedValueOnce({data: {id: 101}})
    await runtime.syncReminders()
    expect(runtime.reminderState.cache.pending).toHaveLength(0)
    expect(mocks.submit.mock.calls[0][0].clientRequestId).toBe(mocks.submit.mock.calls[1][0].clientRequestId)
    expect(mocks.submit.mock.calls[0][0].actualTakenAt).toBe(mocks.submit.mock.calls[1][0].actualTakenAt)
  })

  it.each([true, false])('waits for a decision after offline replay conflicts (correct=%s)', async correct => {
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    Object.defineProperty(navigator, 'onLine', {value: false, configurable: true})
    await runtime.recordTaken(runtime.reminderState.cache.window!.tasks[0])
    const pending = runtime.reminderState.cache.pending[0]
    const { clientRequestId, actualTakenAt } = pending
    mocks.submit.mockRejectedValueOnce(new Error('CHECKIN_SYNC_CONFLICT'))
    mocks.today.mockResolvedValueOnce({ data: [{ id: 1, status: 'MISSED', lastEffectiveCheckinId: 701 }] })
    Object.defineProperty(navigator, 'onLine', {value: true, configurable: true})
    await runtime.syncReminders()
    await runtime.syncReminders()
    expect(mocks.submit).toHaveBeenCalledTimes(1)
    expect(pending.conflict?.lastEffectiveCheckinId).toBe(701)
    expect(mocks.correct).not.toHaveBeenCalled()

    const correctionId = '018b3786-550e-48ed-a2b9-8f5b81783736'
    vi.stubGlobal('crypto', { randomUUID: () => correctionId })
    await runtime.resolveConflict(pending, correct)
    await runtime.syncReminders()
    const saved = JSON.parse(mocks.values.get('medication-reminders:3:1')!)
    expect(mocks.submit).toHaveBeenCalledTimes(1)
    if (correct) {
      expect(mocks.correct).toHaveBeenCalledTimes(1)
      expect(mocks.correct).toHaveBeenCalledWith(701, expect.objectContaining({
        expectedLastEffectiveCheckinId: 701, actualTakenAt, clientRequestId: correctionId
      }))
      expect(saved.pending).toHaveLength(0)
    } else {
      expect(mocks.correct).not.toHaveBeenCalled()
      expect(saved.pending[0]).toMatchObject({ resolved: true, actualTakenAt, clientRequestId })
    }
  })

  it('keeps foreground reminders usable when newer Android notification permission is denied', async () => {
    mocks.permission = 'denied'
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    expect(runtime.reminderState.ready).toBe(true)
    expect(runtime.reminderState.capability).toContain('系统通知未授权')
    expect(mocks.schedule).not.toHaveBeenCalled()
    vi.useFakeTimers()
    runtime.startReminders()
    await vi.advanceTimersByTimeAsync(61000)
    expect(runtime.reminderState.active).toHaveLength(1)
  })

  it('reports missing exact alarm permission separately from display permission', async () => {
    mocks.exact = 'denied'
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    expect(runtime.reminderState.capability).toContain('精确提醒未授权')
    expect(runtime.reminderState.ready).toBe(true)
  })

  it('logout removes the active pointer while keeping the original account offline entry', async () => {
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    Object.defineProperty(navigator, 'onLine', {value: false, configurable: true})
    await runtime.recordTaken(runtime.reminderState.cache.window!.tasks[0])
    vi.useFakeTimers()
    runtime.startReminders()
    mocks.auth = 'anonymous'
    window.dispatchEvent(new Event('patient-session-changed'))
    for (let i = 0; i < 20; i++) await Promise.resolve()
    expect(mocks.values.has('medication-reminders-owner')).toBe(false)
    expect(runtime.reminderState.ready).toBe(false)
    expect(JSON.parse(mocks.values.get('medication-reminders:3:1')!).pending).toHaveLength(1)
  })

  it('never schedules patient due-time alarms for a family account', async () => {
    mocks.account.accountType = 'FAMILY'
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    expect(runtime.reminderState.ready).toBe(true)
    expect(mocks.schedule).not.toHaveBeenCalled()
    expect(runtime.reminderState.active).toHaveLength(0)
    expect(mocks.values.get('medication-reminders-owner')).toBe('3:1:family:4')
  })

  it('removes family offline records after server authorization is revoked', async () => {
    mocks.account.accountType = 'FAMILY'
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    await runtime.recordTaken(runtime.reminderState.cache.window!.tasks[0])
    mocks.account.bound = false
    Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
    await runtime.syncReminders()
    expect(mocks.submit).not.toHaveBeenCalled()
    expect(mocks.values.has('medication-reminders:3:1:family:4')).toBe(false)
    expect(runtime.reminderState.ready).toBe(false)
  })

  it('does not replay a previous binding offline checkin after re-binding', async () => {
    mocks.account.accountType = 'FAMILY'
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    await runtime.recordTaken(runtime.reminderState.cache.window!.tasks[0])
    mocks.account.careBindingId = 7
    Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
    await runtime.syncReminders()
    expect(mocks.submit).not.toHaveBeenCalled()
    expect(runtime.reminderState.cache.pending).toHaveLength(0)
    expect(mocks.values.get('medication-reminders-owner')).toBe('3:1:family:7')
  })

  it('keeps a queued family checkin scoped to the original binding on replay', async () => {
    mocks.account.accountType = 'FAMILY'
    const runtime = await import('../../src/modules/patient/reminders/service')
    await runtime.syncReminders()
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    await runtime.recordTaken(runtime.reminderState.cache.window!.tasks[0])
    expect(runtime.reminderState.cache.pending[0]).toMatchObject({ owner: '3:1:family:4', careBindingId: 4 })
    Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
    await runtime.syncReminders()
    expect(mocks.submit).toHaveBeenCalledWith(expect.objectContaining({ careBindingId: 4 }))
  })

  it('ignores a reminder window received after the signed-in account changed', async () => {
    let finish!: (value: unknown) => void
    const windowResponse = new Promise(resolve => { finish = resolve })
    const started = new Promise<void>(resolve => {
      mocks.getWindow.mockImplementationOnce(() => { resolve(); return windowResponse })
    })
    const runtime = await import('../../src/modules/patient/reminders/service')
    const sync = runtime.syncReminders()
    await started
    mocks.generation++
    finish({ data: { patientId: 1, tasks: [] } })
    await sync
    expect(runtime.reminderState.ready).toBe(false)
    expect(mocks.values.has('medication-reminders-owner')).toBe(false)
  })
})
