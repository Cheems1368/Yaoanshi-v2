import { reactive } from 'vue'
import { appAuthService, type CurrentAccountDTO } from '@/modules/patient/api/mvp'
import { patientSession } from '@/app/session'
import { userDataService } from '@/services/userDataService'
import { healthDataService } from '@/services/healthDataService'

export const careState = reactive({ account: null as CurrentAccountDTO | null, epoch: 0 })
let request: { generation: number; careGeneration: number; result: Promise<CurrentAccountDTO> } | null = null

export function invalidateCareAccount() {
  applyCareAccount(null, true)
}

export function applyCareAccount(account: CurrentAccountDTO | null, invalidate = false) {
  const key = (value: CurrentAccountDTO | null) => value
    ? `${value.accountId}:${value.accountType}:${value.patient?.id ?? ''}:${value.careBindingId ?? ''}:${value.bound}` : ''
  const previous = careState.account
  const changed = invalidate || key(account) !== key(previous)
  if (changed) patientSession.setCareContext(account?.careBindingId ?? null)
  if (account) patientSession.setAccountType(account.accountType)
  careState.account = account
  patientSession.setBindingStatus(Boolean(account?.bound))
  if (!account?.bound || changed) patientSession.setActivePlanStatus(false)
  if (changed) {
    userDataService.clearUserData()
    healthDataService.clearHealthData()
    if (previous || invalidate) careState.epoch++
    window.dispatchEvent(new Event('care-context-changed'))
  }
}

export function refreshCareAccount() {
  const generation = patientSession.getSessionGeneration()
  const careGeneration = patientSession.getCareGeneration()
  if (request?.generation === generation && request.careGeneration === careGeneration) return request.result

  const result: Promise<CurrentAccountDTO> = appAuthService.getCurrentAccount().then(response => {
    if (generation !== patientSession.getSessionGeneration() || careGeneration !== patientSession.getCareGeneration()
        || patientSession.getAuthStatus() !== 'authenticated') {
      throw new Error('账号或照护关系已变化，请重试')
    }
    applyCareAccount(response.data)
    return response.data
  }).finally(() => { if (request?.result === result) request = null })
  request = { generation, careGeneration, result }
  return result
}

export function authenticatedEntry(account: CurrentAccountDTO) {
  if (account.bound) return '/tabs/home'
  if (account.accountType === 'FAMILY' || account.pendingInvitationCount > 0) return '/family-accounts'
  return '/realname'
}
