import { Capacitor, registerPlugin } from '@capacitor/core'

export const isNative = Capacitor.isNativePlatform()
export const pharmacistNative = registerPlugin('PharmacistNative')

export function nativeRequest(config) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(config.params || {})) {
    if (value !== undefined && value !== null) params.set(key, String(value))
  }
  const query = params.toString()
  return pharmacistNative.request({
    path: config.url + (query ? `?${query}` : ''),
    method: (config.method || 'get').toUpperCase(),
    body: config.data || null,
    responseType: config.responseType
  })
}
