import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { articleApi, meApi } from '@/api/blog'
import { AppError, type Article, type PageResult } from '@/api/types'
import MyArticlesView from './MyArticlesView.vue'

vi.mock('@/api/blog', () => ({
  meApi: {
    articles: vi.fn(),
  },
  articleApi: {
    delete: vi.fn(),
  },
}))

function makeArticle(id: number): Article {
  return {
    id,
    title: `我的文章 ${id}`,
    content: '<p>正文</p>',
    categoryId: 1,
    categoryName: '技术',
    status: 1,
    updateTime: '2026-12-01T10:00:00+08:00',
  }
}

function makePage(
  items: Article[],
  page: number,
  total: number,
  pageSize = 10,
): PageResult<Article> {
  return {
    items,
    page,
    pageSize,
    total,
    totalPages: total === 0 ? 0 : Math.ceil(total / pageSize),
  }
}

async function mountMyArticles() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/me', name: 'me', component: { template: '<div />' } },
      { path: '/me/edit', name: 'me-edit', component: { template: '<div />' } },
      { path: '/me/password', name: 'me-password', component: { template: '<div />' } },
      { path: '/me/articles', name: 'me-articles', component: { template: '<div />' } },
      { path: '/editor/new', name: 'editor-new', component: { template: '<div />' } },
      { path: '/editor/:id(\\d+)', name: 'editor-edit', component: { template: '<div />' } },
    ],
  })
  await router.push('/me/articles')
  await router.isReady()
  return render(MyArticlesView, { global: { plugins: [router] } })
}

describe('MyArticlesView 10.18 末页删除回退与错误保底', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('10.18：删除第 2 页唯一文章后自动回退至第 1 页并恢复列表展示', async () => {
    const requestedPages: number[] = []
    let deleted = false
    vi.mocked(meApi.articles).mockImplementation(({ page = 1 }) => {
      requestedPages.push(page)
      if (!deleted) {
        if (page === 1) return Promise.resolve(makePage([makeArticle(1)], 1, 11))
        return Promise.resolve(makePage([makeArticle(11)], 2, 11))
      }
      if (page === 2) return Promise.resolve(makePage([], 2, 10))
      return Promise.resolve(makePage([makeArticle(1), makeArticle(2)], 1, 10))
    })
    vi.mocked(articleApi.delete).mockImplementation(() => {
      deleted = true
      return Promise.resolve({ id: 11 })
    })

    await mountMyArticles()
    expect(await screen.findByText('我的文章 1')).toBeTruthy()

    await fireEvent.click(screen.getByRole('button', { name: '下一页' }))
    expect(await screen.findByText('我的文章 11')).toBeTruthy()

    await fireEvent.click(screen.getByRole('button', { name: /删除/ }))
    await fireEvent.click(screen.getByRole('button', { name: '确认删除' }))

    expect(await screen.findByText('我的文章 2')).toBeTruthy()
    expect(screen.queryByText('开始写下第一篇文章吧。')).toBeNull()
    expect(requestedPages).toEqual([1, 2, 2, 1])
  })

  it('10.18：删除全部最后一篇文章后展示全局空状态且不重复回退请求', async () => {
    const requestedPages: number[] = []
    let deleted = false
    vi.mocked(meApi.articles).mockImplementation(({ page = 1 }) => {
      requestedPages.push(page)
      if (!deleted) return Promise.resolve(makePage([makeArticle(1)], 1, 1))
      return Promise.resolve(makePage([], 1, 0))
    })
    vi.mocked(articleApi.delete).mockImplementation(() => {
      deleted = true
      return Promise.resolve({ id: 1 })
    })

    await mountMyArticles()
    expect(await screen.findByText('我的文章 1')).toBeTruthy()

    await fireEvent.click(screen.getByRole('button', { name: /删除/ }))
    await fireEvent.click(screen.getByRole('button', { name: '确认删除' }))

    expect(await screen.findByText('开始写下第一篇文章吧。')).toBeTruthy()
    expect(requestedPages).toEqual([1, 1])
  })

  it('10.18：删除失败时保留当前列表内容并展示错误提示', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.mocked(meApi.articles).mockResolvedValue(makePage([makeArticle(1)], 1, 1))
    vi.mocked(articleApi.delete).mockRejectedValue(new AppError('删除文章失败', 'DELETE_FAILED'))

    await mountMyArticles()
    expect(await screen.findByText('我的文章 1')).toBeTruthy()

    await fireEvent.click(screen.getByRole('button', { name: /删除/ }))
    await fireEvent.click(screen.getByRole('button', { name: '确认删除' }))

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toContain('删除文章失败')
    })
    expect(screen.getByText('我的文章 1')).toBeTruthy()
    expect(errorSpy).toHaveBeenCalledTimes(1)
  })
})
