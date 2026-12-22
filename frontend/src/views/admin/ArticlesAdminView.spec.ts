import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { adminApi } from '@/api/blog'
import { AppError, type Article, type PageResult } from '@/api/types'
import ArticlesAdminView from './ArticlesAdminView.vue'

vi.mock('@/api/blog', () => ({
  adminApi: {
    articles: vi.fn(),
    deleteArticle: vi.fn(),
    batchDeleteArticles: vi.fn(),
    exportArticlesCsv: vi.fn(),
    exportArticlesExcel: vi.fn(),
  },
}))

function makeArticle(id: number): Article {
  return {
    id,
    title: `后台文章 ${id}`,
    content: '<p>正文</p>',
    categoryId: 1,
    categoryName: '技术',
    authorNickname: '管理员',
    viewCount: id * 10,
    status: 1,
    createTime: '2026-12-01T10:00:00+08:00',
  }
}

function makePage(
  items: Article[],
  page: number,
  total: number,
  pageSize = 15,
): PageResult<Article> {
  return {
    items,
    page,
    pageSize,
    total,
    totalPages: total === 0 ? 0 : Math.ceil(total / pageSize),
  }
}

async function mountAdminArticles() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin', name: 'admin', component: { template: '<div />' } },
      { path: '/admin/users', name: 'admin-users', component: { template: '<div />' } },
      { path: '/admin/articles', name: 'admin-articles', component: { template: '<div />' } },
      { path: '/admin/categories', name: 'admin-categories', component: { template: '<div />' } },
      { path: '/editor/:id(\\d+)', name: 'editor-edit', component: { template: '<div />' } },
    ],
  })
  await router.push('/admin/articles')
  await router.isReady()
  return render(ArticlesAdminView, { global: { plugins: [router] } })
}

describe('ArticlesAdminView 列排序、CSV/Excel 双导出与 10.18 回退', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('支持按表头列切换升/降序并同步向后端传递 sortBy 与 sortOrder', async () => {
    vi.mocked(adminApi.articles).mockResolvedValue(makePage([makeArticle(1)], 1, 1))
    await mountAdminArticles()

    await screen.findByText('后台文章 1')
    expect(adminApi.articles).toHaveBeenLastCalledWith({
      page: 1,
      pageSize: 15,
      sortBy: 'createTime',
      sortOrder: 'desc',
    })

    const viewHeader = screen.getByRole('columnheader', { name: /阅读/ })
    expect(viewHeader.getAttribute('aria-sort')).toBe('none')

    await fireEvent.click(viewHeader.querySelector('button') as HTMLButtonElement)
    await waitFor(() => {
      expect(adminApi.articles).toHaveBeenLastCalledWith({
        page: 1,
        pageSize: 15,
        sortBy: 'viewCount',
        sortOrder: 'desc',
      })
      expect(screen.getByRole('columnheader', { name: /阅读/ }).getAttribute('aria-sort')).toBe(
        'descending',
      )
    })

    await fireEvent.click(
      screen
        .getByRole('columnheader', { name: /阅读/ })
        .querySelector('button') as HTMLButtonElement,
    )
    await waitFor(() => {
      expect(adminApi.articles).toHaveBeenLastCalledWith({
        page: 1,
        pageSize: 15,
        sortBy: 'viewCount',
        sortOrder: 'asc',
      })
      expect(screen.getByRole('columnheader', { name: /阅读/ }).getAttribute('aria-sort')).toBe(
        'ascending',
      )
    })
  })

  it('提供 CSV 与 Excel 两个 Axios Blob 导出按钮并反馈结果与错误', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.mocked(adminApi.articles).mockResolvedValue(makePage([makeArticle(1)], 1, 1))
    vi.mocked(adminApi.exportArticlesCsv).mockResolvedValue('articles.csv')
    vi.mocked(adminApi.exportArticlesExcel).mockRejectedValueOnce(
      new AppError('导出报表失败', 'SERVICE_UNAVAILABLE'),
    )

    await mountAdminArticles()
    await screen.findByText('后台文章 1')

    await fireEvent.click(screen.getByRole('button', { name: /导出 CSV/ }))
    expect(adminApi.exportArticlesCsv).toHaveBeenCalledTimes(1)
    expect(await screen.findByText('已导出 articles.csv')).toBeTruthy()

    await fireEvent.click(screen.getByRole('button', { name: /导出 Excel/ }))
    expect(adminApi.exportArticlesExcel).toHaveBeenCalledTimes(1)
    expect(await screen.findByRole('alert')).toBeTruthy()
    expect(screen.getByRole('alert').textContent).toContain('导出报表失败')
    expect(screen.getByText('后台文章 1')).toBeTruthy()
    expect(errorSpy).toHaveBeenCalledTimes(1)
  })

  it('10.18 + 10.16：批量删除清空第 2 页后自动回退至第 1 页并展示真实删除行数', async () => {
    const requestedPages: number[] = []
    let deleted = false
    vi.mocked(adminApi.articles).mockImplementation(({ page = 1 }) => {
      requestedPages.push(page)
      if (!deleted) {
        if (page === 1) return Promise.resolve(makePage([makeArticle(1)], 1, 17))
        return Promise.resolve(makePage([makeArticle(16), makeArticle(17)], 2, 17))
      }
      if (page === 2) return Promise.resolve(makePage([], 2, 15))
      return Promise.resolve(makePage([makeArticle(1), makeArticle(2)], 1, 15))
    })
    vi.mocked(adminApi.batchDeleteArticles).mockImplementation(() => {
      deleted = true
      return Promise.resolve({ deleted: 2 })
    })

    await mountAdminArticles()
    await screen.findByText('后台文章 1')

    await fireEvent.click(screen.getByRole('button', { name: '下一页' }))
    await screen.findByText('后台文章 16')

    await fireEvent.click(screen.getByLabelText('选择本页全部文章'))
    await fireEvent.click(screen.getByRole('button', { name: /批量删除 \(2\)/ }))
    await fireEvent.click(screen.getByRole('button', { name: '确认删除' }))

    expect(await screen.findByText('后台文章 2')).toBeTruthy()
    expect(screen.getByText('已删除 2 篇文章')).toBeTruthy()
    expect(requestedPages).toEqual([1, 2, 2, 1])
  })

  it('首屏加载失败时点击导出仍保留重试错误页并展示导出反馈，不发生白屏', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.mocked(adminApi.articles).mockRejectedValueOnce(
      new AppError('列表加载失败', 'DATABASE_ERROR'),
    )
    vi.mocked(adminApi.exportArticlesCsv).mockResolvedValueOnce('articles.csv')

    await mountAdminArticles()
    expect(await screen.findByText('列表加载失败')).toBeTruthy()
    expect(screen.getByRole('button', { name: '重新加载' })).toBeTruthy()

    await fireEvent.click(screen.getByRole('button', { name: /导出 CSV/ }))
    expect(await screen.findByText('已导出 articles.csv')).toBeTruthy()
    expect(screen.getByText('列表加载失败')).toBeTruthy()
    expect(screen.getByRole('button', { name: '重新加载' })).toBeTruthy()
    expect(errorSpy).toHaveBeenCalledTimes(1)
  })
})
