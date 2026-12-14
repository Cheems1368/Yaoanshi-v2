import { afterEach, describe, it, expect, vi } from 'vitest'
import { beijingTime, checkinRequestId, groupReminders, type PendingCheckin } from '../../src/modules/patient/reminders/model'
import type { DoseTaskDTO } from '../../src/modules/patient/api/mvp'

const task = (id: number, at: string, status = 'PENDING') => ({
  id, patientId: 1, planId: 1, planItemId: id, scheduledAt: at, status, drugName: '演示药品', dosage: '1片'
} as DoseTaskDTO)

describe('medication reminder scheduling', () => {
  afterEach(() => vi.unstubAllGlobals())
  it('creates distinct valid request UUIDs on Android WebViews without randomUUID', () => {
    const webCrypto = crypto
    vi.stubGlobal('crypto', { getRandomValues: (bytes: Uint8Array) => webCrypto.getRandomValues(bytes) })
    const first = checkinRequestId()
    const second = checkinRequestId()
    expect(first).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
    expect(second).not.toBe(first)
  })
  it('groups simultaneous drugs and excludes completed and locally recorded tasks', () => {
    const at = '2026-10-06T00:00:00Z'
    const tasks = [task(1, at), task(2, at), task(3, at, 'COMPLETED'), task(4, at)]
    const pending = [{ doseTaskId: 4 } as PendingCheckin]
    expect(groupReminders(tasks, pending, Date.parse(at) - 1000)).toEqual([[at, tasks.slice(0, 2)]])
  })
  it('does not replay historic overdue or invalid times', () => {
    const now = Date.parse('2026-10-06T00:00:00Z')
    expect(groupReminders([task(1, '2026-10-05T23:59:00Z'), task(2, 'invalid')], [], now)).toEqual([])
  })
  it('keeps Beijing clock time across UTC midnight', () => {
    expect(beijingTime('2026-10-05T16:05:00Z')).toBe('00:05')
    expect(beijingTime('2026-10-05T16:00:00Z')).toBe('00:00')
    expect(beijingTime('2026-10-06T00:00:00Z')).toBe('08:00')
  })
})
