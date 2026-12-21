import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { publicApi } from '@/api/blog'
import { AppError, type Article, type Category, type PageResult } from '@/api/types'
import ArticlesView from './ArticlesView.vue'

vi.mock('@/api/blog', () => ({
  publicApi: {
    articles: vi.fn(),
  },
}))

type ArticlesPayload = { articles: PageResult<Article>; categories: Category[] }

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function makePayload(titles: string[], page = 1): ArticlesPayload {
  return {
    articles: {
      items: titles.map((title, index) => ({
        id: index + 1,
        title,
        content: `<p>${title}</p>`,
        summary: `${title} 摘要`,
        categoryId: 1,
        categoryName: '技术',
        viewCount: 100 - index,
        commentCount: 5,
        status: 1,
        createTime: '2026-12-01T10:00:00+08:00',
      })),
      page,
      pageSize: 8,
      total: titles.length,
      totalPages: titles.length > 0 ? 1 : 0,
    },
    categories: [
      { id: 1, name: '技术', articleCount: 2 },
      { id: 2, name: '随笔', articleCount: 1 },
    ],
  }
}

async function mountArticles(path = '/articles') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/articles', name: 'articles', component: { template: '<div />' } },
      { path: '/articles/:id(\\d+)', name: 'article-detail', component: { template: '<div />' } },
    ],
  })
  await router.push(path)
  await router.isReady()
  const view = render(ArticlesView, { global: { plugins: [router] } })
  return { router, ...view }
}

describe('ArticlesView 列排序与 10.17 请求代次保护', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('支持按阅读量/发布时间切换升序与降序，并与分类和关键词条件联动', async () => {
    vi.mocked(publicApi.articles).mockResolvedValue(makePayload(['SpringBoot 指南']))
    const { router } = await mountArticles('/articles?category=1&q=Spring')

    await screen.findByText('SpringBoot 指南')
    expect(publicApi.articles).toHaveBeenLastCalledWith({
      page: 1,
      pageSize: 8,
      q: 'Spring',
      category: 1,
      sortBy: 'createTime',
      sortOrder: 'desc',
    })

    await fireEvent.click(screen.getByRole('button', { name: /阅读量/ }))
    await waitFor(() => {
      expect(publicApi.articles).toHaveBeenLastCalledWith({
        page: 1,
        pageSize: 8,
        q: 'Spring',
        category: 1,
        sortBy: 'viewCount',
        sortOrder: 'desc',
      })
    })
    expect(router.currentRoute.value.query).toMatchObject({
      category: '1',
      q: 'Spring',
      sortBy: 'viewCount',
      sortOrder: 'desc',
    })

    await fireEvent.click(screen.getByRole('button', { name: /阅读量/ }))
    await waitFor(() => {
      expect(publicApi.articles).toHaveBeenLastCalledWith({
        page: 1,
        pageSize: 8,
        q: 'Spring',
        category: 1,
        sortBy: 'viewCount',
        sortOrder: 'asc',
      })
    })
    expect(router.currentRoute.value.query.sortOrder).toBe('asc')
  })

  it('10.17：旧请求 A 慢于新请求 B 返回时，不被 A 覆盖结果或加载态', async () => {
    const reqA = deferred<ArticlesPayload>()
    const reqB = deferred<ArticlesPayload>()
    vi.mocked(publicApi.articles)
      .mockReturnValueOnce(reqA.promise)
      .mockReturnValueOnce(reqB.promise)

    const { router } = await mountArticles('/articles?q=old')
    await router.push('/articles?q=new')

    reqB.resolve(makePayload(['最新结果 B']))
    expect(await screen.findByText('最新结果 B')).toBeTruthy()

    reqA.resolve(makePayload(['过期结果 A']))
    await waitFor(() => {
      expect(screen.getByText('最新结果 B')).toBeTruthy()
      expect(screen.queryByText('过期结果 A')).toBeNull()
    })
  })

  it('10.17：旧请求 A 晚失败不覆盖 B 成功；B 失败后 A 晚成功不覆盖 B 错误', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const reqA = deferred<ArticlesPayload>()
    const reqB = deferred<ArticlesPayload>()
    const reqC = deferred<ArticlesPayload>()
    const reqD = deferred<ArticlesPayload>()
    vi.mocked(publicApi.articles)
      .mockReturnValueOnce(reqA.promise)
      .mockReturnValueOnce(reqB.promise)
      .mockReturnValueOnce(reqC.promise)
      .mockReturnValueOnce(reqD.promise)

    const { router } = await mountArticles('/articles?q=a')
    await router.push('/articles?q=b')

    reqB.resolve(makePayload(['正常结果 B']))
    expect(await screen.findByText('正常结果 B')).toBeTruthy()

    reqA.reject(new AppError('旧请求 A 失败', 'INTERNAL_ERROR'))
    await Promise.resolve()
    expect(screen.getByText('正常结果 B')).toBeTruthy()
    expect(screen.queryByText('旧请求 A 失败')).toBeNull()

    await router.push('/articles?q=c')
    await router.push('/articles?q=d')

    reqD.reject(new AppError('最新请求 D 失败', 'SERVICE_UNAVAILABLE'))
    expect(await screen.findByText('最新请求 D 失败')).toBeTruthy()

    reqC.resolve(makePayload(['迟到结果 C']))
    await Promise.resolve()
    expect(screen.getByText('最新请求 D 失败')).toBeTruthy()
    expect(screen.queryByText('迟到结果 C')).toBeNull()
    expect(errorSpy).toHaveBeenCalledTimes(1)
  })

  it('10.17：组件卸载后迟到响应和错误均被静默忽略', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const pending = deferred<ArticlesPayload>()
    vi.mocked(publicApi.articles).mockReturnValueOnce(pending.promise)

    const view = await mountArticles('/articles')
    view.unmount()

    pending.reject(new AppError('卸载后失败'))
    await Promise.resolve()
    expect(errorSpy).not.toHaveBeenCalled()
  })
})
