import { reactive, watch } from 'vue'
import { careState } from '@/app/careSession'
import { httpService } from '@/shared/http/client'

const downloadPath = /^\/app-api\/(?:prescriptions\/\d+\/attachments\/\d+|help-orders\/\d+\/events\/\d+\/(?:attachments\/\d+|legacy-attachment))\/download(?:\?bindingId=\d+)?$/
const mediaType = /^(?:image\/(?:jpeg|png|webp)|audio\/[a-z0-9.+-]+|application\/octet-stream)(?:;|$)/i

export function isPatientAttachmentPath(path: unknown): path is string {
  return typeof path === 'string' && !/[\r\n]/.test(path) && downloadPath.test(path)
}

export function useAttachmentMedia(attachments: () => { downloadUrl: string }[]) {
  const media = reactive(new Map<string, { url: string; failed: boolean }>())
  const paths = () => JSON.stringify([...new Set(attachments().map(item => item.downloadUrl))])

  watch([paths, () => careState.epoch, () => careState.account?.bound], ([value, , bound], _, onCleanup) => {
    const controller = new AbortController()
    onCleanup(() => {
      controller.abort()
      for (const item of media.values()) if (item.url) URL.revokeObjectURL(item.url)
      media.clear()
    })
    if (!bound) return

    for (const path of JSON.parse(value) as string[]) {
      media.set(path, { url: '', failed: false })
      void (async () => {
        try {
          if (!isPatientAttachmentPath(path)) throw new Error('附件地址无效')
          const blob = await httpService.download(path, controller.signal)
          if (!mediaType.test(blob.type)) throw new Error('附件格式无效')
          if (!controller.signal.aborted) media.set(path, { url: URL.createObjectURL(blob), failed: false })
        } catch {
          if (!controller.signal.aborted) media.set(path, { url: '', failed: true })
        }
      })()
    }
  }, { immediate: true, flush: 'sync' })

  return media
}
