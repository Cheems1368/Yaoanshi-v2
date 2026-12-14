import { patientNative, usesNativePatientSession } from '@/utils/patientNative'
import { reactive } from 'vue'
import { Capacitor } from '@capacitor/core'
import { App } from '@capacitor/app'
import { Preferences } from '@capacitor/preferences'
import { LocalNotifications } from '@capacitor/local-notifications'
import { patientSession } from '@/app/session'
import { httpService } from '@/shared/http/client'
import { appAuthService, medicationService, type DoseTaskDTO } from '@/modules/patient/api/mvp'
import { beijingTime, checkinRequestId, groupReminders, taskKey, type PendingCheckin, type ReminderCache } from './model'

const native = Capacitor.getPlatform() === 'android'
const initial = (): ReminderCache => ({ window: null, pending: [], dismissed: [], sound: true, vibration: true })
export const reminderState = reactive({
  cache: initial(), active: [] as DoseTaskDTO[], settingsOpen: false,
  message: '', capability: '', ready: false, syncing: false, busy: false
})
let scope = ''
let epoch = 0
let started = false
let audio: AudioContext | null = null
let lastTick = Date.now()
let nativeSignature = ''
let saveChain = Promise.resolve()
let scheduleChain = Promise.resolve()
const storageKey = () => `medication-reminders:${scope}`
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
  saveChain = saveChain.then(() => Preferences.set({ key, value }))
  await saveChain
}

async function clearNotificationsNow() {
  if (!native) return
  const pending = await LocalNotifications.getPending()
  if (pending.notifications.length) await LocalNotifications.cancel({ notifications: pending.notifications })
  await LocalNotifications.removeAllDeliveredNotifications()
}

async function clearNotifications() {
  scheduleChain = scheduleChain.catch(() => {}).then(clearNotificationsNow)
  await scheduleChain
}

async function storeOwner(value: string | null) {
  saveChain = saveChain.catch(() => {}).then(() => value === null
    ? Preferences.remove({ key: 'medication-reminders-owner' })
    : Preferences.set({ key: 'medication-reminders-owner', value }))
  await saveChain
}

async function leaveAccount(revoked = false) {
  const previousKey = scope ? storageKey() : null
  const wasFamily = reminderState.cache.accountType === 'FAMILY'
  epoch++
  scope = ''
  reminderState.cache = initial()
  reminderState.active = []
  reminderState.settingsOpen = false
  reminderState.ready = false
  nativeSignature = ''
  await storeOwner(null)
  await clearNotifications()
  if (previousKey && (revoked || wasFamily)) await Preferences.remove({ key: previousKey })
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
  if (!native || !scope || !reminderState.cache.window) return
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
    return { id, title: `该服药了 · ${beijingTime(at)}`, body: tasks.map(t => `${t.drugName} ${t.dosage}`).join('；'),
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
  if (!scope || reminderState.busy) return
  const owner = scope
  reminderState.busy = true
  try {
    if (!reminderState.cache.pending.some(p => p.doseTaskId === task.id)) {
      reminderState.cache.pending.push({ doseTaskId: task.id, clientRequestId: checkinRequestId(),
        expectedLastEffectiveCheckinId: task.lastEffectiveCheckinId ?? null,
        actualTakenAt: new Date().toISOString(), task: { ...task } })
      await persist()
    }
    if (scope !== owner) return
    reminderState.active = reminderState.active.filter(t => t.id !== task.id)
    reminderState.message = '已在本机保存服药时间，待联网同步。'
    nativeSignature = ''
    await scheduleNative()
    await syncReminders()
  } finally { reminderState.busy = false }
}

async function sendPending(p: PendingCheckin, owner: string) {
  const payload = { doseTaskId: p.doseTaskId, result: 'TAKEN', actualTakenAt: p.actualTakenAt,
    clientRequestId: p.clientRequestId, expectedLastEffectiveCheckinId: p.expectedLastEffectiveCheckinId,
    note: '服药提醒打卡' }
  try {
    if (p.correcting) await medicationService.correctCheckin(p.correcting, payload)
    else await medicationService.submitCheckin(payload)
    if (scope !== owner) return
    reminderState.cache.pending = reminderState.cache.pending.filter(x => x.clientRequestId !== p.clientRequestId)
    reminderState.message = '服药记录已同步。'
    notifyChange()
  } catch (error: unknown) {
    if (scope !== owner) return
    const message = error instanceof Error ? error.message : '同步失败'
    if (message === 'CHECKIN_SYNC_CONFLICT') {
      const result = await medicationService.getTodayDoseTasks(p.task.taskDate ?? undefined)
      if (scope !== owner) return
      p.conflict = result.data.find(t => t.id === p.doseTaskId)
      p.error = '服务器已有其他打卡记录，请确认是否更正。'
    } else if (message === 'DOSE_TASK_EDIT_WINDOW_EXPIRED') p.error = '已超过24小时更正时限，本地记录保留，未覆盖服务器记录。'
    else if (message === 'DOSE_TASK_NOT_FOUND' || message === 'DOSE_TASK_CANCELLED') p.error = '任务已失效，本地记录保留，不能自动同步。'
    else if (message !== 'Network error' && message !== 'Server error') p.error = message
  }
  await persist()
}

export async function resolveConflict(p: PendingCheckin, correct: boolean) {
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
  if (reminderState.syncing || patientSession.getAuthStatus() !== 'authenticated' || !navigator.onLine) return
  reminderState.syncing = true
  const generation = epoch
  try {
    const account = (await appAuthService.getCurrentAccount()).data as { mobile: string; accountType: string; bound: boolean; careBindingId?: number }
    if (generation !== epoch) return
    if (!account.bound) { await leaveAccount(true); return }
    if (account.accountType !== 'PATIENT' && account.accountType !== 'FAMILY') return
    const windowData = (await medicationService.getReminderWindow()).data
    if (generation !== epoch || patientSession.getAuthStatus() !== 'authenticated') return
    const owner = `${account.mobile}:${windowData.patientId}${account.accountType === 'FAMILY' ? `:family:${account.careBindingId}` : ''}`
    if (owner !== scope) {
      await clearNotifications()
      if (generation !== epoch || patientSession.getAuthStatus() !== 'authenticated') return
      scope = owner
      reminderState.cache = initial()
      reminderState.active = []
      reminderState.ready = false
      const saved = await Preferences.get({ key: storageKey() })
      if (generation !== epoch) return
      try { reminderState.cache = saved.value ? { ...initial(), ...JSON.parse(saved.value) } : initial() }
      catch { reminderState.cache = initial() }
      lastTick = Date.now()
    }
    reminderState.cache.accountType = account.accountType
    reminderState.cache.bindingId = account.careBindingId
    reminderState.cache.window = windowData
    reminderState.ready = true
    await storeOwner(owner)
    if (scope !== owner || generation !== epoch) return
    for (const p of [...reminderState.cache.pending]) {
      if (!p.error) await sendPending(p, owner)
      if (scope !== owner || generation !== epoch) return
    }
    // Refresh statuses after replay so completed tasks cannot be scheduled again.
    if (windowData.tasks.some(t => t.status === 'PENDING') && reminderState.message === '服药记录已同步。') {
      reminderState.cache.window = (await medicationService.getReminderWindow()).data
    }
    if (scope !== owner || generation !== epoch) return
    await persist()
    await refreshCapability()
    await scheduleNative()
    if (account.accountType === 'FAMILY') {
      const due = windowData.tasks.filter(t => t.status === 'PENDING' && t.familyReminderDue
        && !reminderState.cache.dismissed.includes(taskKey(t)) && !reminderState.cache.pending.some(p => p.doseTaskId === t.id))
      if (due.length) openTasks(due.map(t => t.id))
    }
    if (usesNativePatientSession()) await patientNative.configure({ enabled: account.accountType === 'FAMILY', sound: reminderState.cache.sound, vibration: reminderState.cache.vibration })
  } catch {
    reminderState.message = scope ? '暂时无法同步，继续使用已缓存的提醒；离线打卡会保留。' : '提醒尚未加载成功，请联网后重试。'
  } finally { reminderState.syncing = false }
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
  const restore = (async () => {
    const generation = epoch
    const owner = (await Preferences.get({ key: 'medication-reminders-owner' })).value
    if (!owner || scope || patientSession.getAuthStatus() === 'authenticated') return
    const saved = (await Preferences.get({ key: `medication-reminders:${owner}` })).value
    if (!saved || scope || generation !== epoch) return
    try {
      const restored = { ...initial(), ...JSON.parse(saved) } as ReminderCache
      if (restored.accountType === 'FAMILY') return
      reminderState.cache = restored
      scope = owner
      reminderState.ready = true
      reminderState.message = '已恢复本机缓存，联网验证会话后同步记录。'
    } catch { /* An invalid cache cannot grant access to backend data. */ }
  })()
  window.addEventListener('patient-session-changed', () => {
    if (patientSession.getAuthStatus() === 'anonymous') void leaveAccount()
    else void syncReminders()
  })
  window.addEventListener('online', async () => {
    if (scope && patientSession.getAuthStatus() === 'anonymous') {
      patientSession.resetAuthStatus()
      if (!await httpService.restoreSession()) { await leaveAccount(); return }
    }
    await syncReminders()
  })
  document.addEventListener('visibilitychange', () => {
    lastTick = Date.now()
    if (document.visibilityState === 'visible') void syncReminders()
  })
  window.addEventListener('medication-checkin-updated', () => { void syncReminders() })
  window.addEventListener('care-context-changed', () => { void leaveAccount(true).then(() => { setTimeout(() => { void syncReminders() }, 0) }) })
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
      await restore; receive(notification)
    })
    void LocalNotifications.addListener('localNotificationActionPerformed', async event => {
      await restore; await syncReminders(); receive(event.notification, true)
    })
  }
  void restore.then(syncReminders)
}
