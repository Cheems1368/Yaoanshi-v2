import { isNativeMedicalCache, secureMedicalCache } from '@/app/secureMedicalCache'

// Web reminders remain in memory. Android keeps each binding in its own encrypted slot.
export const reminderStorage = {
  async get({ key }: { key: string }) {
    return isNativeMedicalCache() ? secureMedicalCache.read({ reminderKey: key }) : { value: null }
  },
  async set({ key, value }: { key: string; value: string }) {
    if (isNativeMedicalCache()) await secureMedicalCache.write({ reminderKey: key, value })
  },
  async remove({ key }: { key: string }) {
    if (isNativeMedicalCache()) await secureMedicalCache.clear({ reminderKey: key })
  }
}
