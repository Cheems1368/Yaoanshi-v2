import { Capacitor, registerPlugin, type PluginListenerHandle } from '@capacitor/core'
import type { AxiosAdapter } from 'axios'

interface PatientCarePlugin {
  request(input: { method: string; path: string; body?: Record<string, unknown>; responseType?: 'blob' }): Promise<unknown>
  configure(input: { enabled: boolean; sound: boolean; vibration: boolean }): Promise<void>
  pendingRoute(): Promise<{ route?: string }>
  addListener(event: string, listener: (event: Record<string, unknown>) => void): Promise<PluginListenerHandle>
}
export const patientNative = registerPlugin<PatientCarePlugin>('PatientCare')
export const usesNativePatientSession = () => Capacitor.getPlatform() === 'android' && Capacitor.isPluginAvailable('PatientCare')

export const nativePatientAdapter: AxiosAdapter = async config => {
  const url = new URL(config.url || '/', 'http://127.0.0.1:3001')
  for (const [key, value] of Object.entries(config.params || {})) {
    if (value !== undefined && value !== null) url.searchParams.set(key, String(value))
  }
  const body = typeof config.data === 'string' ? JSON.parse(config.data) : config.data
  const download = config.responseType === 'blob'
  const result = await patientNative.request({
    method: (config.method || 'GET').toUpperCase(),
    path: url.pathname + url.search,
    body,
    responseType: download ? 'blob' : undefined
  })
  if (config.signal?.aborted) throw new DOMException('Request aborted', 'AbortError')

  let data = result
  if (download) {
    const payload = result as { code?: number; data?: { base64?: string; contentType?: string } }
    if (payload.code === 200 && typeof payload.data?.base64 === 'string') {
      const bytes = Uint8Array.from(atob(payload.data.base64), char => char.charCodeAt(0))
      data = new Blob([bytes], { type: payload.data.contentType })
    }
  }
  return { data, status: 200, statusText: 'OK', headers: {}, config }
}
