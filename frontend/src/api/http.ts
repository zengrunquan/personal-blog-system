import axios, { type AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { parseContentDispositionFilename, triggerBlobDownload } from '@/utils/download'
import type { ApiResponse } from './types'
import { AppError } from './types'

export const AUTH_TOKEN_STORAGE_KEY = 'blog_access_token'
export const SESSION_EXPIRED_EVENT = 'session-expired'

export interface SessionExpiredDetail {
  code?: string
  message?: string
  expiredToken?: string
}

// 浏览器隐私模式或受限环境禁用 localStorage 时，使用内存兜底维持当前标签页的 JWT 登录态。
let fallbackMemoryToken = ''

export function getAuthToken(): string {
  if (typeof window === 'undefined') return fallbackMemoryToken
  try {
    const stored = window.localStorage.getItem(AUTH_TOKEN_STORAGE_KEY) ?? ''
    fallbackMemoryToken = stored
    return stored
  } catch {
    return fallbackMemoryToken
  }
}

export function setAuthToken(token: string): void {
  const normalized = token.trim()
  fallbackMemoryToken = normalized
  if (typeof window === 'undefined') return
  try {
    if (normalized) {
      window.localStorage.setItem(AUTH_TOKEN_STORAGE_KEY, normalized)
    } else {
      window.localStorage.removeItem(AUTH_TOKEN_STORAGE_KEY)
    }
  } catch {
    // 存储不可用时已写入 fallbackMemoryToken，不阻断正常认证流程。
  }
}

export function clearAuthToken(): void {
  setAuthToken('')
}

const configuredBaseUrl = import.meta.env.VITE_API_BASE_URL?.trim()
const apiBaseUrl = (configuredBaseUrl ? configuredBaseUrl : '/api').replace(/\/$/, '')

export const http = axios.create({
  baseURL: apiBaseUrl,
  timeout: 15_000,
  headers: { Accept: 'application/json' },
})

const PUBLIC_AUTH_PATHS = new Set(['/auth/login', '/auth/register', '/auth/check-username'])

function normalizeRequestPath(url?: string): string {
  if (!url) return ''
  const pathOnly = url.split('?')[0] ?? ''
  return pathOnly.startsWith('/') ? pathOnly : `/${pathOnly}`
}

function readAuthorizationHeader(config?: InternalAxiosRequestConfig): string {
  const headers: unknown = config?.headers
  if (typeof headers !== 'object' || headers === null) return ''
  const maybeGetter = headers as { get?: (name: string) => unknown }
  let raw: unknown
  if (typeof maybeGetter.get === 'function') {
    raw = maybeGetter.get('Authorization')
  } else {
    const record = headers as Record<string, unknown>
    raw = record.Authorization ?? record.authorization
  }
  return typeof raw === 'string' ? raw.trim() : ''
}

function extractBearerToken(config?: InternalAxiosRequestConfig): string {
  const header = readAuthorizationHeader(config)
  if (!header.toLowerCase().startsWith('bearer ')) return ''
  return header.slice(7).trim()
}

function isErrorApiResponse(
  value: unknown,
): value is Extract<ApiResponse<unknown>, { success: false }> {
  if (typeof value !== 'object' || value === null) return false
  const record = value as Record<string, unknown>
  if (record.success !== false) return false
  if (typeof record.error !== 'object' || record.error === null) return false
  const err = record.error as Record<string, unknown>
  return typeof err.code === 'string' && typeof err.message === 'string'
}

async function readBlobAsText(blob: Blob): Promise<string> {
  if (typeof blob.text === 'function') {
    return blob.text()
  }
  if (typeof FileReader !== 'undefined') {
    return new Promise<string>((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => {
        resolve(typeof reader.result === 'string' ? reader.result : '')
      }
      reader.onerror = () => {
        reject(new Error('读取错误响应体失败'))
      }
      reader.readAsText(blob, 'utf-8')
    })
  }
  return ''
}

async function extractErrorPayload(
  data: unknown,
): Promise<Extract<ApiResponse<unknown>, { success: false }> | null> {
  if (isErrorApiResponse(data)) return data
  // 文件下载/报表导出接口使用 responseType: 'blob'，发生 401/403/500 时需将错误 Blob 还原为 JSON。
  if (typeof Blob !== 'undefined' && data instanceof Blob) {
    try {
      const text = await readBlobAsText(data)
      if (!text.trim()) return null
      const parsed: unknown = JSON.parse(text)
      return isErrorApiResponse(parsed) ? parsed : null
    } catch {
      return null
    }
  }
  return null
}

function notifySessionExpired(
  config: InternalAxiosRequestConfig | undefined,
  code?: string,
  message?: string,
): void {
  const requestPath = normalizeRequestPath(config?.url)
  // 登录接口返回 401 INVALID_CREDENTIALS 属于账密错误，不是登录态过期。
  if (requestPath === '/auth/login' || code === 'INVALID_CREDENTIALS') return

  const expiredToken = extractBearerToken(config)
  const currentToken = getAuthToken()
  // 仅当本次失败请求使用的令牌仍是当前最新令牌时才清理，防止并发迟到 401 误伤新登录令牌。
  if (expiredToken && currentToken && expiredToken === currentToken) {
    clearAuthToken()
  }

  // 主动退出时旧令牌若刚好失效，清理本地令牌即可，不弹出过期提示。
  if (requestPath === '/auth/logout') return

  if (typeof window !== 'undefined') {
    const detail: SessionExpiredDetail = {
      code,
      message: message || '登录状态已过期，请重新登录',
      expiredToken: expiredToken || undefined,
    }
    window.dispatchEvent(new CustomEvent<SessionExpiredDetail>(SESSION_EXPIRED_EVENT, { detail }))
  }
}

http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const normalizedPath = normalizeRequestPath(config.url)
  const token = getAuthToken()
  if (token && !PUBLIC_AUTH_PATHS.has(normalizedPath)) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }
  if (import.meta.env.DEV) {
    const method = config.method?.toUpperCase() ?? 'GET'
    console.log(`[DEBUG] ${new Date().toISOString()} [http] ${method} ${config.url ?? ''}`)
  }
  return config
})

http.interceptors.response.use(
  (response) => response,
  async (error: AxiosError) => {
    const status = error.response?.status
    const payload = await extractErrorPayload(error.response?.data)

    if (payload) {
      if (status === 401) {
        notifySessionExpired(error.config, payload.error.code, payload.error.message)
      }
      return Promise.reject(
        new AppError(payload.error.message, payload.error.code, payload.error.fieldErrors, status),
      )
    }

    if (status === 401) {
      notifySessionExpired(error.config, 'AUTH_REQUIRED', '登录状态已过期，请重新登录')
      return Promise.reject(
        new AppError('登录状态已过期，请重新登录', 'AUTH_REQUIRED', undefined, 401),
      )
    }

    const message =
      error.code === 'ECONNABORTED'
        ? '请求超时，请稍后重试'
        : status
          ? '服务器响应异常，请稍后重试'
          : '无法连接服务器，请检查网络'
    return Promise.reject(new AppError(message, error.code ?? 'NETWORK_ERROR', undefined, status))
  },
)

export async function unwrap<T>(request: Promise<{ data: ApiResponse<T> }>): Promise<T> {
  try {
    const response = await request
    if (!response.data.success) {
      throw new AppError(
        response.data.error.message,
        response.data.error.code,
        response.data.error.fieldErrors,
      )
    }
    return response.data.data
  } catch (error) {
    if (import.meta.env.DEV) {
      console.error(`[DEBUG] ${new Date().toISOString()} [unwrap] 请求失败`, error)
    }
    throw error instanceof AppError ? error : new AppError('请求处理失败，请稍后重试')
  }
}

function readContentDisposition(response: AxiosResponse<Blob>): string | undefined {
  const headers: unknown = response.headers
  if (typeof headers !== 'object' || headers === null) return undefined
  const record = headers as Record<string, unknown>
  const value = record['content-disposition'] ?? record['Content-Disposition']
  return typeof value === 'string' ? value : undefined
}

/**
 * 携带 JWT Authorization 头请求受保护的二进制流，解析 Content-Disposition 原文件名并触发下载。
 */
export async function downloadFile(
  url: string,
  fallbackFilename: string,
  params?: Record<string, string | number | undefined>,
): Promise<string> {
  try {
    const response = await http.get<Blob>(url, {
      params,
      responseType: 'blob',
      headers: { Accept: '*/*' },
    })
    const disposition = readContentDisposition(response)
    const filename = parseContentDispositionFilename(disposition, fallbackFilename)
    triggerBlobDownload(response.data, filename)
    return filename
  } catch (error) {
    if (import.meta.env.DEV) {
      console.error(`[DEBUG] ${new Date().toISOString()} [downloadFile] 下载失败`, error)
    }
    throw error instanceof AppError ? error : new AppError('文件下载失败，请稍后重试')
  }
}
