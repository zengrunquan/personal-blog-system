import { computed, onScopeDispose, ref } from 'vue'
import { defineStore } from 'pinia'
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

// 保持单份全局窗口监听器句柄，避免 Pinia 重建（如测试切换实例）产生重复监听泄漏。
let detachWindowListeners: (() => void) | null = null

export const useSessionStore = defineStore('session', () => {
  const user = ref<User | null>(null)
  const token = ref<string>(getAuthToken())
  const initialized = ref(false)
  const loading = ref(false)
  const sessionMessage = ref('')
  const bootstrapError = ref('')
  let bootstrapPromise: Promise<void> | null = null
  let authGeneration = 0

  const authenticated = computed(() => user.value !== null)
  const isAdmin = computed(() => user.value?.role === 1)

  async function bootstrap(force = false): Promise<void> {
    if (initialized.value && !force) return
    if (bootstrapPromise && !force) return bootstrapPromise

    const myGeneration = ++authGeneration
    const startToken = getAuthToken()
    token.value = startToken
    loading.value = true
    bootstrapError.value = ''

    let currentPromise: Promise<void> | null = null
    currentPromise = (async () => {
      try {
        const data = await authApi.session()
        if (myGeneration !== authGeneration) return

        const nextUser = data.authenticated ? (data.user ?? null) : null
        user.value = nextUser

        // /api/auth/session 对失效/黑名单/已撤权令牌按访客降级返回 authenticated=false，
        // 若本地仍存有同份旧令牌则立即清理，避免后续请求反复携带死令牌。
        if (!nextUser && startToken && getAuthToken() === startToken) {
          clearAuthToken()
          token.value = ''
        } else {
          token.value = getAuthToken()
        }
        initialized.value = true
      } catch (error) {
        if (myGeneration !== authGeneration) return
        user.value = null
        // 修复 10.10：首次或网络抖动导致的 bootstrap 失败绝不锁死 initialized，
        // 保留已存储令牌（如 503 AUTH_CHECK_UNAVAILABLE）并允许后续导航或登录重试恢复。
        initialized.value = false
        bootstrapError.value = error instanceof AppError ? error.message : '会话初始化失败'
        console.error(`[DEBUG] ${new Date().toISOString()} [session.bootstrap] 初始化失败`, error)
      } finally {
        if (myGeneration === authGeneration) {
          loading.value = false
        }
        if (bootstrapPromise === currentPromise) {
          bootstrapPromise = null
        }
      }
    })()

    bootstrapPromise = currentPromise
    return currentPromise
  }

  async function login(username: string, password: string): Promise<User> {
    // JWT 登录无须依赖前置 bootstrap 或 CSRF 令牌，确保会话过期/首屏失败后无需刷新即可直接重登。
    const loginGeneration = ++authGeneration
    bootstrapPromise = null
    try {
      const data = await authApi.login({ username, password })
      if (loginGeneration !== authGeneration) return data.user
      setAuthToken(data.token)
      token.value = data.token
      user.value = data.user
      initialized.value = true
      sessionMessage.value = ''
      bootstrapError.value = ''
      return data.user
    } catch (error) {
      console.error(`[DEBUG] ${new Date().toISOString()} [session.login] 登录失败`, error)
      throw error
    }
  }

  async function logout(): Promise<void> {
    authGeneration += 1
    bootstrapPromise = null
    const currentToken = getAuthToken()
    try {
      if (currentToken) {
        await authApi.logout()
      }
    } catch (error) {
      if (!(error instanceof AppError && error.status === 401)) {
        console.error(`[DEBUG] ${new Date().toISOString()} [session.logout] 注销请求异常`, error)
      }
    } finally {
      clearAuthToken()
      token.value = ''
      user.value = null
      sessionMessage.value = ''
      bootstrapError.value = ''
      initialized.value = true
    }
  }

  function setUser(next: User): void {
    user.value = next
  }

  function handleSessionExpired(event: Event): void {
    const detail = (event as CustomEvent<SessionExpiredDetail | undefined>).detail
    const currentToken = getAuthToken()
    // 迟到的旧令牌 401 事件不能覆盖新登录建立的有效会话。
    if (detail?.expiredToken && currentToken && detail.expiredToken !== currentToken) {
      return
    }
    authGeneration += 1
    bootstrapPromise = null
    clearAuthToken()
    token.value = ''
    user.value = null
    initialized.value = false
    sessionMessage.value = detail?.message || '登录状态已过期，请重新登录'
  }

  function handleStorageSync(event: StorageEvent): void {
    if (event.key !== AUTH_TOKEN_STORAGE_KEY) return
    const nextToken = event.newValue?.trim() ?? ''
    if (!nextToken) {
      authGeneration += 1
      bootstrapPromise = null
      token.value = ''
      user.value = null
      initialized.value = false
      sessionMessage.value = '登录状态已变更，请重新登录'
      return
    }
    if (nextToken !== token.value) {
      token.value = nextToken
      initialized.value = false
      sessionMessage.value = ''
      void bootstrap(true)
    }
  }

  if (typeof window !== 'undefined') {
    detachWindowListeners?.()
    window.addEventListener(SESSION_EXPIRED_EVENT, handleSessionExpired)
    window.addEventListener('storage', handleStorageSync)
    const detach = () => {
      window.removeEventListener(SESSION_EXPIRED_EVENT, handleSessionExpired)
      window.removeEventListener('storage', handleStorageSync)
    }
    detachWindowListeners = detach
    onScopeDispose(() => {
      detach()
      if (detachWindowListeners === detach) {
        detachWindowListeners = null
      }
    })
  }

  return {
    user,
    token,
    initialized,
    loading,
    sessionMessage,
    bootstrapError,
    authenticated,
    isAdmin,
    bootstrap,
    login,
    logout,
    setUser,
  }
})
