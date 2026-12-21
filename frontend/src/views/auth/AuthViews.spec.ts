import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authApi } from '@/api/blog'
import { clearAuthToken, SESSION_EXPIRED_EVENT, type SessionExpiredDetail } from '@/api/http'
import type { User } from '@/api/types'
import { useSessionStore } from '@/stores/session'
import LoginView from './LoginView.vue'
import RegisterView from './RegisterView.vue'

vi.mock('@/api/blog', () => ({
  authApi: {
    session: vi.fn(),
    login: vi.fn(),
    logout: vi.fn(),
    register: vi.fn(),
    checkUsername: vi.fn(),
  },
}))

const adminUser: User = {
  id: 1,
  username: 'admin',
  nickname: '管理员',
  email: 'admin@example.com',
  role: 1,
  status: 1,
}

function createAuthRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: { template: '<div />' } },
      { path: '/login', name: 'login', component: { template: '<div />' } },
      { path: '/register', name: 'register', component: { template: '<div />' } },
      { path: '/admin', name: 'admin', component: { template: '<div />' } },
      { path: '/admin/articles', name: 'admin-articles', component: { template: '<div />' } },
    ],
  })
}

describe('LoginView & RegisterView 实时校验与过期重登', () => {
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

  it('LoginView 展示 401 过期提示、支持实时必填校验并无刷新重登回跳目标页', async () => {
    const router = createAuthRouter()
    await router.push('/login?redirect=/admin/articles')
    await router.isReady()

    useSessionStore()
    window.dispatchEvent(
      new CustomEvent<SessionExpiredDetail>(SESSION_EXPIRED_EVENT, {
        detail: { message: '登录状态已过期，请重新登录' },
      }),
    )
    vi.mocked(authApi.login).mockResolvedValue({
      token: 'jwt-relogin',
      expiresIn: 7200,
      user: adminUser,
    })

    render(LoginView, { global: { plugins: [router] } })

    expect(screen.getByText('登录状态已过期，请重新登录')).toBeTruthy()

    const usernameInput = screen.getByLabelText('用户名')
    await fireEvent.blur(usernameInput)
    expect(await screen.findByText('请输入用户名')).toBeTruthy()

    await fireEvent.update(usernameInput, 'admin')
    expect(screen.queryByText('请输入用户名')).toBeNull()

    await fireEvent.update(screen.getByLabelText('密码'), 'admin123')
    await fireEvent.click(screen.getByRole('button', { name: /登录/ }))

    await waitFor(() => {
      expect(router.currentRoute.value.fullPath).toBe('/admin/articles')
    })
  })

  it('RegisterView 提供字段实时校验与用户名唯一性失焦预检', async () => {
    const router = createAuthRouter()
    await router.push('/register')
    await router.isReady()

    vi.mocked(authApi.checkUsername).mockResolvedValue({ available: false })

    render(RegisterView, { global: { plugins: [router] } })

    const usernameInput = screen.getByLabelText('用户名')
    await fireEvent.update(usernameInput, 'ab')
    await fireEvent.blur(usernameInput)
    expect(await screen.findByText('用户名长度必须在3-20个字符之间')).toBeTruthy()

    await fireEvent.update(usernameInput, 'existing_user')
    await fireEvent.blur(usernameInput)
    expect(await screen.findByText('该用户名已被占用')).toBeTruthy()
    expect(authApi.checkUsername).toHaveBeenCalledWith('existing_user')

    await fireEvent.update(screen.getByLabelText('密码'), 'secret123')
    await fireEvent.update(screen.getByLabelText('确认密码'), 'different')
    await fireEvent.blur(screen.getByLabelText('确认密码'))
    expect(await screen.findByText('两次输入的密码不一致')).toBeTruthy()
  })
})
