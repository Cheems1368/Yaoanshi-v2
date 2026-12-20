import { reactive, watch } from 'vue'
import request from '@/utils/request'
import { useUserStore } from '@/store/user'

const downloadPath = /^\/admin-api\/(?:prescriptions\/\d+\/attachments\/\d+|help-orders\/\d+\/events\/\d+\/(?:attachments\/\d+|legacy-attachment))\/download$/
const mediaType = /^(?:image\/(?:jpeg|png|webp)|audio\/[a-z0-9.+-]+|application\/octet-stream)(?:;|$)/i

export function useAttachmentMedia(attachments, retry = () => 0, onFailure = () => {}) {
  const userStore = useUserStore()
  const media = reactive(new Map())
  const paths = () => JSON.stringify([...new Set(attachments().map(item => item.downloadUrl))])

  watch([paths, retry, () => userStore.isLoggedIn], ([value, , loggedIn], _, onCleanup) => {
    const controller = new AbortController()
    onCleanup(() => {
      controller.abort()
      for (const item of media.values()) if (item.url) URL.revokeObjectURL(item.url)
      media.clear()
    })
    if (!loggedIn) return

    for (const path of JSON.parse(value)) {
      media.set(path, { url: '', failed: false })
      void (async () => {
        try {
          if (typeof path !== 'string' || /[\r\n]/.test(path) || !downloadPath.test(path)) throw new Error('附件地址无效')
          const blob = await request({
            url: path,
            method: 'get',
            baseURL: import.meta.env.VITE_BACKEND_V2_API_BASE_URL || '',
            responseType: 'blob',
            adapter: 'fetch',
            fetchOptions: { redirect: 'error', cache: 'no-store' },
            signal: controller.signal,
            skipErrorToast: true
          })
          if (!mediaType.test(blob.type)) throw new Error('附件格式无效')
          if (!controller.signal.aborted) media.set(path, { url: URL.createObjectURL(blob), failed: false })
        } catch {
          if (!controller.signal.aborted) {
            media.set(path, { url: '', failed: true })
            onFailure(path)
          }
        }
      })()
    }
  }, { immediate: true, flush: 'sync' })

  return media
}
