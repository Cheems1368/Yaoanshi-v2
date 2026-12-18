import { patientSession } from '@/app/session'
import { appNotificationService } from '@/modules/patient/api/mvp'

const EVENT_NAME = 'app-notification'

function resolveWebSocketUrl() {
  const configuredBase = typeof __API_BASE_URL__ === 'string' && __API_BASE_URL__
    ? __API_BASE_URL__
    : window.location.origin
  const normalizedBase = configuredBase.replace(/\/$/, '')
  const wsBase = normalizedBase.startsWith('ws')
    ? normalizedBase
    : normalizedBase.replace(/^http/, 'ws')
  return `${wsBase}/ws/app-notifications`
}

export function createAppNotificationClient(getToken: () => string | null, onConnected: () => void) {
  let socket: WebSocket | null = null
  let reconnectTimer: number | null = null
  let manualClose = false
  let connectionVersion = 0
  let pending: number | null = null

  const scheduleReconnect = () => {
    if (manualClose || reconnectTimer !== null) {
      return
    }
    reconnectTimer = window.setTimeout(() => {
      reconnectTimer = null
      void connect()
    }, 3000)
  }

  const disconnect = () => {
    manualClose = true
    connectionVersion++
    pending = null
    if (reconnectTimer !== null) {
      window.clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (socket) {
      socket.close()
      socket = null
    }
  }

  const connect = async () => {
    const token = getToken()
    if (!token) {
      disconnect()
      return
    }
    if (socket && (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING)) {
      return
    }
    if (pending !== null) return

    manualClose = false
    const version = ++connectionVersion
    const generation = patientSession.getSessionGeneration()
    const current = () => version === connectionVersion && generation === patientSession.getSessionGeneration() && !manualClose
    pending = version
    let connected: WebSocket

    try {
      const response = await appNotificationService.createSocketTicket()
      if (!current()) return
      const ticket = response.data?.ticket
      if (!ticket) throw new Error('Missing app notification socket ticket')
      connected = new WebSocket(`${resolveWebSocketUrl()}?ticket=${encodeURIComponent(ticket)}`)
      socket = connected
    } catch {
      if (current()) scheduleReconnect()
      return
    } finally {
      if (pending === version) pending = null
    }

    connected.onopen = () => {
      if (current() && socket === connected) onConnected()
    }
    connected.onmessage = (event) => {
      if (!current() || socket !== connected) return
      try {
        const payload = JSON.parse(event.data)
        window.dispatchEvent(new CustomEvent(EVENT_NAME, { detail: payload }))
      } catch (error) {
        console.error('Failed to parse app notification:', error)
      }
    }

    connected.onerror = () => {
      if (current() && connected.readyState === WebSocket.OPEN) connected.close()
    }

    connected.onclose = () => {
      if (socket !== connected) return
      socket = null
      if (current()) scheduleReconnect()
    }
  }

  return {
    connect,
    disconnect
  }
}

export const APP_NOTIFICATION_EVENT = EVENT_NAME
