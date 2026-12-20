import { patientNative, usesNativePatientSession } from '@/utils/patientNative'
import { reactive } from 'vue'
import { Capacitor } from '@capacitor/core'
import { App } from '@capacitor/app'
import { reminderStorage } from './reminderStorage'
import { LocalNotifications } from '@capacitor/local-notifications'
import { patientSession } from '@/app/session'
import { appAuthService, medicationService, type DoseTaskDTO } from '@/modules/patient/api/mvp'
import { checkinRequestId, groupReminders, taskKey, type PendingCheckin, type ReminderCache } from './model'

const native = Capacitor.getPlatform() === 'android'
const initial = (): ReminderCache => ({ window: null, pending: [], dismissed: [], sound: true, vibration: true })
export const reminderState = reactive({
  cache: initial(), active: [] as DoseTaskDTO[], settingsOpen: false,
  message: '', capability: '', ready: false, syncing: false, busy: false
})
let scope = ''
let epoch = 0
let started = false
let syncAgain = false
let audio: AudioContext | null = null
let lastTick = Date.now()
let nativeSignature = ''
let saveChain = Promise.resolve()
let scheduleChain = Promise.resolve()
const OWNER_KEY = 'medication-reminders-owner'
const storageKey = (owner = scope) => `medication-reminders:${owner}`
const familyOwner = (owner: string) => /^\d+:\d+:family:\d+$/.test(owner)
const notifyChange = () => window.dispatchEvent(new Event('medication-checkin-updated'))
function notificationId(owner: string, at: string) {
  let id = 0
  for (const char of `${owner}:${at}`) id = (Math.imul(id, 31) + char.charCodeAt(0)) >>> 0
  return (id & 0x7fffffff) || 1
}

async function persist() {
  if (!scope) return
  const key = storageKey()
  const value = JSON.stringify(reminderState.cache)
  saveChain = saveChain.catch(() => {}).then(() => reminderStorage.set({ key, value }))
  await saveChain
}

async function clearNotificationsNow() {
  if (!native || usesNativePatientSession()) return
  const pending = await LocalNotifications.getPending()
  if (pending.notifications.length) await LocalNotifications.cancel({ notifications: pending.notifications })
  await LocalNotifications.removeAllDeliveredNotifications()
}

async function clearNotifications() {
  scheduleChain = scheduleChain.catch(() => {}).then(clearNotificationsNow)
  await scheduleChain
}

async function storeOwner(value: string) {
  saveChain = saveChain.catch(() => {}).then(() => reminderStorage.set({ key: OWNER_KEY, value }))
  await saveChain
}

async function leaveAccount(revoked = false) {
  const previousOwner = scope
  epoch++
  scope = ''
  reminderState.cache = initial()
  reminderState.active = []
  reminderState.message = ''
  reminderState.settingsOpen = false
  reminderState.ready = false
  nativeSignature = ''
  saveChain = saveChain.catch(() => {}).then(async () => {
    const savedOwner = previousOwner || (await reminderStorage.get({ key: OWNER_KEY })).value
    if (savedOwner && (familyOwner(savedOwner) || (revoked && /^\d+:\d+$/.test(savedOwner)))) {
      await reminderStorage.remove({ key: storageKey(savedOwner) })
    }
    await reminderStorage.remove({ key: OWNER_KEY })
  })
  await Promise.all([saveChain, clearNotifications()])
  if (usesNativePatientSession()) await patientNative.configure({ enabled: false, sound: true, vibration: true })
}

async function refreshCapability() {
  if (native) {
    const display = await LocalNotifications.checkPermissions()
    const exact = await LocalNotifications.checkExactNotificationSetting()
    reminderState.capability = display.display !== 'granted' ? '系统通知未授权，仍可在前台查看提醒并打卡。'
      : exact.exact_alarm !== 'granted' ? '精确提醒未授权，后台通知可能延迟；仍可在前台查看提醒。'
        : '系统通知已启用；声音和震动同时遵循手机静音、勿扰及通知设置。'
  } else {
    reminderState.capability = `网页仅在前台提醒。${audio?.state === 'running' ? '声音已启用。' : '点击“启用提醒”以启用声音。'}${typeof navigator.vibrate === 'function' ? '震动效果取决于浏览器和设备。' : '此浏览器不支持震动。'}`
  }
}

export async function enableReminders() {
  try {
    if (native) {
      const permissions = await LocalNotifications.requestPermissions()
      if (permissions.display === 'granted') {
        const exact = await LocalNotifications.checkExactNotificationSetting()
        if (exact.exact_alarm !== 'granted') await LocalNotifications.changeExactNotificationSetting()
      }
    } else {
      audio ??= new AudioContext()
      await audio.resume()
    }
    await refreshCapability()
    nativeSignature = ''
    await scheduleNative()
  } catch {
    reminderState.capability = '当前设备无法启用声音或系统通知，仍可查看前台提醒并打卡。'
  }
}

export async function setReminderOption(name: 'sound' | 'vibration', value: boolean) {
  reminderState.cache[name] = value
  await persist()
  nativeSignature = ''
  await scheduleNative()
  if (usesNativePatientSession()) await patientNative.configure({ enabled: reminderState.cache.accountType === 'FAMILY', sound: reminderState.cache.sound, vibration: reminderState.cache.vibration })
}

async function scheduleNative() {
  scheduleChain = scheduleChain.catch(() => {}).then(scheduleNativeNow)
  await scheduleChain
}

async function scheduleNativeNow() {
  if (!native || usesNativePatientSession() || !scope || !reminderState.cache.window) return
  if (reminderState.cache.accountType === 'FAMILY') return
  const owner = scope
  const generation = epoch
  const c = reminderState.cache
  const groups = groupReminders(c.window!.tasks, c.pending, Date.now())
  const signature = JSON.stringify([scope, c.sound, c.vibration, groups])
  if (signature === nativeSignature) return
  if ((await LocalNotifications.checkPermissions()).display !== 'granted') return
  const channelId = `medication-${Number(c.sound)}-${Number(c.vibration)}`
  await LocalNotifications.createChannel({ id: channelId, name: '服药提醒', importance: 4,
    visibility: 1, vibration: c.vibration, sound: c.sound ? 'medication_reminder.wav' : undefined })
  const existing = await LocalNotifications.getPending()
  if (existing.notifications.length) await LocalNotifications.cancel({ notifications: existing.notifications })
  const currentIds = new Set(groupReminders(c.window!.tasks, c.pending, -Infinity)
    .map(([at]) => notificationId(scope, at)))
  const delivered = await LocalNotifications.getDeliveredNotifications()
  await LocalNotifications.removeDeliveredNotifications({
    notifications: delivered.notifications.filter(n => !currentIds.has(n.id))
  })
  const ids = new Set<number>()
  const notifications = groups.map(([at, tasks]) => {
    let id = notificationId(owner, at)
    while (ids.has(id)) id++
    ids.add(id)
    return { id, title: '用药提醒', body: '您有一项用药任务待处理，请打开药按时查看。',
      channelId, schedule: { at: new Date(at), allowWhileIdle: true }, extra: { scope: owner, ids: tasks.map(t => t.id) } }
  })
  if (owner !== scope || generation !== epoch) return
  if (notifications.length) await LocalNotifications.schedule({ notifications })
  nativeSignature = signature
}

function openTasks(ids: number[]) {
  const cache = reminderState.cache
  const tasks = cache.window?.tasks.filter(t => ids.includes(t.id) && t.status === 'PENDING'
    && !cache.pending.some(p => p.doseTaskId === t.id)) || []
  reminderState.active = tasks
  for (const task of tasks) if (!cache.dismissed.includes(taskKey(task))) cache.dismissed.push(taskKey(task))
  void persist()
}

export async function closeReminder() {
  reminderState.active = []
  await persist()
}

export async function recordTaken(task: DoseTaskDTO) {
  if (!scope || reminderState.busy || !reminderState.cache.window?.tasks.some(item =>
    item.id === task.id && item.patientId === task.patientId && item.planId === task.planId && item.status === 'PENDING'
  )) return
  const owner = scope
  const generation = epoch
  reminderState.busy = true
  try {
    if (!reminderState.cache.pending.some(p => p.doseTaskId === task.id)) {
      reminderState.cache.pending.push({ owner, careBindingId: reminderState.cache.bindingId, doseTaskId: task.id, clientRequestId: checkinRequestId(),
        expectedLastEffectiveCheckinId: task.lastEffectiveCheckinId ?? null,
        actualTakenAt: new Date().toISOString(), task: { ...task } })
      await persist()
    }
    if (scope !== owner || generation !== epoch) return
    reminderState.active = reminderState.active.filter(t => t.id !== task.id)
    reminderState.message = native ? '已加密保存服药时间，待联网同步。' : '记录待同步，请保持本页面打开。'
    nativeSignature = ''
    await scheduleNative()
    await syncReminders()
  } finally { reminderState.busy = false }
}

async function sendPending(p: PendingCheckin, owner: string, isCurrentContext: () => boolean) {
  const current = () => scope === owner && isCurrentContext()
  if (!current() || p.owner !== owner || p.careBindingId !== reminderState.cache.bindingId) return
  const payload = { doseTaskId: p.doseTaskId, result: 'TAKEN', actualTakenAt: p.actualTakenAt,
    clientRequestId: p.clientRequestId, expectedLastEffectiveCheckinId: p.expectedLastEffectiveCheckinId,
    note: '服药提醒打卡', careBindingId: p.careBindingId }
  try {
    if (p.correcting) await medicationService.correctCheckin(p.correcting, payload)
    else await medicationService.submitCheckin(payload)
    if (!current()) return
    reminderState.cache.pending = reminderState.cache.pending.filter(x => x.clientRequestId !== p.clientRequestId)
    reminderState.message = '服药记录已同步。'
    notifyChange()
  } catch (error: unknown) {
    if (!current()) return
    const message = error instanceof Error ? error.message : '同步失败'
    if (message === 'CHECKIN_SYNC_CONFLICT') {
      const result = await medicationService.getTodayDoseTasks(p.task.taskDate ?? undefined)
      if (!current()) return
      p.conflict = result.data.find(t => t.id === p.doseTaskId)
      p.error = '服务器已有其他打卡记录，请确认是否更正。'
    } else if (message === 'DOSE_TASK_EDIT_WINDOW_EXPIRED') p.error = '已超过24小时更正时限，本地记录保留，未覆盖服务器记录。'
    else if (message === 'DOSE_TASK_NOT_FOUND' || message === 'DOSE_TASK_CANCELLED') p.error = '任务已失效，本地记录保留，不能自动同步。'
    else if (message !== 'Network error' && message !== 'Server error') p.error = message
  }
  await persist()
}

export async function resolveConflict(p: PendingCheckin, correct: boolean) {
  if (!scope || p.owner !== scope || !reminderState.cache.pending.includes(p)) return
  if (!correct) {
    p.resolved = true
    p.error = '已选择保留服务器记录，本机服药时间留存。'
    delete p.conflict
    await persist()
    return
  }
  if (!p.conflict?.lastEffectiveCheckinId) return
  if (p.conflict.lockedAfter && Date.parse(p.conflict.lockedAfter) < Date.now()) {
    p.error = '已超过24小时更正时限，本地记录保留，未覆盖服务器记录。'
    await persist()
    return
  }
  p.expectedLastEffectiveCheckinId = p.conflict.lastEffectiveCheckinId
  p.correcting = p.conflict.lastEffectiveCheckinId
  p.clientRequestId = checkinRequestId()
  delete p.error
  delete p.conflict
  await persist()
  await syncReminders()
}

export async function syncReminders() {
  if (patientSession.getAuthStatus() !== 'authenticated' || !navigator.onLine) return
  if (reminderState.syncing) {
    syncAgain = true
    return
  }
  reminderState.syncing = true
  let generation = epoch
  const authGeneration = patientSession.getSessionGeneration()
  const careGeneration = patientSession.getCareGeneration()
  const current = () => generation === epoch && authGeneration === patientSession.getSessionGeneration()
    && careGeneration === patientSession.getCareGeneration()
    && patientSession.getAuthStatus() === 'authenticated'
  try {
    const account = (await appAuthService.getCurrentAccount()).data
    if (!current()) return
    if (native && account.accountType === 'PATIENT' && usesNativePatientSession()) {
      const previousOwner = scope || (await reminderStorage.get({ key: OWNER_KEY })).value
      if (current() && (scope || (previousOwner && familyOwner(previousOwner)))) await leaveAccount(true)
      return
    }
    const patientId = account.patient?.id
    const bindingId = account.accountType === 'FAMILY' ? account.careBindingId ?? undefined : undefined
    if (!account.bound || !account.accountId || !patientId || (account.accountType === 'FAMILY' && !bindingId)) {
      await leaveAccount(true)
      return
    }
    const owner = `${account.accountId}:${patientId}${bindingId ? `:family:${bindingId}` : ''}`
    if (scope && scope !== owner) {
      const cleanup = leaveAccount(reminderState.cache.accountType === 'FAMILY')
      generation = epoch
      await cleanup
      if (!current()) return
    }
    const windowData = (await medicationService.getReminderWindow()).data
    if (!current() || windowData.patientId !== patientId) return
    if (owner !== scope) {
      await clearNotifications()
      if (!current()) return
      const previousOwner = (await reminderStorage.get({ key: OWNER_KEY })).value
      if (!current()) return
      if (previousOwner && previousOwner !== owner && familyOwner(previousOwner)) {
        await reminderStorage.remove({ key: storageKey(previousOwner) })
      }
      if (!current()) return
      const saved = (await reminderStorage.get({ key: storageKey(owner) })).value
      if (!current()) return
      scope = owner
      reminderState.cache = initial()
      reminderState.active = []
      try {
        if (saved) {
          const cache = { ...initial(), ...JSON.parse(saved) } as ReminderCache
          if (cache.window?.patientId === patientId && cache.bindingId === bindingId) {
            reminderState.cache = cache
          }
        }
      } catch { /* Invalid local data cannot grant access. */ }
      lastTick = Date.now()
    }
    if (!current()) return
    reminderState.cache.accountType = account.accountType
    reminderState.cache.bindingId = bindingId
    reminderState.cache.window = windowData
    reminderState.ready = true
    await storeOwner(owner)
    if (scope !== owner || !current()) return
    for (const p of [...reminderState.cache.pending]) {
      if (!p.error) await sendPending(p, owner, current)
      if (scope !== owner || !current()) return
    }
    if (windowData.tasks.some(t => t.status === 'PENDING') && reminderState.message === '服药记录已同步。') {
      const updated = (await medicationService.getReminderWindow()).data
      if (!current() || scope !== owner || updated.patientId !== patientId) return
      reminderState.cache.window = updated
    }
    await persist()
    if (!current()) return
    await refreshCapability()
    if (!current()) return
    await scheduleNative()
    if (!current()) return
    if (account.accountType === 'FAMILY') {
      const due = reminderState.cache.window?.tasks.filter(t => t.status === 'PENDING' && t.familyReminderDue
        && !reminderState.cache.dismissed.includes(taskKey(t)) && !reminderState.cache.pending.some(p => p.doseTaskId === t.id)) ?? []
      if (due.length) openTasks(due.map(t => t.id))
    }
    if (usesNativePatientSession()) await patientNative.configure({ enabled: account.accountType === 'FAMILY', sound: reminderState.cache.sound, vibration: reminderState.cache.vibration })
  } catch {
    if (current()) reminderState.message = scope ? '暂时无法同步，继续使用已缓存的提醒；离线打卡会保留。' : '提醒尚未加载成功，请联网后重试。'
  } finally {
    reminderState.syncing = false
    if (syncAgain) {
      syncAgain = false
      void syncReminders()
    }
  }
}

function tick() {
  const now = Date.now()
  if (document.visibilityState === 'visible' && scope && reminderState.cache.accountType !== 'FAMILY') {
    const tasks = reminderState.cache.window?.tasks.filter(t => t.status === 'PENDING' && t.scheduledAt
      && Date.parse(t.scheduledAt) > lastTick && Date.parse(t.scheduledAt) <= now
      && !reminderState.cache.dismissed.includes(taskKey(t))
      && !reminderState.cache.pending.some(p => p.doseTaskId === t.id)) || []
    if (tasks.length) {
      openTasks([...new Set([...reminderState.active, ...tasks].map(t => t.id))])
      if (!native && reminderState.cache.sound && audio?.state === 'running') {
        const oscillator = audio.createOscillator()
        const gain = audio.createGain()
        gain.gain.value = 0.12
        oscillator.frequency.value = 880
        oscillator.connect(gain).connect(audio.destination)
        oscillator.start(); oscillator.stop(audio.currentTime + 0.7)
      }
      if (!native && reminderState.cache.vibration && typeof navigator.vibrate === 'function') navigator.vibrate([300, 150, 300])
    }
  }
  lastTick = now
}

export function startReminders() {
  if (started) return
  started = true
  window.addEventListener('patient-session-changed', () => {
    if (patientSession.getAuthStatus() === 'anonymous') void leaveAccount().catch(() => {})
    else void syncReminders()
  })
  window.addEventListener('online', () => { void syncReminders() })
  document.addEventListener('visibilitychange', () => {
    lastTick = Date.now()
    if (document.visibilityState === 'visible') void syncReminders()
  })
  window.addEventListener('medication-checkin-updated', () => { void syncReminders() })
  window.addEventListener('care-context-changed', () => {
    if (!scope) { void syncReminders(); return }
    void leaveAccount(reminderState.cache.accountType === 'FAMILY')
      .finally(() => { setTimeout(() => { void syncReminders() }, 0) })
      .catch(() => {})
  })
  setInterval(tick, 1000)
  setInterval(() => { if (document.visibilityState === 'visible') void syncReminders() }, 60000)
  if (native) {
    void App.addListener('appStateChange', e => { if (e.isActive) void syncReminders() })
    const receive = (notification: { extra?: { scope?: string; ids?: number[] } }, explicit = false) => {
      if (notification.extra?.scope !== scope) return
      const ids = (notification.extra.ids || []).filter(id => explicit || reminderState.cache.window?.tasks
        .some(t => t.id === id && !reminderState.cache.dismissed.includes(taskKey(t))))
      if (ids.length) openTasks([...new Set([...reminderState.active.map(t => t.id), ...ids])])
    }
    void LocalNotifications.addListener('localNotificationReceived', async notification => {
      receive(notification)
    })
    void LocalNotifications.addListener('localNotificationActionPerformed', async event => {
      await syncReminders(); receive(event.notification, true)
    })
  }
  void syncReminders()
}
