import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { adminApi } from '@/api/blog'
import { AppError, type PageResult, type User } from '@/api/types'
import { useSessionStore } from '@/stores/session'
import UsersView from './UsersView.vue'

vi.mock('@/api/blog', () => ({
  adminApi: {
    users: vi.fn(),
    setUserStatus: vi.fn(),
    deleteUser: vi.fn(),
  },
}))

function makeUser(id: number): User {
  return {
    id,
    username: `user_${id}`,
    nickname: `用户 ${id}`,
    email: `user_${id}@example.com`,
    role: id === 1 ? 1 : 0,
    status: 1,
    createTime: '2026-12-01T10:00:00+08:00',
  }
}

function makePage(items: User[], page: number, total: number, pageSize = 15): PageResult<User> {
  return {
    items,
    page,
    pageSize,
    total,
    totalPages: total === 0 ? 0 : Math.ceil(total / pageSize),
  }
}

async function mountAdminUsers() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin', name: 'admin', component: { template: '<div />' } },
      { path: '/admin/users', name: 'admin-users', component: { template: '<div />' } },
      { path: '/admin/articles', name: 'admin-articles', component: { template: '<div />' } },
      { path: '/admin/categories', name: 'admin-categories', component: { template: '<div />' } },
    ],
  })
  await router.push('/admin/users')
  await router.isReady()
  return render(UsersView, { global: { plugins: [router] } })
}

describe('UsersView 列排序与 10.18 末页回退', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    useSessionStore().setUser(makeUser(1))
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('支持点击表头按用户/角色/状态/加入时间切换升降序', async () => {
    vi.mocked(adminApi.users).mockResolvedValue(makePage([makeUser(1), makeUser(2)], 1, 2))
    await mountAdminUsers()

    await screen.findByText('用户 2')
    expect(adminApi.users).toHaveBeenLastCalledWith({
      page: 1,
      pageSize: 15,
      sortBy: 'createTime',
      sortOrder: 'desc',
    })

    const roleHeader = screen.getByRole('columnheader', { name: /角色/ })
    await fireEvent.click(roleHeader.querySelector('button') as HTMLButtonElement)
    await waitFor(() => {
      expect(adminApi.users).toHaveBeenLastCalledWith({
        page: 1,
        pageSize: 15,
        sortBy: 'role',
        sortOrder: 'desc',
      })
      expect(screen.getByRole('columnheader', { name: /角色/ }).getAttribute('aria-sort')).toBe(
        'descending',
      )
    })

    await fireEvent.click(
      screen
        .getByRole('columnheader', { name: /角色/ })
        .querySelector('button') as HTMLButtonElement,
    )
    await waitFor(() => {
      expect(adminApi.users).toHaveBeenLastCalledWith({
        page: 1,
        pageSize: 15,
        sortBy: 'role',
        sortOrder: 'asc',
      })
      expect(screen.getByRole('columnheader', { name: /角色/ }).getAttribute('aria-sort')).toBe(
        'ascending',
      )
    })
  })

  it('10.18：删除第 2 页唯一用户后自动回退至第 1 页', async () => {
    const requestedPages: number[] = []
    let deleted = false
    vi.mocked(adminApi.users).mockImplementation(({ page = 1 }) => {
      requestedPages.push(page)
      if (!deleted) {
        if (page === 1) return Promise.resolve(makePage([makeUser(1), makeUser(2)], 1, 16))
        return Promise.resolve(makePage([makeUser(16)], 2, 16))
      }
      if (page === 2) return Promise.resolve(makePage([], 2, 15))
      return Promise.resolve(makePage([makeUser(1), makeUser(3)], 1, 15))
    })
    vi.mocked(adminApi.deleteUser).mockImplementation(() => {
      deleted = true
      return Promise.resolve({ id: 16 })
    })

    await mountAdminUsers()
    await screen.findByText('用户 2')

    await fireEvent.click(screen.getByRole('button', { name: '下一页' }))
    await screen.findByText('用户 16')

    await fireEvent.click(screen.getByRole('button', { name: /删除/ }))
    await fireEvent.click(screen.getByRole('button', { name: '确认删除' }))

    expect(await screen.findByText('用户 3')).toBeTruthy()
    expect(requestedPages).toEqual([1, 2, 2, 1])
  })

  it('10.18：删除用户失败时保留列表内容并显示错误信息', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.mocked(adminApi.users).mockResolvedValue(makePage([makeUser(1), makeUser(2)], 1, 2))
    vi.mocked(adminApi.deleteUser).mockRejectedValue(new AppError('用户删除失败', 'DELETE_FAILED'))

    await mountAdminUsers()
    await screen.findByText('用户 2')

    await fireEvent.click(screen.getByRole('button', { name: /删除/ }))
    await fireEvent.click(screen.getByRole('button', { name: '确认删除' }))

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toContain('用户删除失败')
    })
    expect(screen.getByText('用户 2')).toBeTruthy()
    expect(errorSpy).toHaveBeenCalledTimes(1)
  })
})
