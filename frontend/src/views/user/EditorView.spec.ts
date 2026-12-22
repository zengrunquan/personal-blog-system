import { fireEvent, render, screen, waitFor } from '@testing-library/vue'
import { defineComponent, h, type Component } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { articleApi, mediaApi, publicApi, uploadApi } from '@/api/blog'
import { AppError, type Article, type UploadResult } from '@/api/types'

vi.mock('@/api/blog', () => ({
  articleApi: {
    create: vi.fn(),
    update: vi.fn(),
  },
  mediaApi: {
    downloadAttachment: vi.fn(),
  },
  publicApi: {
    articles: vi.fn(),
    article: vi.fn(),
  },
  uploadApi: {
    image: vi.fn(),
    file: vi.fn(),
  },
}))

const categories = [{ id: 1, name: '随笔' }]

function article(id: number, title: string): Article {
  return {
    id,
    title,
    content: `<p>${title} 的正文</p>`,
    summary: `${title} 的摘要`,
    coverImage: `/uploads/images/${id}.png`,
    categoryId: 1,
    status: 1,
  }
}

const RichTextEditorStub = defineComponent({
  props: { modelValue: { type: String, required: true } },
  emits: ['update:modelValue', 'uploading-change'],
  template:
    '<div><textarea aria-label="文章正文编辑器" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" /><button type="button" aria-label="模拟上传中" @click="$emit(\'uploading-change\', true)">上传</button></div>',
})

const loadEditorView = () => import('./EditorView.vue')
type ArticlesRouteLoader = () => Promise<{ default: Component }>
const defaultArticlesRouteLoader: ArticlesRouteLoader = () =>
  Promise.resolve({ default: { render: () => h('p', '我的文章') } })

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise
    reject = rejectPromise
  })
  return { promise, resolve, reject }
}

function createEditorRouter(articlesRouteLoader: ArticlesRouteLoader = defaultArticlesRouteLoader) {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/editor/new', name: 'editor-new', component: loadEditorView },
      { path: '/editor/:id(\\d+)', name: 'editor-edit', component: loadEditorView },
      {
        path: '/me/articles',
        name: 'me-articles',
        component: articlesRouteLoader,
      },
      { path: '/outside', name: 'outside', component: { render: () => h('p', '站点其他页面') } },
    ],
  })
}

interface EditorMountOptions {
  realEditor?: boolean
  articlesRouteLoader?: ArticlesRouteLoader
  blockArticlesRoute?: () => boolean
}

async function mountEditor(path: string, options: EditorMountOptions = {}) {
  const router = createEditorRouter(options.articlesRouteLoader)
  if (options.blockArticlesRoute) {
    router.beforeEach((to) => {
      if (to.name === 'me-articles' && options.blockArticlesRoute?.()) return false
      return true
    })
  }
  await router.push(path)
  await router.isReady()
  const view = render(
    { render: () => h(RouterView) },
    {
      global: {
        plugins: [router],
        stubs: options.realEditor ? {} : { RichTextEditor: RichTextEditorStub },
      },
    },
  )
  return { router, ...view }
}

function getFormField(label: string): HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement {
  const field = screen.getByLabelText(label)
  if (
    field instanceof HTMLInputElement ||
    field instanceof HTMLSelectElement ||
    field instanceof HTMLTextAreaElement
  ) {
    return field
  }
  throw new Error(`标签“${label}”没有关联到表单字段`)
}

function getButton(name: string | RegExp): HTMLButtonElement {
  const button = screen.getByRole('button', { name })
  if (button instanceof HTMLButtonElement) return button
  throw new Error(`按钮“${name}”不是 button 元素`)
}

describe('EditorView 路由目标一致性', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.mocked(publicApi.articles).mockResolvedValue({
      articles: { items: [], page: 1, pageSize: 1, total: 0, totalPages: 0 },
      categories,
    })
    vi.mocked(articleApi.create).mockResolvedValue(article(30, '新文章'))
    vi.mocked(articleApi.update).mockResolvedValue(article(22, '文章 22'))
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('切换文章后读取并只向新文章提交新文章内容', async () => {
    vi.mocked(publicApi.article).mockImplementation((id) =>
      Promise.resolve({
        article: article(id, `文章 ${id}`),
        comments: [],
      }),
    )
    const { router } = await mountEditor('/editor/11')

    expect(await screen.findByDisplayValue('文章 11')).toBeTruthy()
    await router.push('/editor/22')

    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    expect(vi.mocked(publicApi.article).mock.calls.map(([id]) => id)).toEqual([11, 22])

    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))

    await waitFor(() => {
      expect(articleApi.update).toHaveBeenCalledWith(22, {
        title: '文章 22',
        content: '<p>文章 22 的正文</p>',
        summary: '文章 22 的摘要',
        coverImage: '/uploads/images/22.png',
        categoryId: 1,
        status: 1,
      })
    })
  })

  it('文章详情加载失败后无法提交，也不发起写请求', async () => {
    vi.mocked(publicApi.article).mockRejectedValue(new Error('文章不存在'))
    await mountEditor('/editor/22')

    expect(await screen.findByText('编辑器加载失败')).toBeTruthy()
    expect(screen.queryByRole('button', { name: /保存文章/ })).toBeNull()
    expect(articleApi.create).not.toHaveBeenCalled()
    expect(articleApi.update).not.toHaveBeenCalled()
  })

  it('编辑切到新建时清空旧字段和预览，新建只提交六个写入字段', async () => {
    vi.mocked(publicApi.article).mockImplementation((id) =>
      Promise.resolve({
        article: article(id, `文章 ${id}`),
        comments: [],
      }),
    )
    const { router } = await mountEditor('/editor/11')
    await screen.findByDisplayValue('文章 11')
    await fireEvent.click(screen.getByRole('button', { name: /预览/ }))
    expect(screen.getByRole('heading', { name: '文章 11' })).toBeTruthy()

    await router.push('/editor/new')

    expect(await screen.findByRole('heading', { name: '写一篇新文章' })).toBeTruthy()
    expect(getFormField('标题').value).toBe('')
    expect(getFormField('摘要').value).toBe('')
    expect(getFormField('状态').value).toBe('1')
    expect(screen.queryByRole('heading', { name: '文章 11' })).toBeNull()
    expect(getFormField('文章正文编辑器').value).toBe('<p></p>')

    await fireEvent.update(screen.getByLabelText('标题'), '新草稿')
    await fireEvent.update(screen.getByLabelText('摘要'), '新摘要')
    await fireEvent.update(screen.getByLabelText('状态'), '0')
    await fireEvent.update(screen.getByLabelText('文章正文编辑器'), '<p>新正文</p>')
    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))

    await waitFor(() => {
      expect(router.currentRoute.value.name).toBe('me-articles')
    })
    expect(articleApi.update).not.toHaveBeenCalled()
    expect(articleApi.create).toHaveBeenCalledWith({
      title: '新草稿',
      content: '<p>新正文</p>',
      summary: '新摘要',
      coverImage: '',
      categoryId: 1,
      status: 0,
    })
  })

  it('新建切到编辑时经确认后丢弃新建内容并绑定编辑目标', async () => {
    vi.mocked(publicApi.article).mockImplementation((id) =>
      Promise.resolve({
        article: article(id, `文章 ${id}`),
        comments: [],
      }),
    )
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { router } = await mountEditor('/editor/new')
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText('标题'), '新建临时标题')
    await fireEvent.update(screen.getByLabelText('文章正文编辑器'), '<p>临时正文</p>')

    await router.push('/editor/22')

    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    expect(getFormField('摘要').value).toBe('文章 22 的摘要')
    expect(getFormField('文章正文编辑器').value).toBe('<p>文章 22 的正文</p>')
    expect(confirmation).toHaveBeenCalledWith('有未保存的修改，离开将丢失这些内容。确定离开吗？')
    expect(articleApi.create).not.toHaveBeenCalled()
    expect(articleApi.update).not.toHaveBeenCalled()
  })

  it('分类加载失败时不开放表单，重试成功后恢复新建', async () => {
    vi.mocked(publicApi.articles).mockRejectedValueOnce(new Error('分类服务不可用'))
    const { router } = await mountEditor('/editor/new')

    expect(await screen.findByText('编辑器加载失败')).toBeTruthy()
    expect(screen.queryByRole('button', { name: /保存文章/ })).toBeNull()
    expect(publicApi.article).not.toHaveBeenCalled()
    await fireEvent.click(screen.getByRole('button', { name: '重新加载' }))

    expect(await screen.findByRole('heading', { name: '写一篇新文章' })).toBeTruthy()
    expect(router.currentRoute.value.name).toBe('editor-new')
    expect(articleApi.create).not.toHaveBeenCalled()
  })

  it('详情错误重试成功后使用匹配文章，返回 ID 错配时仍禁止保存', async () => {
    vi.mocked(publicApi.article)
      .mockRejectedValueOnce(new AppError('无权查看文章', 'FORBIDDEN'))
      .mockResolvedValueOnce({ article: article(22, '文章 22'), comments: [] })
    const firstMount = await mountEditor('/editor/22')

    expect(await screen.findByText('无权查看文章')).toBeTruthy()
    expect(screen.queryByRole('button', { name: /保存文章/ })).toBeNull()
    await fireEvent.click(screen.getByRole('button', { name: '重新加载' }))
    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    expect(publicApi.article).toHaveBeenCalledTimes(2)

    vi.mocked(publicApi.article).mockResolvedValueOnce({
      article: article(22, '错配文章'),
      comments: [],
    })
    await firstMount.router.push('/editor/11')
    expect(await screen.findByText('文章详情与当前编辑目标不一致，请重新加载')).toBeTruthy()
    expect(firstMount.router.currentRoute.value.params.id).toBe('11')
    expect(screen.queryByRole('button', { name: /保存文章/ })).toBeNull()
    expect(articleApi.update).not.toHaveBeenCalled()
  })

  it.each(['/editor/0', '/editor/2147483648'])('不接受无效文章目标 %s', async (path) => {
    const { router } = await mountEditor(path)

    expect(await screen.findByText('文章地址无效，无法加载编辑目标')).toBeTruthy()
    expect(publicApi.articles).not.toHaveBeenCalled()
    expect(publicApi.article).not.toHaveBeenCalled()
    expect(screen.queryByRole('button', { name: /保存文章/ })).toBeNull()
    expect(router.currentRoute.value.name).toBe('editor-edit')
  })

  it('A 请求较慢、B 请求较快时只保留 B 的详情', async () => {
    const articleA = deferred<{ article: Article; comments: [] }>()
    const articleB = deferred<{ article: Article; comments: [] }>()
    vi.mocked(publicApi.article).mockImplementation((id) =>
      id === 11 ? articleA.promise : articleB.promise,
    )
    const { router } = await mountEditor('/editor/11')
    await waitFor(() => {
      expect(publicApi.article).toHaveBeenCalledWith(11)
    })

    await router.push('/editor/22')
    await waitFor(() => {
      expect(publicApi.article).toHaveBeenCalledWith(22)
    })
    articleB.resolve({ article: article(22, '文章 22'), comments: [] })
    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    articleA.resolve({ article: article(11, '迟到的文章 11'), comments: [] })

    await waitFor(() => {
      expect(getFormField('标题').value).toBe('文章 22')
    })
    expect(screen.queryByText('迟到的文章 11')).toBeNull()
    expect(articleApi.update).not.toHaveBeenCalled()
  })

  it('旧 A 请求失败晚到时不覆盖已就绪的 B', async () => {
    const slowA = deferred<{ article: Article; comments: [] }>()
    vi.mocked(publicApi.article).mockImplementation((id) =>
      id === 11
        ? slowA.promise
        : Promise.resolve({ article: article(22, '文章 22'), comments: [] }),
    )
    const { router } = await mountEditor('/editor/11')
    await waitFor(() => {
      expect(publicApi.article).toHaveBeenCalledWith(11)
    })
    await router.push('/editor/22')
    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    slowA.reject(new Error('旧 A 请求失败'))

    await waitFor(() => {
      expect(getFormField('标题').value).toBe('文章 22')
    })
    expect(screen.queryByText('编辑器加载失败')).toBeNull()
    expect(articleApi.update).not.toHaveBeenCalled()
  })

  it('A→B→A 时较早的 A 响应不能覆盖最后一次 A 加载', async () => {
    const firstA = deferred<{ article: Article; comments: [] }>()
    const lastA = deferred<{ article: Article; comments: [] }>()
    let aLoads = 0
    vi.mocked(publicApi.article).mockImplementation((id) => {
      if (id === 22) return Promise.resolve({ article: article(22, '文章 22'), comments: [] })
      aLoads += 1
      return aLoads === 1 ? firstA.promise : lastA.promise
    })
    const { router } = await mountEditor('/editor/11')
    await waitFor(() => {
      expect(aLoads).toBe(1)
    })
    await router.push('/editor/22')
    await screen.findByDisplayValue('文章 22')
    await router.push('/editor/11')
    await waitFor(() => {
      expect(aLoads).toBe(2)
    })

    lastA.resolve({ article: article(11, '最后一次文章 11'), comments: [] })
    expect(await screen.findByDisplayValue('最后一次文章 11')).toBeTruthy()
    firstA.resolve({ article: article(11, '最早的文章 11'), comments: [] })

    await waitFor(() => {
      expect(getFormField('标题').value).toBe('最后一次文章 11')
    })
  })

  it('B 加载失败后忽略迟到的 A 成功响应', async () => {
    const slowA = deferred<{ article: Article; comments: [] }>()
    vi.mocked(publicApi.article).mockImplementation((id) =>
      id === 11 ? slowA.promise : Promise.reject(new AppError('B 不可用', 'NOT_FOUND')),
    )
    const { router } = await mountEditor('/editor/11')
    await waitFor(() => {
      expect(publicApi.article).toHaveBeenCalledWith(11)
    })
    await router.push('/editor/22')
    expect(await screen.findByText('B 不可用')).toBeTruthy()
    slowA.resolve({ article: article(11, '迟到的 A'), comments: [] })

    await waitFor(() => {
      expect(screen.getByText('B 不可用')).toBeTruthy()
    })
    expect(screen.queryByRole('button', { name: /保存文章/ })).toBeNull()
    expect(articleApi.update).not.toHaveBeenCalled()
  })

  it('取消路由切换保留表单；确认后重置，再次取消后退也保留 B', async () => {
    vi.mocked(publicApi.article).mockImplementation((id) =>
      Promise.resolve({
        article: article(id, `文章 ${id}`),
        comments: [],
      }),
    )
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11')
    await screen.findByDisplayValue('文章 11')
    await fireEvent.update(screen.getByLabelText('标题'), 'A 的未保存修改')
    await fireEvent.click(screen.getByRole('button', { name: /预览/ }))

    await router.push('/editor/22')

    expect(router.currentRoute.value.fullPath).toBe('/editor/11')
    expect(screen.getByRole('button', { name: /返回编辑/ })).toBeTruthy()
    expect(screen.getByRole('heading', { name: 'A 的未保存修改' })).toBeTruthy()
    expect(publicApi.article).toHaveBeenCalledTimes(1)

    confirmation.mockReturnValue(true)
    await router.push('/editor/22')
    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    expect(getFormField('文章正文编辑器').value).toBe('<p>文章 22 的正文</p>')

    await fireEvent.update(screen.getByLabelText('标题'), 'B 的未保存修改')
    confirmation.mockReturnValue(false)
    router.back()
    await waitFor(() => {
      expect(confirmation).toHaveBeenCalledTimes(3)
    })
    expect(router.currentRoute.value.fullPath).toBe('/editor/22')
    expect(getFormField('标题').value).toBe('B 的未保存修改')
    expect(publicApi.article).toHaveBeenCalledTimes(2)
  })

  it('初始化和预览不触发未保存确认，字段编辑与 beforeunload 会触发保护', async () => {
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11')
    await screen.findByDisplayValue('文章 11')
    await fireEvent.click(screen.getByRole('button', { name: /预览/ }))
    await router.push('/me/articles')
    expect(router.currentRoute.value.name).toBe('me-articles')
    expect(confirmation).not.toHaveBeenCalled()

    await router.push('/editor/11')
    await screen.findByDisplayValue('文章 11')
    await fireEvent.update(screen.getByLabelText('标题'), '有修改')
    const unload = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(unload)
    expect(unload.defaultPrevented).toBe(true)
    confirmation.mockReturnValue(true)
    await router.push('/me/articles')
    expect(confirmation).toHaveBeenCalledOnce()
    expect(router.currentRoute.value.name).toBe('me-articles')
  })

  it.each([
    ['摘要', '新摘要'],
    ['状态', '0'],
    ['分类', '2'],
  ])('用户修改%s后离开会要求确认', async (label, value) => {
    vi.mocked(publicApi.articles).mockResolvedValue({
      articles: { items: [], page: 1, pageSize: 1, total: 0, totalPages: 0 },
      categories: [...categories, { id: 2, name: '技术' }],
    })
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/new')
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText(label), value)

    await router.push('/me/articles')

    expect(router.currentRoute.value.name).toBe('editor-new')
    expect(confirmation).toHaveBeenCalledOnce()
  })

  it('即使用户把字段改回原值仍保留未保存提醒', async () => {
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11')
    await screen.findByDisplayValue('文章 11')
    await fireEvent.update(screen.getByLabelText('标题'), '临时值')
    await fireEvent.update(screen.getByLabelText('标题'), '文章 11')
    await router.push('/me/articles')

    expect(router.currentRoute.value.name).toBe('editor-edit')
    expect(confirmation).toHaveBeenCalledOnce()
  })

  it('保存失败保留表单并允许重试，成功跳转不再询问离开', async () => {
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    vi.mocked(articleApi.update).mockRejectedValueOnce(new AppError('临时保存失败', 'TEMPORARY'))
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11', { realEditor: true })
    await screen.findByDisplayValue('文章 11')
    await fireEvent.update(screen.getByLabelText('标题'), '保留这次修改')
    const editor = document.querySelector('.editor-content')
    if (!(editor instanceof HTMLElement)) throw new Error('TipTap 编辑器未渲染')
    editor.innerHTML = '<p>失败后仍保留的正文</p>'
    await fireEvent.input(editor)
    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))

    expect(await screen.findByText('临时保存失败')).toBeTruthy()
    expect(getFormField('标题').value).toBe('保留这次修改')
    expect(editor.innerHTML).toBe('<p>失败后仍保留的正文</p>')
    await router.push('/me/articles')
    expect(router.currentRoute.value.name).toBe('editor-edit')
    expect(confirmation).toHaveBeenCalledOnce()

    vi.mocked(articleApi.update).mockResolvedValueOnce(article(11, '保留这次修改'))
    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))
    await waitFor(() => {
      expect(router.currentRoute.value.name).toBe('me-articles')
    })
    expect(confirmation).toHaveBeenCalledOnce()
    expect(articleApi.update).toHaveBeenCalledTimes(2)
  })

  it('真实 TipTap 编辑保存成功后不弹未保存确认并进入我的文章', async () => {
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11', { realEditor: true })
    await screen.findByDisplayValue('文章 11')
    await waitFor(() => {
      expect(document.querySelector('.editor-content')).not.toBeNull()
    })

    const editor = document.querySelector('.editor-content')
    if (!(editor instanceof HTMLElement)) throw new Error('TipTap 编辑器未渲染')
    editor.innerHTML = '<p>文章 11 修改后的正文</p>'
    await fireEvent.input(editor)
    await fireEvent.click(getButton(/保存文章/))

    await waitFor(() => {
      expect(router.currentRoute.value.name).toBe('me-articles')
    })
    expect(confirmation).not.toHaveBeenCalled()
    expect(articleApi.update).toHaveBeenCalledWith(11, {
      title: '文章 11',
      content: '<p>文章 11 修改后的正文</p>',
      summary: '文章 11 的摘要',
      coverImage: '/uploads/images/11.png',
      categoryId: 1,
      status: 1,
    })
  })

  it('真实 TipTap 新建保存成功后不弹未保存确认且不会重复创建', async () => {
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/new', { realEditor: true })
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText('标题'), '新文章标题')

    const editor = document.querySelector('.editor-content')
    if (!(editor instanceof HTMLElement)) throw new Error('TipTap 编辑器未渲染')
    editor.innerHTML = '<p>新文章正文</p>'
    await fireEvent.input(editor)

    await fireEvent.click(getButton(/保存文章/))

    await waitFor(() => {
      expect(router.currentRoute.value.name).toBe('me-articles')
    })
    expect(confirmation).not.toHaveBeenCalled()
    expect(articleApi.create).toHaveBeenCalledOnce()
  })

  it('新建写入成功但目标异步路由失败时保留已保存状态并只重试跳转', async () => {
    let shouldFailLoad = true
    const articlesRouteLoader: ArticlesRouteLoader = vi.fn(() =>
      shouldFailLoad
        ? Promise.reject(new Error('我的文章页面 chunk 加载失败'))
        : defaultArticlesRouteLoader(),
    )
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router, container } = await mountEditor('/editor/new', { articlesRouteLoader })
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText('标题'), '已成功写入的新文章')
    await fireEvent.update(screen.getByLabelText('文章正文编辑器'), '<p>新正文</p>')

    await fireEvent.click(getButton(/保存文章/))

    expect(await screen.findByText('文章已保存，但无法打开我的文章。请重试跳转。')).toBeTruthy()
    expect(router.currentRoute.value.name).toBe('editor-new')
    expect(articleApi.create).toHaveBeenCalledOnce()
    expect(getButton(/保存/).disabled).toBe(true)
    expect(getFormField('标题').disabled).toBe(true)

    const form = container.querySelector('form')
    if (!form) throw new Error('EditorView 未渲染表单')
    await fireEvent.submit(form)
    expect(articleApi.create).toHaveBeenCalledOnce()

    shouldFailLoad = false
    await fireEvent.click(getButton('重试跳转'))

    expect(await screen.findByText('我的文章')).toBeTruthy()
    expect(router.currentRoute.value.name).toBe('me-articles')
    expect(articlesRouteLoader).toHaveBeenCalledTimes(2)
    expect(articleApi.create).toHaveBeenCalledOnce()
    expect(confirmation).not.toHaveBeenCalled()
  })

  it('编辑写入成功但目标守卫取消时只重试跳转', async () => {
    let blockArticlesRoute = true
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11', {
      blockArticlesRoute: () => blockArticlesRoute,
    })
    await screen.findByDisplayValue('文章 11')

    await fireEvent.click(getButton(/保存文章/))

    expect(await screen.findByText('文章已保存，但无法打开我的文章。请重试跳转。')).toBeTruthy()
    expect(router.currentRoute.value.name).toBe('editor-edit')
    expect(articleApi.update).toHaveBeenCalledOnce()
    expect(getButton(/保存/).disabled).toBe(true)

    blockArticlesRoute = false
    await fireEvent.click(getButton('重试跳转'))

    expect(await screen.findByText('我的文章')).toBeTruthy()
    expect(articleApi.update).toHaveBeenCalledOnce()
    expect(confirmation).not.toHaveBeenCalled()
  })

  it('跳转失败后的已保存状态可通过其他站点路由离开', async () => {
    const articlesRouteLoader: ArticlesRouteLoader = () =>
      Promise.reject(new Error('我的文章页面 chunk 加载失败'))
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/new', { articlesRouteLoader })
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText('标题'), '已写入')
    await fireEvent.update(screen.getByLabelText('文章正文编辑器'), '<p>正文</p>')
    await fireEvent.click(getButton(/保存文章/))
    expect(await screen.findByText('文章已保存，但无法打开我的文章。请重试跳转。')).toBeTruthy()

    await router.push('/outside')

    expect(router.currentRoute.value.name).toBe('outside')
    expect(await screen.findByText('站点其他页面')).toBeTruthy()
    expect(screen.queryByText('文章已保存，但无法打开我的文章。请重试跳转。')).toBeNull()
    expect(confirmation).not.toHaveBeenCalled()
    expect(articleApi.create).toHaveBeenCalledOnce()
  })

  it('组件离开后迟到的路由加载失败不写入其他页面状态', async () => {
    const pendingArticlesRoute = deferred<{ default: Component }>()
    const articlesRouteLoader: ArticlesRouteLoader = vi.fn(() => pendingArticlesRoute.promise)
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { router } = await mountEditor('/editor/new', { articlesRouteLoader })
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText('标题'), '已写入')
    await fireEvent.update(screen.getByLabelText('文章正文编辑器'), '<p>正文</p>')
    await fireEvent.click(getButton(/保存文章/))
    await waitFor(() => {
      expect(articlesRouteLoader).toHaveBeenCalledOnce()
    })

    const routeError = deferred<unknown>()
    router.onError((error) => {
      routeError.resolve(error)
    })
    await router.push('/outside')
    expect(router.currentRoute.value.name).toBe('outside')

    pendingArticlesRoute.reject(new Error('卸载后迟到的 chunk 加载失败'))
    await routeError.promise
    await Promise.resolve()
    await Promise.resolve()

    expect(await screen.findByText('站点其他页面')).toBeTruthy()
    expect(screen.queryByText('文章已保存，但无法打开我的文章。请重试跳转。')).toBeNull()
    expect(confirmation).not.toHaveBeenCalled()
    expect(articleApi.create).toHaveBeenCalledOnce()
  })

  it('保存期间阻止重复提交和路由离开，成功后释放锁并跳转', async () => {
    const pendingSave = deferred<Article>()
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    vi.mocked(articleApi.update).mockReturnValue(pendingSave.promise)
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { router, container } = await mountEditor('/editor/11')
    await screen.findByDisplayValue('文章 11')
    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))
    expect(screen.getByRole('button', { name: /保存中/ })).toBeTruthy()
    const form = container.querySelector('form')
    if (!form) throw new Error('EditorView 未渲染表单')
    await fireEvent.submit(form)
    expect(articleApi.update).toHaveBeenCalledTimes(1)

    await router.push('/me/articles')
    expect(router.currentRoute.value.name).toBe('editor-edit')
    expect(screen.getByText('文章正在保存，请稍后再离开')).toBeTruthy()
    expect(confirmation).not.toHaveBeenCalled()

    pendingSave.resolve(article(11, '文章 11'))
    await waitFor(() => {
      expect(router.currentRoute.value.name).toBe('me-articles')
    })
    expect(confirmation).not.toHaveBeenCalled()
  })

  it('上传中禁用保存并要求离开确认', async () => {
    vi.mocked(publicApi.articles).mockResolvedValue({
      articles: { items: [], page: 1, pageSize: 1, total: 0, totalPages: 0 },
      categories,
    })
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/new')
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.click(screen.getByRole('button', { name: '模拟上传中' }))

    expect(getButton(/保存文章/).disabled).toBe(true)
    await router.push('/me/articles')
    expect(router.currentRoute.value.name).toBe('editor-new')
    expect(confirmation).toHaveBeenCalledOnce()
    expect(articleApi.create).not.toHaveBeenCalled()
  })

  it('真实 TipTap 切换目标后没有旧文章的撤销历史', async () => {
    vi.mocked(publicApi.article).mockImplementation((id) =>
      Promise.resolve({
        article: article(id, `文章 ${id}`),
        comments: [],
      }),
    )
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11', { realEditor: true })
    await waitFor(() => {
      expect(document.querySelector('.editor-content')).not.toBeNull()
    })
    const editor = document.querySelector('.editor-content') as HTMLElement
    editor.innerHTML = '<p>文章 11 修改后的正文</p>'
    await fireEvent.input(editor)

    await waitFor(() => {
      expect(getButton('撤销').disabled).toBe(false)
    })
    await router.push('/editor/22')
    expect(router.currentRoute.value.fullPath).toBe('/editor/11')
    expect(confirmation).toHaveBeenCalledOnce()
    expect(getButton('撤销').disabled).toBe(false)

    confirmation.mockReturnValue(true)
    await router.push('/editor/22')

    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    expect(getFormField('标题').value).toBe('文章 22')
    await waitFor(() => {
      expect(getButton('撤销').disabled).toBe(true)
    })
  })

  it('上传中确认切换后忽略旧会话迟到图片，不插入新文章', async () => {
    const pendingUpload = deferred<UploadResult>()
    vi.mocked(uploadApi.image).mockReturnValue(pendingUpload.promise)
    vi.mocked(publicApi.article).mockImplementation((id) =>
      Promise.resolve({
        article: article(id, `文章 ${id}`),
        comments: [],
      }),
    )
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { router } = await mountEditor('/editor/11', { realEditor: true })
    await waitFor(() => {
      expect(document.querySelector('.editor-content')).not.toBeNull()
    })

    const imageInput = document.querySelector('input[accept*="image/"]')
    if (!(imageInput instanceof HTMLInputElement)) throw new Error('图片上传输入框未渲染')
    Object.defineProperty(imageInput, 'files', {
      configurable: true,
      value: [new File(['image'], 'old-article.png', { type: 'image/png' })],
    })
    await fireEvent.change(imageInput)
    await waitFor(() => {
      expect(getButton(/保存文章/).disabled).toBe(true)
    })

    await router.push('/editor/22')
    expect(confirmation).toHaveBeenCalledOnce()
    expect(await screen.findByDisplayValue('文章 22')).toBeTruthy()
    await waitFor(() => {
      const editorContent = document.querySelector('.editor-content')
      if (!editorContent) throw new Error('新文章 TipTap 编辑器尚未就绪')
      expect(editorContent.textContent).toContain('文章 22 的正文')
    })

    pendingUpload.resolve({
      storedName: 'late-image.png',
      originalName: 'old-article.png',
      url: '/uploads/images/late-image.png',
      contentType: 'image/png',
      size: 8,
    })
    await waitFor(() => {
      const editorContent = document.querySelector('.editor-content')
      if (!editorContent) throw new Error('新文章 TipTap 编辑器已卸载')
      expect(editorContent.querySelector('img')).toBeNull()
      expect(editorContent.textContent).toContain('文章 22 的正文')
    })
  })

  it('同一文章的查询和 hash 变化不重载也不清空修改', async () => {
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    const confirmation = vi.spyOn(window, 'confirm').mockReturnValue(false)
    const { router } = await mountEditor('/editor/11')
    await screen.findByDisplayValue('文章 11')
    await fireEvent.update(screen.getByLabelText('标题'), '保留的修改')

    await router.push('/editor/11?tab=preview#body')

    expect(router.currentRoute.value.fullPath).toBe('/editor/11?tab=preview#body')
    expect(getFormField('标题').value).toBe('保留的修改')
    expect(publicApi.article).toHaveBeenCalledTimes(1)
    expect(confirmation).not.toHaveBeenCalled()
  })

  it('离开后加载响应才返回时不再改写目标页', async () => {
    const pending = deferred<{ article: Article; comments: [] }>()
    vi.mocked(publicApi.article).mockReturnValue(pending.promise)
    const { router } = await mountEditor('/editor/11')
    await waitFor(() => {
      expect(publicApi.article).toHaveBeenCalledWith(11)
    })

    await router.push('/me/articles')
    pending.resolve({ article: article(11, '迟到的详情'), comments: [] })

    await waitFor(() => {
      expect(router.currentRoute.value.name).toBe('me-articles')
    })
    expect(screen.getByText('我的文章')).toBeTruthy()
    expect(articleApi.update).not.toHaveBeenCalled()
  })

  it('文章详情网络或 404 错误均不能触发保存', async () => {
    for (const failure of [new Error('网络断开'), new AppError('文章不存在', 'NOT_FOUND')]) {
      vi.mocked(publicApi.article).mockRejectedValueOnce(failure)
      const view = await mountEditor('/editor/11')
      const expectedMessage = failure instanceof AppError ? failure.message : '编辑器加载失败'
      expect(await screen.findByText(expectedMessage)).toBeTruthy()
      expect(screen.queryByRole('button', { name: /保存文章/ })).toBeNull()
      expect(articleApi.update).not.toHaveBeenCalled()
      view.unmount()
    }
  })

  it('无分类时显示字段错误，预览仍经 DOMPurify 清洗', async () => {
    vi.mocked(publicApi.articles).mockResolvedValue({
      articles: { items: [], page: 1, pageSize: 1, total: 0, totalPages: 0 },
      categories: [],
    })
    vi.mocked(publicApi.article).mockResolvedValue({
      article: { ...article(11, '含危险内容'), content: '<p>保留</p><script>alert(1)</script>' },
      comments: [],
    })
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { router } = await mountEditor('/editor/new')
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText('标题'), '缺少分类')
    await fireEvent.update(screen.getByLabelText('文章正文编辑器'), '<p>正文</p>')
    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))
    expect(await screen.findByText('请选择文章分类')).toBeTruthy()
    expect(articleApi.create).not.toHaveBeenCalled()

    await router.push('/editor/11')
    await screen.findByDisplayValue('含危险内容')
    await fireEvent.click(screen.getByRole('button', { name: /预览/ }))
    expect(document.querySelector('.preview-body script')).toBeNull()
    expect(document.querySelector('.preview-body')?.textContent).toContain('保留')
  })

  it('预览区点击受管附件链接应拦截并走 JWT Blob 下载而非裸跳 API', async () => {
    vi.mocked(publicApi.article).mockResolvedValue({
      article: {
        ...article(11, '含附件文章'),
        content: '<p><a href="/api/files/demo-uuid.pdf/download">下载附件：讲义.pdf</a></p>',
      },
      comments: [],
    })
    vi.mocked(mediaApi.downloadAttachment).mockResolvedValueOnce('讲义.pdf')

    await mountEditor('/editor/11')
    await screen.findByDisplayValue('含附件文章')
    await fireEvent.click(screen.getByRole('button', { name: /预览/ }))

    const link = screen.getByRole('link', { name: '下载附件：讲义.pdf' })
    const clickEvent = new MouseEvent('click', { bubbles: true, cancelable: true })
    link.dispatchEvent(clickEvent)

    expect(clickEvent.defaultPrevented).toBe(true)
    await waitFor(() => {
      expect(mediaApi.downloadAttachment).toHaveBeenCalledWith('demo-uuid.pdf', '讲义.pdf')
      expect(screen.getByText('附件「讲义.pdf」已开始下载')).toBeTruthy()
    })
  })

  it('内容必填校验阻止空正文创建', async () => {
    const { router } = await mountEditor('/editor/new')
    await screen.findByRole('heading', { name: '写一篇新文章' })
    await fireEvent.update(screen.getByLabelText('标题'), '有标题')
    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))

    expect(await screen.findByText('请输入文章正文')).toBeTruthy()
    expect(articleApi.create).not.toHaveBeenCalled()
    expect(router.currentRoute.value.name).toBe('editor-new')
  })

  it('保存响应在组件卸载后返回时不触发跳转', async () => {
    const pendingSave = deferred<Article>()
    vi.mocked(publicApi.article).mockResolvedValue({
      article: article(11, '文章 11'),
      comments: [],
    })
    vi.mocked(articleApi.update).mockReturnValue(pendingSave.promise)
    const mounted = await mountEditor('/editor/11')
    const { router } = mounted
    await screen.findByDisplayValue('文章 11')
    const push = vi.spyOn(router, 'push')
    await fireEvent.click(screen.getByRole('button', { name: /保存文章/ }))
    expect(articleApi.update).toHaveBeenCalledOnce()

    mounted.unmount()
    pendingSave.resolve(article(11, '已保存'))
    await pendingSave.promise
    await Promise.resolve()
    expect(push.mock.calls).toEqual([])
  })
})
