import {
  AxiosError,
  type AxiosAdapter,
  type AxiosResponse,
  type InternalAxiosRequestConfig,
} from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  clearAuthToken,
  downloadFile,
  getAuthToken,
  http,
  SESSION_EXPIRED_EVENT,
  setAuthToken,
  unwrap,
  type SessionExpiredDetail,
} from './http'
import { AppError, type ApiResponse } from './types'
import { extractManagedAttachmentFileName, parseContentDispositionFilename } from '@/utils/download'

function makeResponse<T>(
  config: InternalAxiosRequestConfig,
  data: T,
  status = 200,
  headers: Record<string, string> = {},
): AxiosResponse<T> {
  return {
    data,
    status,
    statusText: String(status),
    headers,
    config,
  }
}

function makeAxiosError(
  config: InternalAxiosRequestConfig,
  data: unknown,
  status: number,
): AxiosError {
  return new AxiosError(
    `Request failed with status code ${status}`,
    AxiosError.ERR_BAD_REQUEST,
    config,
    undefined,
    makeResponse(config, data, status),
  )
}

describe('unwrap', () => {
  it('返回成功响应中的 data', async () => {
    const payload: ApiResponse<{ id: number }> = { success: true, data: { id: 7 } }
    const request = Promise.resolve({ data: payload })
    await expect(unwrap(request)).resolves.toEqual({ id: 7 })
  })

  it('保留后端业务错误码与字段错误，并记录错误上下文', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {
      // 此用例主动触发业务错误，捕获预期日志并在下方验证，避免堆栈干扰测试输出。
    })

    try {
      const payload: ApiResponse<never> = {
        success: false,
        error: {
          code: 'VALIDATION_ERROR',
          message: '参数校验失败',
          fieldErrors: { title: '标题不能为空' },
        },
      }
      const request = Promise.resolve({ data: payload })
      const result = unwrap(request)

      await expect(result).rejects.toBeInstanceOf(AppError)
      await expect(result).rejects.toMatchObject({
        code: 'VALIDATION_ERROR',
        message: '参数校验失败',
        fieldErrors: { title: '标题不能为空' },
      } satisfies Partial<AppError>)

      expect(errorSpy).toHaveBeenCalledTimes(1)
      expect(errorSpy).toHaveBeenCalledWith(
        expect.stringMatching(
          /^\[DEBUG\] \d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z \[unwrap\] 请求失败$/,
        ),
        expect.any(AppError),
      )

      const loggedError = errorSpy.mock.calls[0]?.[1] as unknown
      await expect(result).rejects.toBe(loggedError)
    } finally {
      errorSpy.mockRestore()
    }
  })
})

describe('http JWT 拦截器与 Blob 下载', () => {
  const originalAdapter = http.defaults.adapter

  beforeEach(() => {
    window.localStorage.clear()
    clearAuthToken()
    vi.spyOn(console, 'log').mockImplementation(() => {})
  })

  afterEach(() => {
    http.defaults.adapter = originalAdapter
    window.localStorage.clear()
    clearAuthToken()
    vi.restoreAllMocks()
  })

  it('使用根路径 /api 且为受保护请求自动注入 Authorization Bearer，不再注入 CSRF 头', async () => {
    expect(http.defaults.baseURL).toBe('/api')
    expect(http.defaults.withCredentials).toBeUndefined()

    setAuthToken('jwt-token-abc')
    const capturedAuthHeaders: Array<string | undefined> = []
    const capturedCsrfHeaders: Array<unknown> = []

    const adapter: AxiosAdapter = (config) => {
      capturedAuthHeaders.push(config.headers.get('Authorization') as string | undefined)
      capturedCsrfHeaders.push(config.headers.get('X-CSRF-Token'))
      return Promise.resolve(makeResponse(config, { success: true, data: { ok: true } }))
    }
    http.defaults.adapter = adapter

    await http.get('/me')
    await http.post('/auth/login', { username: 'u', password: 'p' })

    expect(capturedAuthHeaders).toEqual(['Bearer jwt-token-abc', undefined])
    expect(capturedCsrfHeaders).toEqual([undefined, undefined])
  })

  it('受保护接口返回 401 时清理匹配的旧令牌并派发 session-expired；登录 401 不派发', async () => {
    setAuthToken('expired-jwt')
    const expiredEvents: Array<SessionExpiredDetail | undefined> = []
    const listener = (event: Event) => {
      expiredEvents.push((event as CustomEvent<SessionExpiredDetail | undefined>).detail)
    }
    window.addEventListener(SESSION_EXPIRED_EVENT, listener)

    try {
      const adapter: AxiosAdapter = (config) => {
        if (config.url === '/auth/login') {
          return Promise.reject(
            makeAxiosError(
              config,
              {
                success: false,
                error: { code: 'INVALID_CREDENTIALS', message: '用户名或密码错误' },
              },
              401,
            ),
          )
        }
        return Promise.reject(
          makeAxiosError(
            config,
            {
              success: false,
              error: { code: 'TOKEN_EXPIRED', message: '访问令牌已过期，请重新登录' },
            },
            401,
          ),
        )
      }
      http.defaults.adapter = adapter

      await expect(
        http.post('/auth/login', { username: 'a', password: 'b' }),
      ).rejects.toMatchObject({
        code: 'INVALID_CREDENTIALS',
        status: 401,
      })
      expect(getAuthToken()).toBe('expired-jwt')
      expect(expiredEvents).toHaveLength(0)

      await expect(http.get('/me')).rejects.toMatchObject({
        code: 'TOKEN_EXPIRED',
        status: 401,
      })
      expect(getAuthToken()).toBe('')
      expect(expiredEvents).toHaveLength(1)
      expect(expiredEvents[0]).toMatchObject({
        code: 'TOKEN_EXPIRED',
        expiredToken: 'expired-jwt',
      })
    } finally {
      window.removeEventListener(SESSION_EXPIRED_EVENT, listener)
    }
  })

  it('503 AUTH_CHECK_UNAVAILABLE 不清理本地 JWT 令牌', async () => {
    setAuthToken('valid-jwt-503')
    http.defaults.adapter = (config) =>
      Promise.reject(
        makeAxiosError(
          config,
          {
            success: false,
            error: { code: 'AUTH_CHECK_UNAVAILABLE', message: '账号状态暂时无法核验' },
          },
          503,
        ),
      )

    await expect(http.get('/me')).rejects.toMatchObject({
      code: 'AUTH_CHECK_UNAVAILABLE',
      status: 503,
    })
    expect(getAuthToken()).toBe('valid-jwt-503')
  })

  it('downloadFile 携带 Bearer 令牌下载 Blob 并解析 RFC 5987 中文文件名', async () => {
    setAuthToken('download-jwt')
    const createObjectURL = vi.fn(() => 'blob:mock-url')
    const revokeObjectURL = vi.fn()
    vi.stubGlobal('URL', { ...window.URL, createObjectURL, revokeObjectURL })
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    let capturedAuth: unknown
    let capturedResponseType: unknown
    http.defaults.adapter = (config) => {
      capturedAuth = config.headers.get('Authorization')
      capturedResponseType = config.responseType
      return Promise.resolve(
        makeResponse(config, new Blob(['hello'], { type: 'application/pdf' }), 200, {
          'content-disposition':
            'attachment; filename="____.pdf"; filename*=UTF-8\'\'%E9%9C%80%E6%B1%82%E6%96%87%E6%A1%A3.pdf',
        }),
      )
    }

    try {
      const savedName = await downloadFile('/files/u1.pdf/download', 'fallback.pdf')
      expect(capturedAuth).toBe('Bearer download-jwt')
      expect(capturedResponseType).toBe('blob')
      expect(savedName).toBe('需求文档.pdf')
      expect(createObjectURL).toHaveBeenCalledTimes(1)
      expect(clickSpy).toHaveBeenCalledTimes(1)
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('downloadFile 在后端返回 Blob 包装的 401/500 JSON 错误时正确解析 AppError', async () => {
    setAuthToken('stale-download-jwt')
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    http.defaults.adapter = (config) => {
      const jsonBlob = new Blob(
        [JSON.stringify({ success: false, error: { code: 'AUTH_REQUIRED', message: '请先登录' } })],
        { type: 'application/json' },
      )
      return Promise.reject(makeAxiosError(config, jsonBlob, 401))
    }

    try {
      await expect(downloadFile('/admin/articles/export', 'articles.csv')).rejects.toMatchObject({
        code: 'AUTH_REQUIRED',
        message: '请先登录',
        status: 401,
      })
      expect(getAuthToken()).toBe('')
      expect(errorSpy).toHaveBeenCalledTimes(1)
    } finally {
      errorSpy.mockRestore()
    }
  })
})

describe('download 工具函数', () => {
  it('优先解析 UTF-8 filename* 并安全过滤路径分隔符', () => {
    expect(
      parseContentDispositionFilename(
        'attachment; filename="fallback.xlsx"; filename*=UTF-8\'\'%E6%96%87%E7%AB%A0%E6%8A%A5%E8%A1%A8.xlsx',
      ),
    ).toBe('文章报表.xlsx')
    expect(parseContentDispositionFilename('attachment; filename="../evil/articles.csv"')).toBe(
      'articles.csv',
    )
    expect(parseContentDispositionFilename(undefined, 'default.csv')).toBe('default.csv')
  })

  it('正确识别站内受管附件与历史上下文附件链接并忽略外链', () => {
    expect(extractManagedAttachmentFileName('/api/files/abc-123.pdf/download')).toBe('abc-123.pdf')
    expect(
      extractManagedAttachmentFileName(
        '/personal_blog_system_war_exploded/api/files/legacy.docx/download?v=1',
      ),
    ).toBe('legacy.docx')
    expect(
      extractManagedAttachmentFileName('https://other.example.com/api/files/a.pdf/download'),
    ).toBeNull()
    expect(extractManagedAttachmentFileName('/articles/12')).toBeNull()
  })
})
