import { effectScope, reactive, ref } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { careState } from '@/app/careSession'
import { isPatientAttachmentPath, useAttachmentMedia } from '@/modules/patient/composables/useAttachmentMedia'

const mocks = vi.hoisted(() => ({ download: vi.fn(), createObjectURL: vi.fn(), revokeObjectURL: vi.fn() }))
vi.mock('@/app/careSession', () => ({ careState: reactive({ account: { bound: true }, epoch: 0 }) }))
vi.mock('@/shared/http/client', () => ({ httpService: { download: mocks.download } }))

const prescription = '/app-api/prescriptions/5/attachments/8/download'
const event = '/app-api/help-orders/2/events/3/attachments/7/download'
const legacy = '/app-api/help-orders/2/events/3/legacy-attachment/download'

afterEach(() => {
  vi.unstubAllGlobals()
  vi.clearAllMocks()
})

describe('authorized attachment previews', () => {
  it('accepts only the three patient download routes and the binding query', () => {
    for (const path of [prescription, event, legacy, `${legacy}?bindingId=9`]) {
      expect(isPatientAttachmentPath(path)).toBe(true)
    }
    for (const path of [
      `https://files.invalid${prescription}`, `/${prescription}`, `${legacy}?careBindingId=9`,
      `${legacy}?bindingId=9&next=external`, `${event}\n`, '/app-api/files/7/download'
    ]) {
      expect(isPatientAttachmentPath(path)).toBe(false)
    }
  })

  it('releases the preview and ignores pending data when the care context changes', async () => {
    vi.stubGlobal('URL', { createObjectURL: mocks.createObjectURL, revokeObjectURL: mocks.revokeObjectURL })
    mocks.createObjectURL.mockReturnValue('blob:test-preview')
    const image = new Blob(['test'], { type: 'image/png' })
    mocks.download.mockResolvedValueOnce(image)
    let resolveLate!: (blob: Blob) => void
    mocks.download.mockReturnValueOnce(new Promise(resolve => { resolveLate = resolve }))
    const system = effectScope()
    const attachments = ref([{ downloadUrl: prescription }, { downloadUrl: event }])
    const media = system.run(() => useAttachmentMedia(() => attachments.value))!
    try {
      await new Promise(resolve => setTimeout(resolve, 0))
      expect(media.get(prescription)?.url).toBe('blob:test-preview')
      const pendingRequest = mocks.download.mock.calls[1][1] as AbortSignal
      careState.epoch++
      attachments.value = []
      expect(pendingRequest.aborted).toBe(true)
      expect(mocks.revokeObjectURL).toHaveBeenCalledWith('blob:test-preview')
      resolveLate(image)
      await new Promise(resolve => setTimeout(resolve, 0))
      expect(media.size).toBe(0)
      expect(mocks.createObjectURL).toHaveBeenCalledTimes(1)
    } finally {
      system.stop()
    }
  })
})
