import { beforeEach, describe, expect, it, vi } from 'vitest'
import { medicationService } from '@/modules/patient/api/mvp'
import { httpService } from '@/shared/http/client'
import { patientSession } from '@/app/session'

vi.mock('@/shared/http/client', () => ({ httpService: { post: vi.fn(), put: vi.fn() } }))

describe('check-in concurrency guards', () => {
  beforeEach(() => patientSession.setCareContext(null))
  it('distinguishes a new online check-in from a correction of a known record', async () => {
    await medicationService.submitCheckin({ doseTaskId: 1, result: 'TAKEN' })
    await medicationService.correctCheckin(701, { result: 'MISSED' })
    expect(httpService.post).toHaveBeenCalledWith('/app-api/checkins', {
      doseTaskId: 1, result: 'TAKEN', clientRequestId: expect.any(String), expectedLastEffectiveCheckinId: null
    })
    expect(httpService.put).toHaveBeenCalledWith('/app-api/checkins/701/correct', {
      result: 'MISSED', clientRequestId: expect.any(String), expectedLastEffectiveCheckinId: 701
    })
  })

  it('preserves the original request and version when replaying a queued entry', async () => {
    patientSession.setCareContext(7)
    const entry = { careBindingId: 4, doseTaskId: 1, result: 'TAKEN', clientRequestId: '018b3786-550e-48ed-a2b9-8f5b81783735',
      expectedLastEffectiveCheckinId: 701 }
    await medicationService.submitCheckin(entry)
    expect(httpService.post).toHaveBeenLastCalledWith('/app-api/checkins', entry)
  })

  it('identifies the current family binding on both online check-in routes', async () => {
    patientSession.setCareContext(4)
    await medicationService.submitCheckin({ doseTaskId: 1, result: 'TAKEN' })
    await medicationService.correctCheckin(701, { result: 'MISSED' })
    expect(httpService.post).toHaveBeenLastCalledWith('/app-api/checkins', expect.objectContaining({ careBindingId: 4 }))
    expect(httpService.put).toHaveBeenLastCalledWith('/app-api/checkins/701/correct', expect.objectContaining({ careBindingId: 4 }))
  })
})
