import axios, { type AxiosInstance, type AxiosRequestConfig } from 'axios'
import { patientSession } from '@/app/session'
import { nativePatientAdapter, usesNativePatientSession } from '@/utils/patientNative'

export interface ApiResponse<T = unknown> {
  code: number
  msg: string
  data: T
}

type PatientRequestConfig = AxiosRequestConfig & {
  authGeneration?: number
  careGeneration?: number
  _retry?: boolean
}

function requestConfig(config?: AxiosRequestConfig): PatientRequestConfig {
  return {
    ...config,
    authGeneration: patientSession.getSessionGeneration(),
    careGeneration: patientSession.getCareGeneration()
  }
}

function assertCurrent(config?: PatientRequestConfig) {
  if (config && (config.authGeneration !== patientSession.getSessionGeneration()
      || (config.careGeneration !== patientSession.getCareGeneration()
        && !String(config.url).startsWith('/app-api/auth/session/')))) {
    throw new Error('账号或照护关系已变化，请重试')
  }
}

class HttpService {
  private readonly instance: AxiosInstance
  private refreshRequest: { generation: number; result: Promise<string | null> } | null = null

  constructor() {
    const apiBaseUrl = typeof __API_BASE_URL__ === 'string' ? __API_BASE_URL__ : 'http://127.0.0.1:8080'

    this.instance = axios.create({
      ...(usesNativePatientSession() ? { adapter: nativePatientAdapter } : {}),
      baseURL: import.meta.env.DEV ? '' : apiBaseUrl,
      timeout: 10000,
      withCredentials: true,
      headers: {
        'Content-Type': 'application/json'
      }
    })

    this.instance.interceptors.request.use(async (config) => {
      assertCurrent(config)
      const requestUrl = String(config.url ?? '')
      let token = patientSession.getAccessToken()
      config.headers = config.headers ?? {}

      if (!token && patientSession.getAuthStatus() !== 'anonymous' && !this.shouldSkipRefresh(requestUrl)) {
        token = await this.refreshAccessToken()
        assertCurrent(config)
      }

      if (token) {
        config.headers.Authorization = `Bearer ${token}`
      }
      config.headers['tenant-id'] = '1'
      return config
    })

    this.instance.interceptors.response.use(
      (async (response: any) => {
        assertCurrent(response.config)
        if (response.data instanceof Blob && !response.data.type.includes('json')) return response.data
        const payload = response.data instanceof Blob
          ? await response.data.text().then((value: string) => JSON.parse(value)).catch(() => null)
          : response.data
        assertCurrent(response.config)
        if (payload?.code === 200 || payload?.code === 0) {
          return payload
        }
        if (payload?.code === 409 && payload.msg === 'DDI_CONFIRMATION_REQUIRED') {
          return Promise.reject(Object.assign(new Error(payload.msg), { confirmation: payload.data }))
        }
        if (payload?.code === 401) {
          return this.retryWithRefresh(response.config, payload.msg || 'Login expired')
        }
        if (payload?.msg === 'PATIENT_ACCESS_REVOKED') window.dispatchEvent(new Event('care-access-revoked'))
        return Promise.reject(new Error(payload?.msg || 'Request failed'))
      }) as any,
      async (error) => {
        assertCurrent(error.config)
        const data = error.response?.data instanceof Blob
          ? await error.response.data.text().then((value: string) => JSON.parse(value)).catch(() => null)
          : error.response?.data
        assertCurrent(error.config)
        if (data?.msg === 'PATIENT_ACCESS_REVOKED') window.dispatchEvent(new Event('care-access-revoked'))
        if (error.response?.status === 401) {
          return this.retryWithRefresh(error.config, 'Login expired')
        }
        if (error.response?.status === 403) {
          return Promise.reject(new Error(data?.msg || 'No permission'))
        }
        if (error.response?.status === 404) {
          return Promise.reject(new Error('Resource not found'))
        }
        if (error.response?.status >= 500) {
          return Promise.reject(new Error('Server error'))
        }
        if (data) {
          const businessError = new Error(data.msg || data.message || 'Request failed') as any
          businessError.code = data.code
          return Promise.reject(businessError)
        }
        if (error.request) {
          return Promise.reject(new Error('Network error'))
        }
        return Promise.reject(error)
      }
    )
  }

  setToken(token: string) {
    patientSession.setAccessToken(token)
  }

  getToken() {
    return patientSession.getAccessToken()
  }

  clearToken() {
    patientSession.clearAuthState()
    patientSession.clearGateState()
  }

  async restoreSession() {
    if (patientSession.getAccessToken()) {
      return true
    }
    if (patientSession.getAuthStatus() === 'anonymous') {
      return false
    }
    return Boolean(await this.refreshAccessToken())
  }

  async renewSession() {
    const token = await this.refreshAccessToken()
    if (!token) throw new Error('会话已过期，请重新登录')
    return token
  }

  private shouldSkipRefresh(requestUrl: string) {
    return requestUrl.includes('/app-api/auth/login')
      || requestUrl.includes('/app-api/auth/send-otp')
      || requestUrl.includes('/app-api/auth/refresh-token')
      || requestUrl.includes('/app-api/auth/session/')
  }

  private async retryWithRefresh(
    config?: PatientRequestConfig,
    fallbackMessage = 'Login expired'
  ) {
    const requestUrl = String(config?.url ?? '')

    if (!config || config._retry || this.shouldSkipRefresh(requestUrl)) {
      this.clearToken()
      this.redirectToLogin()
      return Promise.reject(new Error(fallbackMessage))
    }

    const nextAccessToken = await this.refreshAccessToken()
    if (!nextAccessToken) {
      if (patientSession.getAuthStatus() !== 'anonymous') assertCurrent(config)
      this.redirectToLogin()
      return Promise.reject(new Error(fallbackMessage))
    }

    assertCurrent(config)
    config._retry = true
    config.headers = {
      ...(config.headers ?? {}),
      Authorization: `Bearer ${nextAccessToken}`
    }

    return this.instance.request(config)
  }

  private async refreshAccessToken(): Promise<string | null> {
    const generation = patientSession.getSessionGeneration()
    if (this.refreshRequest?.generation !== generation) {
      const baseURL = this.instance.defaults.baseURL ?? ''
      const result: Promise<string | null> = axios
        .post<ApiResponse<{ accessToken: string; expiresIn: number; refreshExpiresIn: number; deviceId: string }>>(
          `${baseURL}/app-api/auth/session/refresh`,
          {},
          {
            timeout: 10000,
            withCredentials: true,
            ...(usesNativePatientSession() ? { adapter: nativePatientAdapter } : {}),
            headers: {
              'Content-Type': 'application/json',
              'tenant-id': '1',
              'X-Auth-Refresh': '1'
            }
          }
        )
        .then((response) => {
          const payload = response.data
          if (payload.code !== 200 && payload.code !== 0) {
            throw new Error(payload.msg || 'Refresh token invalid')
          }

          if (generation !== patientSession.getSessionGeneration()) return null
          patientSession.setAccessToken(payload.data.accessToken)
          return payload.data.accessToken
        })
        .catch(() => {
          if (generation === patientSession.getSessionGeneration()) patientSession.markAnonymous()
          return null
        })
        .finally(() => {
          if (this.refreshRequest?.result === result) this.refreshRequest = null
        })
      this.refreshRequest = { generation, result }
    }

    return this.refreshRequest.result
  }

  private redirectToLogin() {
    if (typeof window !== 'undefined' && window.location.pathname !== '/login') {
      window.location.href = '/login'
    }
  }

  get<T = unknown>(url: string, params?: Record<string, unknown>, config?: AxiosRequestConfig) {
    return this.instance.get<never, ApiResponse<T>>(url, requestConfig({ params, ...config }))
  }

  post<T = unknown>(url: string, data?: unknown, config?: AxiosRequestConfig) {
    return this.instance.post<never, ApiResponse<T>>(url, data, requestConfig(config))
  }

  put<T = unknown>(url: string, data?: unknown, config?: AxiosRequestConfig) {
    return this.instance.put<never, ApiResponse<T>>(url, data, requestConfig(config))
  }

  delete<T = unknown>(url: string, config?: AxiosRequestConfig) {
    return this.instance.delete<never, ApiResponse<T>>(url, requestConfig(config))
  }

  download(url: string, signal: AbortSignal) {
    return this.instance.get<never, Blob>(url, requestConfig({
      ...(usesNativePatientSession() ? {} : { adapter: 'fetch', fetchOptions: { redirect: 'error', cache: 'no-store' } }),
      responseType: 'blob',
      signal
    }))
  }

  upload<T = unknown>(url: string, file: File, onProgress?: (progress: number) => void) {
    const formData = new FormData()
    formData.append('file', file)

    return this.instance.post<never, ApiResponse<T>>(url, formData, requestConfig({
      headers: {
        'Content-Type': 'multipart/form-data'
      },
      onUploadProgress: (progressEvent) => {
        if (onProgress && progressEvent.total) {
          onProgress(Math.round((progressEvent.loaded * 100) / progressEvent.total))
        }
      }
    }))
  }
}

export const httpService = new HttpService()
