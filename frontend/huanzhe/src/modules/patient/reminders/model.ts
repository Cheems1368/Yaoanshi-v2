import type { DoseTaskDTO } from '@/modules/patient/api/mvp'

export interface ReminderWindow {
  patientId: number
  planId: number | null
  planVersion: number | null
  windowStart: string
  windowEnd: string
  tasks: DoseTaskDTO[]
}

export interface PendingCheckin {
  owner?: string
  careBindingId?: number
  clientRequestId: string
  doseTaskId: number
  expectedLastEffectiveCheckinId: number | null
  actualTakenAt: string
  task: DoseTaskDTO
  error?: string
  conflict?: DoseTaskDTO
  correcting?: number
  resolved?: boolean
}

export interface ReminderCache {
  accountType?: string
  bindingId?: number
  window: ReminderWindow | null
  pending: PendingCheckin[]
  dismissed: string[]
  sound: boolean
  vibration: boolean
}

export const taskKey = (task: DoseTaskDTO) => `${task.id}:${task.scheduledAt}`

export function checkinConflictMessage(error: unknown) {
  if (!(error instanceof Error)) return
  if (error.message === 'CHECKIN_SYNC_CONFLICT') return '打卡记录已更新，本次未保存，请核对最新记录。'
  if (error.message === 'DOSE_TASK_CANCELLED' || error.message === 'DOSE_TASK_NOT_FOUND') {
    return '用药任务已失效，本次未保存，请核对当前计划。'
  }
}

export function checkinRequestId() {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}
export const beijingTime = (value: string) => new Date(value).toLocaleTimeString('zh-CN', {
  hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: 'Asia/Shanghai'
})

export const beijingDate = () => new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })

export function groupReminders(tasks: DoseTaskDTO[], pending: PendingCheckin[], now: number) {
  const handled = new Set(pending.map(p => p.doseTaskId))
  const groups = new Map<string, DoseTaskDTO[]>()
  for (const task of tasks) {
    if (task.status !== 'PENDING' || handled.has(task.id) || !task.scheduledAt) continue
    const time = Date.parse(task.scheduledAt)
    if (!Number.isFinite(time) || time <= now) continue
    const group = groups.get(task.scheduledAt) || []
    group.push(task)
    groups.set(task.scheduledAt, group)
  }
  return [...groups].sort(([a], [b]) => Date.parse(a) - Date.parse(b))
}
