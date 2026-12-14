import { reactive } from 'vue'
import { appAuthService, type CurrentAccountDTO } from '@/modules/patient/api/mvp'
import { patientSession } from '@/app/session'
import { userDataService } from '@/services/userDataService'
import { healthDataService } from '@/services/healthDataService'

export const careState = reactive({ account: null as CurrentAccountDTO | null, epoch: 0 })
let request: Promise<CurrentAccountDTO> | null = null

export function applyCareAccount(account: CurrentAccountDTO | null) {
  const key = (value: CurrentAccountDTO | null) => value
    ? `${value.accountId}:${value.accountType}:${value.patient?.id ?? ''}:${value.careBindingId ?? ''}` : ''
  if (key(account) !== key(careState.account)) {
    userDataService.clearUserData()
    healthDataService.clearHealthData()
    // There are no patient views to evict on the first authenticated load.
    if (careState.account) careState.epoch++
    window.dispatchEvent(new Event('care-context-changed'))
  }
  careState.account = account
  patientSession.setBindingStatus(Boolean(account?.bound))
  if (!account?.bound) patientSession.setActivePlanStatus(false)
}

export async function refreshCareAccount() {
  if (!request) {
    const generation = patientSession.getSessionGeneration()
    request = appAuthService.getCurrentAccount().then(response => {
      if (generation !== patientSession.getSessionGeneration() || patientSession.getAuthStatus() !== 'authenticated') {
        throw new Error('账号已切换，请重试')
      }
      applyCareAccount(response.data)
      return response.data
    }).finally(() => { request = null })
  }
  return request
}

export function authenticatedEntry(account: CurrentAccountDTO) {
  if (account.bound) return '/tabs/home'
  if (account.accountType === 'FAMILY' || account.pendingInvitationCount > 0) return '/family-accounts'
  return '/realname'
}
