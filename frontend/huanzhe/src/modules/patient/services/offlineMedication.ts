import { medicationService, type DoseTaskDTO } from '@/modules/patient/api/mvp'
import { patientSession } from '@/app/session'
import { isNativeMedicalCache, secureMedicalCache } from '@/app/secureMedicalCache'
import { cancelAllMedicationReminders, cancelMedicationReminder } from '@/modules/patient/services/localMedicationReminders'

const CACHE_TTL_MS = 48 * 60 * 60 * 1000
export const OFFLINE_CHECKIN_CONFLICT_EVENT = 'patient-offline-checkin-conflict'
let offlineCheckinConflictCount = 0
let offlineCheckinCancelledCount = 0

export function consumeOfflineCheckinConflictCount() {
  const count = offlineCheckinConflictCount
  offlineCheckinConflictCount = 0
  return count
}

export function consumeOfflineCheckinCancelledCount() {
  const count = offlineCheckinCancelledCount
  offlineCheckinCancelledCount = 0
  return count
}

function notifyOfflineCheckinConflict(cancelled = false) {
  offlineCheckinConflictCount += 1
  if (cancelled) offlineCheckinCancelledCount += 1
  if (typeof window !== 'undefined') window.dispatchEvent(new Event(OFFLINE_CHECKIN_CONFLICT_EVENT))
}

interface PendingCheckin {
  careBindingId?: number
  clientRequestId: string
  doseTaskId: number
  existingCheckinId?: number
  result: 'TAKEN' | 'MISSED' | 'SKIPPED'
  actualTakenAt?: string
  note?: string
  skipReason?: string
}

interface CachedPendingCheckin extends PendingCheckin {
  expiresAt: number
  correction?: Omit<PendingCheckin, 'doseTaskId'>
}

interface MedicalCacheState {
  version: 2
  accountSubject: string
  accountType?: string
  careBindingId?: number
  tasksExpiresAt: number
  tasks: DoseTaskDTO[]
  pendingCheckins: CachedPendingCheckin[]
  sealedUntilLogin?: boolean
}

interface LegacyMedicalCacheState {
  version: 1
  accountSubject: string
  expiresAt: number
  tasks: DoseTaskDTO[]
  pendingCheckins: PendingCheckin[]
}

const isNative = isNativeMedicalCache

const canUseOfflineCache = (message: string) => message === 'Network error'
  || (patientSession.getAuthStatus() === 'offline'
    && (message === 'Server error' || message === 'Session temporarily unavailable'))

const emptyState = (): MedicalCacheState => ({
  version: 2,
  accountSubject: patientSession.getAccountSubject() ?? '',
  accountType: patientSession.getAccountType() ?? undefined,
  careBindingId: patientSession.getCareBindingId() ?? undefined,
  tasksExpiresAt: 0,
  tasks: [],
  pendingCheckins: []
})

async function readState(): Promise<MedicalCacheState> {
  if (!isNative()) return emptyState()
  try {
    const { value } = await secureMedicalCache.read()
    if (!value) return emptyState()
    const parsed = JSON.parse(value) as MedicalCacheState | LegacyMedicalCacheState
    const accountSubject = patientSession.getAccountSubject()
    if (parsed.version !== 1 && parsed.version !== 2) {
      await secureMedicalCache.clear()
      return emptyState()
    }
    if (!accountSubject) return emptyState()
    if (parsed.accountSubject !== accountSubject) {
      await secureMedicalCache.clear()
      return emptyState()
    }
    const normalized: MedicalCacheState = parsed.version === 1
      ? {
          version: 2,
          accountSubject: parsed.accountSubject,
          accountType: undefined,
          tasksExpiresAt: parsed.expiresAt,
          tasks: parsed.tasks,
          pendingCheckins: parsed.pendingCheckins.map((pending) => ({ ...pending, expiresAt: parsed.expiresAt }))
        }
      : parsed
    if (normalized.careBindingId !== (patientSession.getCareBindingId() ?? undefined)) return emptyState()
    const now = Date.now()
    const pruned: MedicalCacheState = {
      ...normalized,
      tasks: normalized.tasksExpiresAt > now ? normalized.tasks : [],
      pendingCheckins: normalized.pendingCheckins.filter((pending) => pending.expiresAt > now)
    }
    const expiredDataRemoved = pruned.tasks.length !== normalized.tasks.length
      || pruned.pendingCheckins.length !== normalized.pendingCheckins.length
    if (expiredDataRemoved && patientSession.getAccountSubject() === accountSubject) {
      try {
        if (pruned.tasks.length === 0 && pruned.pendingCheckins.length === 0) {
          await secureMedicalCache.clear()
        } else {
          await secureMedicalCache.write({ value: JSON.stringify(pruned) })
        }
      } catch {
        // AtomicFile preserves the previous ciphertext; do not delete still-valid entries on cleanup I/O failure.
      }
    }
    return pruned
  } catch {
    await secureMedicalCache.clear().catch(() => undefined)
    return emptyState()
  }
}

async function writeState(state: MedicalCacheState) {
  if (!isNative()) return
  const accountSubject = patientSession.getAccountSubject()
  if (!accountSubject || !state.accountSubject || state.accountSubject !== accountSubject) {
    throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
  }
  if (state.tasks.length === 0 && state.pendingCheckins.length === 0) {
    await secureMedicalCache.clear()
    return
  }
  await secureMedicalCache.write({ value: JSON.stringify(state) })
}

let stateMutationTail: Promise<void> = Promise.resolve()

function mutateState<T>(mutation: (state: MedicalCacheState) => T | Promise<T>): Promise<T> {
  const operation = stateMutationTail.then(async () => {
    const state = await readState()
    const result = await mutation(state)
    await writeState(state)
    return result
  })
  stateMutationTail = operation.then(() => undefined, () => undefined)
  return operation
}

function applyPendingCheckins(tasks: DoseTaskDTO[], pendingCheckins: CachedPendingCheckin[]) {
  const pendingByTaskId = new Map<number, CachedPendingCheckin>()
  pendingCheckins.forEach((pending) => pendingByTaskId.set(pending.doseTaskId, pending))
  return tasks.map((task) => {
    const pending = pendingByTaskId.get(task.id)
    if (!pending) return task
    const visibleResult = pending.correction?.result ?? pending.result
    return { ...task, status: visibleResult === 'TAKEN' ? 'COMPLETED' : visibleResult === 'SKIPPED' ? 'SKIPPED' : 'MISSED' }
  })
}

const makeRequestId = () => globalThis.crypto?.randomUUID?.()
  ?? `checkin-${Date.now()}-${Math.random().toString(16).slice(2)}`

export function toShanghaiIso(localValue?: string) {
  if (!localValue) return undefined
  const date = new Date(`${localValue.length === 16 ? `${localValue}:00` : localValue}+08:00`)
  if (Number.isNaN(date.getTime())) throw new Error('实际服药时间无效')
  return date.toISOString()
}

async function mergePendingCheckin(
  payload: PendingCheckin,
  expectedAccountSubject: string,
  enqueueIfMissing: boolean
) {
  const operation = stateMutationTail.then(async () => {
    const state = await readState()
    if (patientSession.getAccountSubject() !== expectedAccountSubject
      || state.accountSubject !== expectedAccountSubject) {
      throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
    }
    const existing = state.pendingCheckins.find((item) => item.doseTaskId === payload.doseTaskId)
    if (!existing) {
      if (enqueueIfMissing) {
        state.pendingCheckins.push({ ...payload, expiresAt: Date.now() + CACHE_TTL_MS })
        await writeState(state)
      }
      return enqueueIfMissing
    }
    existing.correction = {
      careBindingId: payload.careBindingId,
      clientRequestId: payload.clientRequestId,
      result: payload.result,
      actualTakenAt: payload.actualTakenAt,
      note: payload.note,
      skipReason: payload.skipReason
    }
    await writeState(state)
    return true
  })
  stateMutationTail = operation.then(() => undefined, () => undefined)
  return operation
}

export async function cacheDoseTasks(tasks: DoseTaskDTO[], expectedAccountSubject: string) {
  if (!isNative()) return tasks
  return mutateState((state) => {
    if (patientSession.getAccountSubject() !== expectedAccountSubject || state.accountSubject !== expectedAccountSubject) {
      throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
    }
    state.tasks = tasks
    state.tasksExpiresAt = Date.now() + CACHE_TTL_MS
    state.sealedUntilLogin = false
    return applyPendingCheckins(state.tasks, state.pendingCheckins)
  })
}

export async function cacheOfflineAccountType(accountType: string, expectedAccountSubject: string) {
  if (!isNative()) return
  const normalized = accountType.toUpperCase()
  if (normalized !== 'PATIENT' && normalized !== 'FAMILY') return
  await mutateState((state) => {
    if (patientSession.getAccountSubject() !== expectedAccountSubject || state.accountSubject !== expectedAccountSubject) {
      throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
    }
    state.accountType = normalized
  })
}

export async function getCachedDoseTasks() {
  const state = await readState()
  return applyPendingCheckins(state.tasks, state.pendingCheckins)
}

const formatLocalDate = (date: Date) => {
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit'
  }).format(date)
}

export async function loadMedicationTasks(days = 7): Promise<{ tasks: DoseTaskDTO[]; offline: boolean }> {
  const accountSubject = patientSession.getAccountSubject()
  const dateFrom = formatLocalDate(new Date())
  const dateTo = new Date(`${dateFrom}T00:00:00+08:00`)
  dateTo.setUTCDate(dateTo.getUTCDate() + Math.min(Math.max(days, 1), 7) - 1)
  try {
    await replayPendingCheckins()
    if (isNative() && (!accountSubject || patientSession.getAccountSubject() !== accountSubject)) {
      throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
    }
    const response = await medicationService.getDoseTasks(dateFrom, formatLocalDate(dateTo))
    if (isNative() && patientSession.getAccountSubject() !== accountSubject) {
      throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
    }
    const tasks = response.data ?? []
    const visibleTasks = isNative() ? await cacheDoseTasks(tasks, accountSubject as string) : tasks
    return { tasks: visibleTasks, offline: false }
  } catch (error) {
    if (!isNative()) throw error
    const message = error instanceof Error ? error.message : ''
    if (message === 'AUTHENTICATED_ACCOUNT_CHANGED' || patientSession.getAccountSubject() !== accountSubject) {
      return { tasks: [], offline: true }
    }
    if (message === 'PATIENT_BIND_CONFLICT' || message === 'PATIENT_NOT_FOUND') {
      patientSession.clearGateState()
      window.dispatchEvent(new CustomEvent('patient-binding-invalidated', { detail: { accountSubject } }))
      await clearMedicalCache()
      await cancelAllMedicationReminders()
      throw error
    }
    if (!canUseOfflineCache(message)) throw error
    return { tasks: await getCachedDoseTasks(), offline: true }
  }
}

export async function submitOrQueueCheckin(
  task: Pick<DoseTaskDTO, 'id' | 'lastEffectiveCheckinId' | 'taskDate'>,
  result: 'TAKEN' | 'MISSED' | 'SKIPPED',
  options: { actualTakenAt?: string; skipReason?: string } = {}
): Promise<'submitted' | 'queued'> {
  const expectedAccountSubject = patientSession.getAccountSubject()
  const notifyCheckin = (outcome: 'submitted' | 'queued') => {
    if (expectedAccountSubject && patientSession.getAccountSubject() === expectedAccountSubject) {
      window.dispatchEvent(new CustomEvent('medication-checkin-updated', {
        detail: { taskId: task.id, accountSubject: expectedAccountSubject }
      }))
    }
    return outcome
  }
  const payload: PendingCheckin = {
    careBindingId: patientSession.getCareBindingId() ?? undefined,
    clientRequestId: makeRequestId(),
    doseTaskId: task.id,
    existingCheckinId: task.lastEffectiveCheckinId ?? undefined,
    result,
    actualTakenAt: result === 'TAKEN' ? (options.actualTakenAt || new Date().toISOString()) : undefined,
    note: result === 'TAKEN' ? '患者端提交' : '',
    skipReason: options.skipReason?.trim() || undefined
  }

  if (isNative() && expectedAccountSubject) {
    const merged = await mergePendingCheckin(payload, expectedAccountSubject, false)
    if (merged) {
      if (patientSession.getAccountSubject() !== expectedAccountSubject) {
        throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
      }
      if (navigator.onLine && patientSession.getAccessToken()) await replayPendingCheckins()
      if (patientSession.getAccountSubject() !== expectedAccountSubject) {
        throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
      }
      const latestState = await readState()
      return notifyCheckin(latestState.pendingCheckins.some((item) => item.doseTaskId === task.id) ? 'queued' : 'submitted')
    }
  }

  let submitted: Awaited<ReturnType<typeof medicationService.submitCheckin>>
  try {
    if (payload.existingCheckinId) {
      submitted = await medicationService.correctCheckin(payload.existingCheckinId, {
        careBindingId: payload.careBindingId,
        clientRequestId: payload.clientRequestId,
        result: payload.result,
        actualTakenAt: payload.actualTakenAt,
        note: payload.note,
        skipReason: payload.skipReason
      })
    } else {
      submitted = await medicationService.submitCheckin(payload)
    }
  } catch (error) {
    const message = error instanceof Error ? error.message : ''
    if (!isNative() || !canUseOfflineCache(message)) throw error
    if (!expectedAccountSubject || patientSession.getAccountSubject() !== expectedAccountSubject) {
      throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
    }
    await mergePendingCheckin(payload, expectedAccountSubject, true)
    return notifyCheckin('queued')
  }
  if (isNative() && expectedAccountSubject && submitted.data?.id) {
    if (patientSession.getAccountSubject() !== expectedAccountSubject) {
      throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
    }
    let authoritativeTask: DoseTaskDTO | null | undefined
    if (submitted.data.effective === false) {
      if (task.taskDate) {
        const response = await medicationService.getDoseTasks(task.taskDate, task.taskDate)
        authoritativeTask = response.data.find((item) => item.id === task.id) ?? null
      } else {
        authoritativeTask = null
      }
    }
    await mutateState((state) => {
      if (state.accountSubject !== expectedAccountSubject
        || patientSession.getAccountSubject() !== expectedAccountSubject) {
        throw new Error('AUTHENTICATED_ACCOUNT_CHANGED')
      }
      const taskIndex = state.tasks.findIndex((item) => item.id === task.id)
      if (taskIndex < 0) return
      if (authoritativeTask === null) state.tasks.splice(taskIndex, 1)
      else if (authoritativeTask) state.tasks[taskIndex] = authoritativeTask
      else {
        const cachedTask = state.tasks[taskIndex]
        const result = submitted.data.result || payload.result
        cachedTask.status = result === 'TAKEN' ? 'COMPLETED' : result === 'SKIPPED' ? 'SKIPPED' : 'MISSED'
        cachedTask.lastEffectiveCheckinId = submitted.data.id
        cachedTask.notificationStatus = 'ACKED'
        cachedTask.reminderStage = 'HANDLED'
      }
    })
    if (patientSession.getAccountSubject() === expectedAccountSubject) {
      await cancelMedicationReminder(task.id).catch(() => undefined)
    }
  }
  return notifyCheckin('submitted')
}

interface ReplayAttempt {
  accountSubject: string
  promise: Promise<number>
}

let replayAttempt: ReplayAttempt | null = null

async function replayPendingCheckinsInternal(accountSubject: string) {
  if (!isNative() || !navigator.onLine || !patientSession.getAccessToken()) return 0
  const state = await readState()
  if (state.accountSubject !== accountSubject || patientSession.getAccountSubject() !== accountSubject) return 0
  let synced = 0
  for (const pending of [...state.pendingCheckins]) {
    let replaySnapshot: CachedPendingCheckin | undefined = pending
    try {
      while (replaySnapshot) {
        if (replaySnapshot.careBindingId !== (patientSession.getCareBindingId() ?? undefined)) return synced
        const submitted = replaySnapshot.existingCheckinId
          ? await medicationService.correctCheckin(replaySnapshot.existingCheckinId, {
              careBindingId: replaySnapshot.careBindingId,
              clientRequestId: replaySnapshot.clientRequestId,
              result: replaySnapshot.result,
              actualTakenAt: replaySnapshot.actualTakenAt,
              note: replaySnapshot.note,
              skipReason: replaySnapshot.skipReason
            })
          : await medicationService.submitCheckin({
              careBindingId: replaySnapshot.careBindingId,
              clientRequestId: replaySnapshot.clientRequestId,
              doseTaskId: replaySnapshot.doseTaskId,
              result: replaySnapshot.result,
              actualTakenAt: replaySnapshot.actualTakenAt,
              note: replaySnapshot.note,
              skipReason: replaySnapshot.skipReason
            })
        let effectiveRecord = submitted.data
        if (replaySnapshot.correction) {
          let correctionTargetId: number | null | undefined = submitted.data?.id ?? replaySnapshot.existingCheckinId
          if (submitted.data?.effective === false) {
            const cachedTask = (await readState()).tasks.find((task) => task.id === replaySnapshot?.doseTaskId)
            if (!cachedTask?.taskDate) break
            const response = await medicationService.getDoseTasks(cachedTask.taskDate, cachedTask.taskDate)
            correctionTargetId = response.data.find((task) => task.id === replaySnapshot?.doseTaskId)?.lastEffectiveCheckinId
          }
          if (!correctionTargetId) break
          const corrected = await medicationService.correctCheckin(correctionTargetId, replaySnapshot.correction)
          effectiveRecord = corrected.data
        }
        if (!effectiveRecord?.id) break
        let authoritativeTask: DoseTaskDTO | null | undefined
        if (effectiveRecord.effective === false) {
          const cachedTask = (await readState()).tasks.find((task) => task.id === replaySnapshot?.doseTaskId)
          if (cachedTask?.taskDate) {
            const response = await medicationService.getDoseTasks(cachedTask.taskDate, cachedTask.taskDate)
            if (!Array.isArray(response.data)) break
            authoritativeTask = response.data.find((task) => task.id === replaySnapshot?.doseTaskId) ?? null
          } else {
            authoritativeTask = null
          }
        }
        if (patientSession.getAccountSubject() !== accountSubject) return synced
        const outcome = await mutateState((currentState) => {
          const currentIndex = currentState.pendingCheckins.findIndex(
            (item) => item.clientRequestId === replaySnapshot?.clientRequestId
          )
          if (currentIndex < 0) return { removed: true, cancelReminder: false }
          const current = currentState.pendingCheckins[currentIndex]
          if (current.correction?.clientRequestId !== replaySnapshot?.correction?.clientRequestId) {
            return { removed: false, cancelReminder: false }
          }
          currentState.pendingCheckins.splice(currentIndex, 1)
          const taskIndex = currentState.tasks.findIndex((task) => task.id === current.doseTaskId)
          if (authoritativeTask === null) {
            if (taskIndex >= 0) currentState.tasks.splice(taskIndex, 1)
            return { removed: true, cancelReminder: true }
          }
          if (taskIndex >= 0 && authoritativeTask) {
            currentState.tasks[taskIndex] = authoritativeTask
          } else if (taskIndex >= 0) {
            const cachedTask = currentState.tasks[taskIndex]
            const result = current.correction?.result ?? current.result
            cachedTask.status = result === 'TAKEN' ? 'COMPLETED' : result === 'SKIPPED' ? 'SKIPPED' : 'MISSED'
            cachedTask.lastEffectiveCheckinId = effectiveRecord.id
            cachedTask.notificationStatus = 'ACKED'
            cachedTask.reminderStage = 'HANDLED'
          }
          return { removed: true, cancelReminder: !authoritativeTask || authoritativeTask.status !== 'PENDING' }
        })
        if (outcome.cancelReminder && patientSession.getAccountSubject() === accountSubject) {
          await cancelMedicationReminder(replaySnapshot.doseTaskId).catch(() => undefined)
        }
        if (outcome.removed) {
          synced += 1
          break
        }
        const latestState = await readState()
        replaySnapshot = latestState.pendingCheckins.find(
          (item) => item.clientRequestId === pending.clientRequestId
        )
      }
    } catch (error) {
      if (patientSession.getAccountSubject() !== accountSubject) return synced
      const errorCode = (error as { code?: number })?.code
      const message = error instanceof Error ? error.message : ''
      if (errorCode === 40009 || errorCode === 40036 ||
          message === 'DOSE_TASK_EDIT_WINDOW_EXPIRED' || message === 'DOSE_TASK_CANCELLED'
          || message === 'CHECKIN_SYNC_CONFLICT') {
        const cachedTask = (await readState()).tasks.find((task) => task.id === pending.doseTaskId)
        let authoritativeTask: DoseTaskDTO | null = null
        if (cachedTask?.taskDate) {
          try {
            const response = await medicationService.getDoseTasks(cachedTask.taskDate, cachedTask.taskDate)
            if (!Array.isArray(response.data)) break
            authoritativeTask = response.data.find((task) => task.id === pending.doseTaskId) ?? null
          } catch {
            break
          }
        }
        if (patientSession.getAccountSubject() !== accountSubject) return synced
        const removed = await mutateState((currentState) => {
          if (currentState.accountSubject !== accountSubject) return false
          const currentIndex = currentState.pendingCheckins.findIndex(
            (item) => item.clientRequestId === pending.clientRequestId
          )
          if (currentIndex < 0
            || currentState.pendingCheckins[currentIndex].correction?.clientRequestId !== replaySnapshot?.correction?.clientRequestId) {
            return false
          }
          currentState.pendingCheckins.splice(currentIndex, 1)
          const taskIndex = currentState.tasks.findIndex((task) => task.id === pending.doseTaskId)
          if (taskIndex >= 0 && authoritativeTask) currentState.tasks[taskIndex] = authoritativeTask
          else if (taskIndex >= 0) currentState.tasks.splice(taskIndex, 1)
          return true
        })
        if (removed && patientSession.getAccountSubject() === accountSubject) {
          notifyOfflineCheckinConflict(errorCode === 40036 || message === 'DOSE_TASK_CANCELLED')
          if (!authoritativeTask || authoritativeTask.status !== 'PENDING') {
            await cancelMedicationReminder(pending.doseTaskId).catch(() => undefined)
          }
        }
        continue
      }
      if (errorCode === 40025 || message === 'DOSE_TASK_NOT_FOUND') {
        await mutateState((currentState) => {
          if (currentState.accountSubject !== accountSubject) return
          currentState.pendingCheckins = currentState.pendingCheckins.filter(
            (item) => item.doseTaskId !== pending.doseTaskId
          )
          currentState.tasks = currentState.tasks.filter((task) => task.id !== pending.doseTaskId)
        })
        if (patientSession.getAccountSubject() === accountSubject) {
          await cancelMedicationReminder(pending.doseTaskId).catch(() => undefined)
        }
        continue
      }
      break
    }
  }
  return synced
}

export function replayPendingCheckins() {
  const accountSubject = patientSession.getAccountSubject()
  if (!accountSubject) return Promise.resolve(0)
  if (replayAttempt?.accountSubject === accountSubject) return replayAttempt.promise

  const promise = replayPendingCheckinsInternal(accountSubject).finally(() => {
    if (replayAttempt?.promise === promise) replayAttempt = null
  })
  replayAttempt = { accountSubject, promise }
  return promise
}

export async function clearMedicalCache() {
  if (!isNative()) return
  const operation = stateMutationTail.then(() => secureMedicalCache.clear())
  stateMutationTail = operation.then(() => undefined, () => undefined)
  await operation
}

export async function sealPendingCheckinsForSessionExpiry(expectedAccountSubject: string | null) {
  if (!isNative()) return
  const operation = stateMutationTail.then(async () => {
    try {
      const { value } = await secureMedicalCache.read()
      if (!value) return
      const parsed = JSON.parse(value) as MedicalCacheState | LegacyMedicalCacheState
      if ((parsed.version !== 1 && parsed.version !== 2) || !parsed.accountSubject
        || (expectedAccountSubject && parsed.accountSubject !== expectedAccountSubject)) {
        await secureMedicalCache.clear()
        return
      }
      const now = Date.now()
      const pendingCheckins = parsed.version === 1
        ? parsed.pendingCheckins.filter(() => parsed.expiresAt > now)
          .map((pending) => ({ ...pending, expiresAt: parsed.expiresAt }))
        : parsed.pendingCheckins.filter((pending) => pending.expiresAt > now)
      if (pendingCheckins.length === 0) {
        await secureMedicalCache.clear()
        return
      }
      await secureMedicalCache.write({ value: JSON.stringify({
        version: 2,
        accountSubject: parsed.accountSubject,
        careBindingId: parsed.version === 2 ? parsed.careBindingId : undefined,
        tasksExpiresAt: 0,
        tasks: [],
        pendingCheckins,
        sealedUntilLogin: true
      } satisfies MedicalCacheState) })
    } catch {
      await secureMedicalCache.clear().catch(() => undefined)
    }
  })
  stateMutationTail = operation.then(() => undefined, () => undefined)
  await operation
}
