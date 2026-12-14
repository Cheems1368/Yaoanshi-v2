import type { CapacitorConfig } from '@capacitor/cli'

const config: CapacitorConfig = {
  appId: 'com.yaoanshi.patient',
  appName: '药按时',
  webDir: 'dist',
  loggingBehavior: 'none',
  server: {
    hostname: '127.0.0.1',
    androidScheme: 'http'
  },
  plugins: {
    CapacitorCookies: {
      enabled: true
    }
  }
}

export default config
