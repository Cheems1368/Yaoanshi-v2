import { beforeEach, describe, expect, it, vi } from 'vitest'
import { applyCareAccount, authenticatedEntry, careState } from '@/app/careSession'
import { patientSession } from '@/app/session'
import type { CurrentAccountDTO } from '@/modules/patient/api/mvp'

const mocks = vi.hoisted(() => ({ clearProfile: vi.fn(), clearHealth: vi.fn() }))
vi.mock('@/modules/patient/api/mvp', () => ({ appAuthService: {} }))
vi.mock('@/services/userDataService', () => ({ userDataService: { clearUserData: mocks.clearProfile } }))
vi.mock('@/services/healthDataService', () => ({ healthDataService: { clearHealthData: mocks.clearHealth } }))

const family = (bindingId: number, bound = true): CurrentAccountDTO => ({
  accountId: 5, mobile: '13900139000', accountType: 'FAMILY', bound,
  patient: bound ? { id: 3, name: '患者' } : null,
  careBindingId: bound ? bindingId : null, careStatus: bound ? 'ACTIVE' : 'NONE', pendingInvitationCount: 0
})

describe('family identity and patient context', () => {
  beforeEach(() => { applyCareAccount(null); vi.clearAllMocks(); localStorage.clear() })

  it('routes accepted family to the same patient home and unbound family to care relationships', () => {
    expect(authenticatedEntry(family(4))).toBe('/tabs/home')
    expect(authenticatedEntry(family(4, false))).toBe('/family-accounts')
    expect(authenticatedEntry({ ...family(4, false), accountType: 'PATIENT', pendingInvitationCount: 1 })).toBe('/family-accounts')
  })

  it('clears both patient-data caches after unbinding without logging out the family account', () => {
    applyCareAccount(family(4))
    const epoch = careState.epoch
    applyCareAccount(family(4, false))
    expect(patientSession.getGateState().isBound).toBe(false)
    expect(careState.epoch).toBeGreaterThan(epoch)
    expect(mocks.clearProfile).toHaveBeenCalledTimes(2)
    expect(mocks.clearHealth).toHaveBeenCalledTimes(2)
  })

  it('treats a new binding to the same patient as a fresh context', () => {
    applyCareAccount(family(4))
    const epoch = careState.epoch
    applyCareAccount(family(7))
    expect(careState.epoch).toBeGreaterThan(epoch)
    expect(mocks.clearProfile).toHaveBeenCalledTimes(2)
  })
})
