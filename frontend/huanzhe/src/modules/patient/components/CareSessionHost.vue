<template>
  <ion-toast :is-open="showInvitation" message="你有新的照护邀请，请核对后接受。" :duration="7000"
    :buttons="[{ text: '查看', handler: openInvitations }]" @did-dismiss="showInvitation = false" />
</template>

<script setup lang="ts">
import { patientNative, usesNativePatientSession } from '@/utils/patientNative'
import type { PluginListenerHandle } from '@capacitor/core'
import { onMounted, onUnmounted, ref } from 'vue'
import { IonToast } from '@ionic/vue'
import { useRouter } from 'vue-router'
import { applyCareAccount, careState, invalidateCareAccount, refreshCareAccount } from '@/app/careSession'
import { patientSession } from '@/app/session'
import { APP_NOTIFICATION_EVENT, createAppNotificationClient } from '@/utils/appNotifications'

const router = useRouter()
const showInvitation = ref(false)
const createNotifications = () => createAppNotificationClient(() => patientSession.getAccessToken(), () => patientSession.getAccountSubject(), () => { void refresh() })
let notifications = createNotifications()
const nativeListeners: PluginListenerHandle[] = []
let timer: ReturnType<typeof setInterval> | undefined
let lastSessionGeneration = patientSession.getSessionGeneration()
let lastInvitationCount = 0
function openInvitations() { void router.push('/family-accounts') }
async function refresh() {
  if (patientSession.getAuthStatus() === 'anonymous') {
    notifications.disconnect()
    applyCareAccount(null)
    lastInvitationCount = 0
    return
  }
  if (patientSession.getAuthStatus() !== 'authenticated') return
  const generation = patientSession.getSessionGeneration()
  try {
    const account = await refreshCareAccount()
    if (generation !== patientSession.getSessionGeneration()
        || account.accountId !== careState.account?.accountId || account.careBindingId !== careState.account?.careBindingId) return
    if (account.pendingInvitationCount > lastInvitationCount) showInvitation.value = true
    lastInvitationCount = account.pendingInvitationCount
    void notifications.connect()
    if (account.accountType === 'FAMILY' && !account.bound && router.currentRoute.value.path !== '/family-accounts') {
      await router.replace('/family-accounts')
    }
  } catch { /* Keep the current view on transient network failures; business APIs recheck authorization. */ }
}
function visible() { if (document.visibilityState === 'visible') void refresh() }
function sessionChanged() {
  const generation = patientSession.getSessionGeneration()
  if (generation !== lastSessionGeneration) {
    lastSessionGeneration = generation
    lastInvitationCount = 0
    showInvitation.value = false
    notifications.disconnect()
    notifications = createNotifications()
    applyCareAccount(null)
  }
  queueMicrotask(() => { void refresh() })
}
function accessRevoked() {
  if (careState.account?.bound) invalidateCareAccount()
  void refresh()
}
function notification(event: Event) {
  const type = (event as CustomEvent<{ businessType?: string }>).detail?.businessType || ''
  if (type === 'CARE_CONTEXT_CHANGED') {
    const bindingId = (event as CustomEvent<{ businessId?: number }>).detail?.businessId
    if (careState.account?.accountType === 'FAMILY' && Number(bindingId) === careState.account.careBindingId) {
      accessRevoked()
    } else void refresh()
  } else if (type.startsWith('FAMILY_')) void refresh()
  if (type === 'MEDICATION_STATE_CHANGED' || type === 'MEDICATION_FAMILY_REMINDER') window.dispatchEvent(new Event('medication-checkin-updated'))
}
onMounted(() => {
  if (usesNativePatientSession()) void registerNativeListeners()
  void refresh()
  timer = setInterval(visible, 15000)
  window.addEventListener('patient-session-changed', sessionChanged)
  window.addEventListener('care-access-revoked', accessRevoked)
  window.addEventListener('online', refresh)
  window.addEventListener(APP_NOTIFICATION_EVENT, notification)
  document.addEventListener('visibilitychange', visible)
})
async function registerNativeListeners() {
  nativeListeners.push(await patientNative.addListener('notification', data => notification(new CustomEvent(APP_NOTIFICATION_EVENT, { detail: data }))))
  nativeListeners.push(await patientNative.addListener('careChanged', data => {
    if (data.bindingId == null || Number(data.bindingId) === careState.account?.careBindingId) accessRevoked()
    else void refresh()
  }))
  const navigate = (data: { route?: unknown }) => {
    if (data.route === '/medication-reminder') void router.push('/medication-reminder')
  }
  nativeListeners.push(await patientNative.addListener('notificationAction', navigate))
  navigate(await patientNative.pendingRoute())
}
onUnmounted(() => {
  if (timer) clearInterval(timer)
  notifications.disconnect()
  for (const listener of nativeListeners) void listener.remove()
  window.removeEventListener('patient-session-changed', sessionChanged)
  window.removeEventListener('care-access-revoked', accessRevoked)
  window.removeEventListener('online', refresh)
  window.removeEventListener(APP_NOTIFICATION_EVENT, notification)
  document.removeEventListener('visibilitychange', visible)
})
</script>
