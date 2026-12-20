import { Capacitor, registerPlugin } from '@capacitor/core'

interface SecureMedicalCachePlugin {
  read(options?: { reminderKey: string }): Promise<{ value: string }>
  write(options: { value: string; reminderKey?: string }): Promise<void>
  clear(options?: { reminderKey: string }): Promise<void>
}

export const secureMedicalCache = registerPlugin<SecureMedicalCachePlugin>('SecureMedicalCache')

export const isNativeMedicalCache = () => Capacitor.isNativePlatform()
