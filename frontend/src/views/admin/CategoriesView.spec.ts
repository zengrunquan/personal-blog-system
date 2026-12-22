import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { adminApi } from '@/api/blog'
import { AppError } from '@/api/types'
import CategoriesView from './CategoriesView.vue'

vi.mock('@/api/blog', () => ({
  adminApi: {
    categories: vi.fn(),
    createCategory: vi.fn(),
    updateCategory: vi.fn(),
    deleteCategory: vi.fn(),
  },
}))

const category = {
  id: 8,
  name: '技术随笔',
  description: '开发与架构',
  sortOrder: 3,
  articleCount: 2,
}

function routerFor(path: string) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin', name: 'admin', component: { template: '<div />' } },
      { path: '/admin/users', name: 'admin-users', component: { template: '<div />' } },
      { path: '/admin/articles', name: 'admin-articles', component: { template: '<div />' } },
      { path: '/admin/categories', name: 'admin-categories', component: { template: '<div />' } },
    ],
  })
  return router.push(path).then(() => router)
}

function inputValue(label: string): string {
  const element = screen.getByLabelText(label)
  if (!(element instanceof HTMLInputElement)) throw new Error(`${label} 不是输入框`)
  return element.value
}

describe('CategoriesView legacy route intent', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.categories).mockResolvedValue([category])
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('通过 create 查询参数打开新增表单', async () => {
    const router = await routerFor('/admin/categories?create=1')

    render(CategoriesView, { global: { plugins: [router] } })

    expect(await screen.findByRole('button', { name: '创建分类' })).toBeTruthy()
    expect(inputValue('分类名称')).toBe('')
  })

  it('通过 edit 查询参数打开并填充指定分类', async () => {
    const router = await routerFor('/admin/categories?edit=8')

    render(CategoriesView, { global: { plugins: [router] } })

    expect(await screen.findByRole('button', { name: '更新分类' })).toBeTruthy()
    expect(inputValue('分类名称')).toBe('技术随笔')
    expect(inputValue('说明')).toBe('开发与架构')
  })

  it('编辑后收起表单再点新增分类应重置为创建模式而非覆盖旧分类', async () => {
    const router = await routerFor('/admin/categories')
    vi.mocked(adminApi.createCategory).mockResolvedValue({ created: true })

    render(CategoriesView, { global: { plugins: [router] } })
    await screen.findByText('技术随笔')

    await fireEvent.click(screen.getByRole('button', { name: '编辑分类' }))
    expect(screen.getByRole('button', { name: '更新分类' })).toBeTruthy()
    expect(inputValue('分类名称')).toBe('技术随笔')

    await fireEvent.click(screen.getByRole('button', { name: /收起表单/ }))
    await fireEvent.click(screen.getByRole('button', { name: /新增分类/ }))

    expect(screen.getByRole('button', { name: '创建分类' })).toBeTruthy()
    expect(inputValue('分类名称')).toBe('')

    await fireEvent.update(screen.getByLabelText('分类名称'), '新分类')
    await fireEvent.click(screen.getByRole('button', { name: '创建分类' }))

    await waitFor(() => {
      expect(adminApi.createCategory).toHaveBeenCalledWith({
        name: '新分类',
        description: '',
        sortOrder: 0,
      })
      expect(adminApi.updateCategory).not.toHaveBeenCalled()
    })
  })

  it('保存展示 fieldErrors 具体提示，删除失败时关闭确认弹窗并展示报错', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const router = await routerFor('/admin/categories?create=1')
    vi.mocked(adminApi.createCategory).mockRejectedValueOnce(
      new AppError('参数校验失败', 'VALIDATION_ERROR', { name: '分类名称已存在' }, 400),
    )
    vi.mocked(adminApi.deleteCategory).mockRejectedValueOnce(
      new AppError('删除失败，请稍后重试', 'DELETE_FAILED', undefined, 400),
    )

    render(CategoriesView, { global: { plugins: [router] } })
    await screen.findByRole('button', { name: '创建分类' })

    await fireEvent.update(screen.getByLabelText('分类名称'), '技术随笔')
    await fireEvent.click(screen.getByRole('button', { name: '创建分类' }))
    expect(await screen.findByText('分类名称已存在')).toBeTruthy()

    await fireEvent.click(screen.getByRole('button', { name: '删除分类' }))
    await fireEvent.click(screen.getByRole('button', { name: '确认删除' }))

    await waitFor(() => {
      expect(screen.queryByRole('alertdialog')).toBeNull()
      expect(screen.getByText('删除失败，请稍后重试')).toBeTruthy()
    })
    expect(errorSpy).toHaveBeenCalledTimes(2)
  })
})
