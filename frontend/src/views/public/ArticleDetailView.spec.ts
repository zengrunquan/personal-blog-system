import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mediaApi, publicApi } from '@/api/blog'
import { AppError, type Article, type Comment, type User } from '@/api/types'
import { useSessionStore } from '@/stores/session'
import ArticleDetailView from './ArticleDetailView.vue'

vi.mock('@/api/blog', () => ({
  publicApi: {
    article: vi.fn(),
    addComment: vi.fn(),
    deleteComment: vi.fn(),
  },
  mediaApi: {
    downloadAttachment: vi.fn(),
  },
}))

type DetailPayload = { article: Article; comments: Comment[] }

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function makeDetail(id: number, overrides: Partial<Article> = {}): DetailPayload {
  return {
    article: {
      id,
      title: `文章 ${id}`,
      content: `<p>文章 ${id} 的正文</p><p><a href="/api/files/doc-${id}.pdf/download">下载附件：手册${id}.pdf</a></p>`,
      summary: `摘要 ${id}`,
      categoryId: 1,
      categoryName: '技术',
      viewCount: 10,
      status: 1,
      createTime: '2026-12-01T10:00:00+08:00',
      ...overrides,
    },
    comments: [],
  }
}

const loginUser: User = {
  id: 5,
  username: 'reader',
  nickname: '读者',
  email: 'reader@example.com',
  role: 0,
  status: 1,
}

async function mountDetail(path = '/articles/1') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/articles', name: 'articles', component: { template: '<div />' } },
      { path: '/articles/:id(\\d+)', name: 'article-detail', component: { template: '<div />' } },
      { path: '/login', name: 'login', component: { template: '<div />' } },
    ],
  })
  await router.push(path)
  await router.isReady()
  const view = render(ArticleDetailView, { global: { plugins: [router] } })
  return { router, ...view }
}

describe('ArticleDetailView 10.17 竞态保护与受保护附件 Blob 下载', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('10.17：快速切换文章时忽略旧详情请求结果与迟到错误', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const req1 = deferred<DetailPayload>()
    const req2 = deferred<DetailPayload>()
    vi.mocked(publicApi.article).mockReturnValueOnce(req1.promise).mockReturnValueOnce(req2.promise)

    const { router } = await mountDetail('/articles/1')
    await router.push('/articles/2')

    req2.resolve(makeDetail(2))
    expect(await screen.findByRole('heading', { level: 1, name: '文章 2' })).toBeTruthy()

    req1.reject(new AppError('旧文章 1 加载失败'))
    await Promise.resolve()
    expect(screen.getByRole('heading', { level: 1, name: '文章 2' })).toBeTruthy()
    expect(screen.queryByText('旧文章 1 加载失败')).toBeNull()
    expect(errorSpy).not.toHaveBeenCalled()
  })

  it('10.17：卸载后忽略迟到的文章详情响应', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const pending = deferred<DetailPayload>()
    vi.mocked(publicApi.article).mockReturnValueOnce(pending.promise)

    const view = await mountDetail('/articles/1')
    view.unmount()

    pending.reject(new AppError('卸载后失败'))
    await Promise.resolve()
    expect(errorSpy).not.toHaveBeenCalled()
  })

  it('已登录用户点击正文附件链接时拦截跳转并通过 JWT Blob 下载', async () => {
    useSessionStore().setUser(loginUser)
    vi.mocked(publicApi.article).mockResolvedValue(makeDetail(1))
    vi.mocked(mediaApi.downloadAttachment).mockResolvedValue('手册1.pdf')

    await mountDetail('/articles/1')
    const link = await screen.findByRole('link', { name: '下载附件：手册1.pdf' })
    await fireEvent.click(link)

    await waitFor(() => {
      expect(mediaApi.downloadAttachment).toHaveBeenCalledWith('doc-1.pdf', '手册1.pdf')
    })
    expect(await screen.findByText('附件「手册1.pdf」已开始下载')).toBeTruthy()
  })

  it('未登录用户点击附件链接时跳转到登录页并保留回跳地址，不发起受保护下载请求', async () => {
    vi.mocked(publicApi.article).mockResolvedValue(makeDetail(3))

    const { router } = await mountDetail('/articles/3')
    const link = await screen.findByRole('link', { name: '下载附件：手册3.pdf' })
    await fireEvent.click(link)

    await waitFor(() => {
      expect(router.currentRoute.value.name).toBe('login')
      expect(router.currentRoute.value.query.redirect).toBe('/articles/3')
    })
    expect(mediaApi.downloadAttachment).not.toHaveBeenCalled()
  })

  it('草稿文章展示禁止评论提示而不展示评论提交表单', async () => {
    useSessionStore().setUser(loginUser)
    vi.mocked(publicApi.article).mockResolvedValue(makeDetail(9, { status: 0 }))

    await mountDetail('/articles/9')
    expect(await screen.findByText('当前文章为草稿状态，发布后方可发表评论。')).toBeTruthy()
    expect(screen.queryByRole('button', { name: /发表评论/ })).toBeNull()
  })
})
