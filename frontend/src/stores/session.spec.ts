import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useSessionStore } from './session'
import { authApi } from '@/api/blog'
import {
  AUTH_TOKEN_STORAGE_KEY,
  clearAuthToken,
  getAuthToken,
  SESSION_EXPIRED_EVENT,
  setAuthToken,
  type SessionExpiredDetail,
} from '@/api/http'
import { AppError, type User } from '@/api/types'

vi.mock('@/api/blog', () => ({
  authApi: {
    session: vi.fn(),
    login: vi.fn(),
    logout: vi.fn(),
  },
}))

const sampleUser: User = {
  id: 7,
  username: 'writer',
  nickname: '作者',
  email: 'writer@example.com',
  role: 0,
  status: 1,
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

describe('session store (JWT + 10.10 修复)', () => {
  beforeEach(() => {
    window.localStorage.clear()
    clearAuthToken()
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  afterEach(() => {
    window.localStorage.clear()
    clearAuthToken()
    vi.restoreAllMocks()
  })

  it('后端返回访客状态时保持未登录，并清理本地失效旧令牌', async () => {
    setAuthToken('stale-token-001')
    vi.mocked(authApi.session).mockResolvedValue({
      authenticated: false,
      user: null,
    })

    const session = useSessionStore()
    await session.bootstrap()

    expect(session.user).toBeNull()
    expect(session.authenticated).toBe(false)
    expect(session.initialized).toBe(true)
    expect(getAuthToken()).toBe('')
  })

  it('10.10：首次 bootstrap 失败不锁死 initialized，网络恢复后可自动重试并恢复登录态', async () => {
    setAuthToken('valid-token-503')
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.mocked(authApi.session)
      .mockRejectedValueOnce(
        new AppError('账号状态暂时无法核验', 'AUTH_CHECK_UNAVAILABLE', undefined, 503),
      )
      .mockResolvedValueOnce({ authenticated: true, user: sampleUser })

    const session = useSessionStore()
    await session.bootstrap()

    expect(session.initialized).toBe(false)
    expect(session.authenticated).toBe(false)
    expect(session.bootstrapError).toBe('账号状态暂时无法核验')
    // 503 属于服务瞬时不可用，保留本地令牌以便下次重试恢复。
    expect(getAuthToken()).toBe('valid-token-503')

    await session.bootstrap()

    expect(authApi.session).toHaveBeenCalledTimes(2)
    expect(session.initialized).toBe(true)
    expect(session.authenticated).toBe(true)
    expect(session.user).toEqual(sampleUser)
    expect(errorSpy).toHaveBeenCalledTimes(1)
  })

  it('10.10：会话过期 401 后清理旧令牌并无需刷新页面即可直接重新登录', async () => {
    vi.mocked(authApi.login)
      .mockResolvedValueOnce({ token: 'jwt-1', expiresIn: 7200, user: sampleUser })
      .mockResolvedValueOnce({ token: 'jwt-2', expiresIn: 7200, user: sampleUser })

    const session = useSessionStore()
    await session.login('writer', 'secret123')
    expect(session.authenticated).toBe(true)
    expect(getAuthToken()).toBe('jwt-1')

    window.dispatchEvent(
      new CustomEvent<SessionExpiredDetail>(SESSION_EXPIRED_EVENT, {
        detail: {
          code: 'TOKEN_EXPIRED',
          message: '访问令牌已过期，请重新登录',
          expiredToken: 'jwt-1',
        },
      }),
    )

    expect(session.authenticated).toBe(false)
    expect(session.user).toBeNull()
    expect(getAuthToken()).toBe('')
    expect(session.sessionMessage).toBe('访问令牌已过期，请重新登录')

    // 无刷新直接重登，无需重新调用 session 或 CSRF。
    await session.login('writer', 'secret123')

    expect(authApi.session).not.toHaveBeenCalled()
    expect(session.authenticated).toBe(true)
    expect(session.sessionMessage).toBe('')
    expect(getAuthToken()).toBe('jwt-2')
  })

  it('10.10：迟到的旧令牌 401 事件与旧 bootstrap 响应不会覆盖新登录态', async () => {
    const slowBootstrap = deferred<{ authenticated: boolean; user: User | null }>()
    vi.mocked(authApi.session).mockReturnValueOnce(slowBootstrap.promise)
    vi.mocked(authApi.login).mockResolvedValueOnce({
      token: 'jwt-fresh',
      expiresIn: 7200,
      user: sampleUser,
    })

    const session = useSessionStore()
    const pendingBootstrap = session.bootstrap()
    await session.login('writer', 'secret123')

    slowBootstrap.resolve({ authenticated: false, user: null })
    await pendingBootstrap

    expect(session.authenticated).toBe(true)
    expect(getAuthToken()).toBe('jwt-fresh')

    // 旧令牌的迟到 401 不得抹掉 jwt-fresh。
    window.dispatchEvent(
      new CustomEvent<SessionExpiredDetail>(SESSION_EXPIRED_EVENT, {
        detail: { expiredToken: 'jwt-old' },
      }),
    )

    expect(session.authenticated).toBe(true)
    expect(getAuthToken()).toBe('jwt-fresh')
  })

  it('10.10：多标签页 storage 事件清理或轮换令牌时同步会话状态', async () => {
    vi.mocked(authApi.login).mockResolvedValueOnce({
      token: 'jwt-tab-1',
      expiresIn: 7200,
      user: sampleUser,
    })
    const otherUser: User = { ...sampleUser, id: 8, username: 'admin', role: 1 }
    vi.mocked(authApi.session).mockResolvedValueOnce({ authenticated: true, user: otherUser })

    const session = useSessionStore()
    await session.login('writer', 'secret123')

    window.dispatchEvent(
      new StorageEvent('storage', {
        key: AUTH_TOKEN_STORAGE_KEY,
        oldValue: 'jwt-tab-1',
        newValue: null,
      }),
    )
    expect(session.authenticated).toBe(false)
    expect(session.sessionMessage).toBe('登录状态已变更，请重新登录')

    setAuthToken('jwt-tab-2')
    window.dispatchEvent(
      new StorageEvent('storage', {
        key: AUTH_TOKEN_STORAGE_KEY,
        oldValue: null,
        newValue: 'jwt-tab-2',
      }),
    )
    await vi.waitFor(() => {
      expect(session.user?.id).toBe(8)
    })
    expect(session.isAdmin).toBe(true)
  })

  it('logout 即使后端返回 401 也会彻底清理本地 JWT 与用户状态', async () => {
    setAuthToken('jwt-logout')
    vi.mocked(authApi.logout).mockRejectedValueOnce(
      new AppError('已过期', 'AUTH_REQUIRED', undefined, 401),
    )

    const session = useSessionStore()
    session.setUser(sampleUser)
    await session.logout()

    expect(authApi.logout).toHaveBeenCalledTimes(1)
    expect(session.authenticated).toBe(false)
    expect(getAuthToken()).toBe('')
    expect(session.initialized).toBe(true)
  })
})
