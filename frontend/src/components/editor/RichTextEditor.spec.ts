import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { uploadApi } from '@/api/blog'
import type { UploadResult } from '@/api/types'
import RichTextEditor from './RichTextEditor.vue'

vi.mock('@/api/blog', () => ({
  uploadApi: {
    image: vi.fn(),
    file: vi.fn(),
  },
}))

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise
    reject = rejectPromise
  })
  return { promise, resolve, reject }
}

function uploadedResult(url: string, originalName = '内容.png'): UploadResult {
  return {
    storedName: 'stored-file',
    originalName,
    url,
    contentType: 'image/png',
    size: 20,
  }
}

async function chooseFile(input: HTMLInputElement) {
  Object.defineProperty(input, 'files', {
    configurable: true,
    value: [new File(['content'], 'sample.png', { type: 'image/png' })],
  })
  input.dispatchEvent(new Event('change', { bubbles: true }))
  await flushPromises()
}

describe('RichTextEditor 会话与上传状态', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('禁用时关闭 TipTap 编辑能力和上传入口', async () => {
    const wrapper = mount(RichTextEditor, {
      props: { modelValue: '<p>正文</p>', disabled: true },
    })
    await flushPromises()

    expect(wrapper.get('[contenteditable]').attributes('contenteditable')).toBe('false')
    expect(wrapper.get('button[title="上传图片"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('button[title="上传附件"]').attributes('disabled')).toBeDefined()
  })

  it('仅切换禁用状态不发送正文更新、不改变正文或撤销历史', async () => {
    const wrapper = mount(RichTextEditor, { props: { modelValue: '<p>已保存正文</p>' } })
    await flushPromises()
    const originalContent = wrapper.get('.editor-content').element.innerHTML
    const originalUpdates = wrapper.emitted('update:modelValue')?.length ?? 0

    await wrapper.setProps({ disabled: true })
    await flushPromises()
    expect(wrapper.get('[contenteditable]').attributes('contenteditable')).toBe('false')

    await wrapper.setProps({ disabled: false })
    await flushPromises()

    expect(wrapper.get('[contenteditable]').attributes('contenteditable')).toBe('true')
    expect(wrapper.get('.editor-content').element.innerHTML).toBe(originalContent)
    expect(wrapper.emitted('update:modelValue')?.length ?? 0).toBe(originalUpdates)
    expect(wrapper.get('button[title="撤销"]').attributes('disabled')).toBeDefined()
  })

  it('同一会话只允许一个图片上传，完成后通知父级释放上传锁', async () => {
    const pending = deferred<UploadResult>()
    vi.mocked(uploadApi.image).mockReturnValue(pending.promise)
    const wrapper = mount(RichTextEditor, { props: { modelValue: '<p>正文</p>' } })
    await flushPromises()

    await chooseFile(wrapper.get('input[accept*="image/"]').element as HTMLInputElement)
    expect(wrapper.emitted('uploading-change')).toEqual([[true]])
    expect(wrapper.get('button[title="上传图片"]').attributes('disabled')).toBeDefined()
    await chooseFile(wrapper.get('input[accept*="image/"]').element as HTMLInputElement)
    expect(uploadApi.image).toHaveBeenCalledTimes(1)

    pending.resolve(uploadedResult('/uploads/images/one.png'))
    await flushPromises()

    expect(wrapper.find('img[src="/uploads/images/one.png"]').exists()).toBe(true)
    expect(wrapper.emitted('update:modelValue')).toHaveLength(1)
    expect(wrapper.emitted('update:modelValue')?.[0]?.[0]).toContain(
      'src="/uploads/images/one.png"',
    )
    expect(wrapper.emitted('uploading-change')).toEqual([[true], [false]])
  })

  it('组件卸载后忽略迟到的图片上传结果', async () => {
    const pending = deferred<UploadResult>()
    vi.mocked(uploadApi.image).mockReturnValue(pending.promise)
    const wrapper = mount(RichTextEditor, { props: { modelValue: '<p>文章 A</p>' } })
    await flushPromises()

    await chooseFile(wrapper.get('input[accept*="image/"]').element as HTMLInputElement)
    const uploadingEvents = wrapper.emitted('uploading-change')
    expect(uploadingEvents).toEqual([[true]])
    wrapper.unmount()
    pending.resolve(uploadedResult('/uploads/images/late.png'))
    await flushPromises()

    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    expect(uploadingEvents).toEqual([[true]])
  })

  it('附件成功时插入安全显示名，失败时显示可读错误', async () => {
    vi.mocked(uploadApi.file)
      .mockResolvedValueOnce(uploadedResult('/uploads/files/a.pdf', '<报告&".pdf'))
      .mockRejectedValueOnce(new Error('网络不可用'))
    const wrapper = mount(RichTextEditor, { props: { modelValue: '<p>正文</p>' } })
    await flushPromises()

    await chooseFile(wrapper.get('input:not([accept])').element as HTMLInputElement)
    await flushPromises()
    expect(wrapper.get('a[href="/uploads/files/a.pdf"]').text()).toBe('下载附件：报告.pdf')
    expect(wrapper.emitted('update:modelValue')?.[0]?.[0]).toContain('href="/uploads/files/a.pdf"')

    const errorLog = vi.spyOn(console, 'error').mockImplementation(() => {})
    await chooseFile(wrapper.get('input:not([accept])').element as HTMLInputElement)
    await flushPromises()
    expect(wrapper.text()).toContain('附件上传失败')
    expect(errorLog).toHaveBeenCalledOnce()
  })

  it('图片上传失败时保留正文并显示错误', async () => {
    vi.mocked(uploadApi.image).mockRejectedValue(new Error('网络不可用'))
    const errorLog = vi.spyOn(console, 'error').mockImplementation(() => {})
    const wrapper = mount(RichTextEditor, { props: { modelValue: '<p>原正文</p>' } })
    await flushPromises()

    await chooseFile(wrapper.get('input[accept*="image/"]').element as HTMLInputElement)
    await flushPromises()

    expect(wrapper.get('.editor-content').text()).toBe('原正文')
    expect(wrapper.text()).toContain('图片上传失败')
    expect(wrapper.emitted('uploading-change')).toEqual([[true], [false]])
    expect(errorLog).toHaveBeenCalledOnce()
  })
})
