<template>
  <router-view />
</template>

<script setup>
import { onBeforeUnmount, onMounted, watch } from 'vue'
import { useUserStore } from '@/store/user'
import { createAdminNotificationClient } from '@/utils/adminNotifications'
import { isNative, pharmacistNative } from '@/utils/native'
import { useRouter } from 'vue-router'

const userStore = useUserStore()
const router = useRouter()
const nativeListeners = []
const notificationClient = createAdminNotificationClient(() => userStore.token)

const notificationIdentity = () => {
  if (!userStore.token || !userStore.userInfo.id) return ''
  try {
    const payload = JSON.parse(atob(userStore.token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')))
    return `${payload.tenantId}:${payload.userId}:${payload.effectiveRole || userStore.userRole}`
  } catch {
    return `${userStore.userInfo.id}:${userStore.userRole}:${[...userStore.userInfo.roles].sort().join(',')}`
  }
}

onMounted(() => {
  if (isNative) {
    pharmacistNative.addListener('notification', (payload) => {
      window.dispatchEvent(new CustomEvent('admin-notification', { detail: payload }))
    }).then((listener) => nativeListeners.push(listener))
    pharmacistNative.addListener('openOrder', ({ orderId }) => {
      router.push(orderId ? `/mobile/workorders/${Number(orderId)}` : '/mobile/workorders')
    }).then((listener) => nativeListeners.push(listener))
    pharmacistNative.addListener('sessionExpired', () => {
      userStore.clearAuthState()
      router.replace('/login')
    }).then((listener) => nativeListeners.push(listener))
    return
  }
  userStore.initUserInfo()
  notificationClient.connect(notificationIdentity())
})

watch(
  notificationIdentity,
  (identity) => {
    if (isNative) return
    if (identity) {
      notificationClient.connect(identity)
      return
    }
    notificationClient.disconnect()
  }
)

onBeforeUnmount(() => {
  nativeListeners.forEach((listener) => listener.remove())
  notificationClient.disconnect()
})
</script>
