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
  if (userStore.token) {
    notificationClient.connect()
  }
})

watch(
  () => userStore.token,
  (token) => {
    if (isNative) return
    if (token) {
      notificationClient.connect()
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
