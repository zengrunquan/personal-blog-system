<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
  onBeforeRouteLeave,
  onBeforeRouteUpdate,
  isNavigationFailure,
  useRoute,
  useRouter,
  type RouteLocationNormalized,
} from 'vue-router'
import { Eye, Save } from 'lucide-vue-next'
import DOMPurify from 'dompurify'
import { articleApi, mediaApi, publicApi } from '@/api/blog'
import type { Article, Category } from '@/api/types'
import { AppError } from '@/api/types'
import PageState from '@/components/common/PageState.vue'
import RichTextEditor from '@/components/editor/RichTextEditor.vue'
import { extractManagedAttachmentFileName } from '@/utils/download'

type ArticleForm = Pick<
  Article,
  'title' | 'content' | 'summary' | 'coverImage' | 'categoryId' | 'status'
>

type EditorTarget =
  | { kind: 'new'; key: 'new' }
  | { kind: 'edit'; key: `edit:${number}`; id: number }
  | { kind: 'invalid'; key: string }

function resolveTarget(
  location: Pick<RouteLocationNormalized, 'name' | 'params' | 'path'>,
): EditorTarget {
  if (location.name === 'editor-new') return { kind: 'new', key: 'new' }
  if (location.name !== 'editor-edit') return { kind: 'invalid', key: `invalid:${location.path}` }

  const rawId = location.params.id
  if (typeof rawId !== 'string' || !/^\d+$/.test(rawId))
    return { kind: 'invalid', key: `invalid:${location.path}` }

  const id = Number(rawId)
  if (!Number.isSafeInteger(id) || id <= 0 || id > 2147483647)
    return { kind: 'invalid', key: `invalid:${location.path}` }

  return { kind: 'edit', key: `edit:${id}`, id }
}

function emptyForm(): ArticleForm {
  return {
    title: '',
    content: '<p></p>',
    summary: '',
    coverImage: '',
    categoryId: 0,
    status: 1,
  }
}

const route = useRoute()
const router = useRouter()
const target = computed(() => resolveTarget(route))
const form = reactive<ArticleForm>(emptyForm())
const categories = ref<Category[]>([])
const loadState = ref<'loading' | 'ready' | 'error'>('loading')
const loadError = ref('')
const saveError = ref('')
const navigationError = ref('')
const fieldErrors = ref<Record<string, string>>({})
const preview = ref(false)
const dirty = ref(false)
const busy = ref(false)
const saved = ref(false)
const savedArticleId = ref<number | null>(null)
const navigationBusy = ref(false)
const uploading = ref(false)
const previewDownloading = ref('')
const previewDownloadMessage = ref('')
const previewDownloadError = ref('')
const sessionId = ref(0)
const loadedTargetKey = ref<string | null>(null)
const safePreview = computed(() => DOMPurify.sanitize(form.content))
const ready = computed(
  () => loadState.value === 'ready' && loadedTargetKey.value === target.value.key,
)
const canEdit = computed(() => ready.value && !busy.value && !saved.value)
const canSave = computed(() => canEdit.value && !uploading.value)
const formError = computed(() => saveError.value)

let requestId = 0
let disposed = false

function isCurrentSession(id: number, expectedTarget: EditorTarget): boolean {
  return (
    !disposed &&
    requestId === id &&
    sessionId.value === id &&
    target.value.key === expectedTarget.key
  )
}

function resetSession(): void {
  Object.assign(form, emptyForm())
  categories.value = []
  loadError.value = ''
  saveError.value = ''
  navigationError.value = ''
  saved.value = false
  savedArticleId.value = null
  navigationBusy.value = false
  fieldErrors.value = {}
  preview.value = false
  dirty.value = false
  uploading.value = false
  previewDownloading.value = ''
  previewDownloadMessage.value = ''
  previewDownloadError.value = ''
  loadedTargetKey.value = null
}

function startLoad(expectedTarget: EditorTarget): void {
  const id = ++requestId
  sessionId.value = id
  resetSession()

  if (expectedTarget.kind === 'invalid') {
    loadState.value = 'error'
    loadError.value = '文章地址无效，无法加载编辑目标'
    return
  }

  loadState.value = 'loading'
  void load(id, expectedTarget)
}

async function load(id: number, expectedTarget: Exclude<EditorTarget, { kind: 'invalid' }>) {
  try {
    const list = await publicApi.articles({ page: 1, pageSize: 1 })
    if (!isCurrentSession(id, expectedTarget)) return

    let nextForm = emptyForm()
    if (expectedTarget.kind === 'edit') {
      const data = await publicApi.article(expectedTarget.id)
      if (!isCurrentSession(id, expectedTarget)) return
      if (data.article.id !== expectedTarget.id)
        throw new AppError('文章详情与当前编辑目标不一致，请重新加载', 'ARTICLE_TARGET_MISMATCH')

      nextForm = {
        title: data.article.title,
        content: data.article.content,
        summary: data.article.summary ?? '',
        coverImage: data.article.coverImage ?? '',
        categoryId: data.article.categoryId,
        status: data.article.status,
      }
    } else {
      nextForm.categoryId = list.categories[0]?.id ?? 0
    }

    if (!isCurrentSession(id, expectedTarget)) return
    categories.value = list.categories
    Object.assign(form, nextForm)
    loadedTargetKey.value = expectedTarget.key
    loadState.value = 'ready'
  } catch (caught) {
    if (!isCurrentSession(id, expectedTarget)) return
    loadError.value = caught instanceof AppError ? caught.message : '编辑器加载失败'
    loadState.value = 'error'
    console.error(`[DEBUG] ${new Date().toISOString()} [EditorView.load] 加载失败`, caught)
  }
}

function retryLoad(): void {
  startLoad(target.value)
}

function markDirty(): void {
  if (!canEdit.value) return
  dirty.value = true
  saveError.value = ''
  navigationError.value = ''
}

function allowNavigation(): boolean {
  if (busy.value) {
    navigationError.value = '文章正在保存，请稍后再离开'
    return false
  }
  if (dirty.value || uploading.value)
    return window.confirm('有未保存的修改，离开将丢失这些内容。确定离开吗？')
  return true
}

onBeforeRouteUpdate((to, from) => {
  if (resolveTarget(to).key === resolveTarget(from).key) return true
  return allowNavigation()
})

onBeforeRouteLeave(() => allowNavigation())

async function submit(): Promise<void> {
  if (uploading.value) {
    saveError.value = '上传尚未完成，请等待上传结束后再保存'
    return
  }
  if (!canEdit.value) {
    return
  }

  saveError.value = ''
  navigationError.value = ''
  fieldErrors.value = {}
  if (!form.title.trim()) {
    fieldErrors.value.title = '请输入文章标题'
    return
  }
  if (!form.categoryId) {
    fieldErrors.value.categoryId = '请选择文章分类'
    return
  }
  if (!form.content || form.content === '<p></p>') {
    fieldErrors.value.content = '请输入文章正文'
    return
  }

  const saveTarget = target.value
  const saveSession = sessionId.value
  if (!ready.value || loadedTargetKey.value !== saveTarget.key || saveTarget.kind === 'invalid')
    return

  const payload: ArticleForm = { ...form }
  busy.value = true
  let savedArticle: Article | null = null
  try {
    if (saveTarget.kind === 'edit') savedArticle = await articleApi.update(saveTarget.id, payload)
    else savedArticle = await articleApi.create(payload)
  } catch (caught) {
    if (isCurrentSession(saveSession, saveTarget)) {
      if (caught instanceof AppError) {
        saveError.value = caught.message
        fieldErrors.value = caught.fieldErrors ?? {}
      } else saveError.value = '文章保存失败'
      console.error(`[DEBUG] ${new Date().toISOString()} [EditorView.submit] 保存失败`, caught)
    }
  } finally {
    if (sessionId.value === saveSession) busy.value = false
  }

  if (!savedArticle || !isCurrentSession(saveSession, saveTarget)) return
  savedArticleId.value = savedArticle.id ?? (saveTarget.kind === 'edit' ? saveTarget.id : null)
  saved.value = true
  dirty.value = false
  await navigateToArticles(saveSession, saveTarget)
}

async function navigateToArticles(saveSession: number, saveTarget: EditorTarget): Promise<void> {
  if (!saved.value || navigationBusy.value || !isCurrentSession(saveSession, saveTarget)) {
    return
  }

  navigationError.value = ''
  navigationBusy.value = true
  try {
    const failure = await router.push({ name: 'me-articles' })
    if (!isCurrentSession(saveSession, saveTarget)) return
    if (failure && isNavigationFailure(failure)) {
      navigationError.value = '文章已保存，但无法打开我的文章。请重试跳转。'
      console.error(
        `[DEBUG] ${new Date().toISOString()} [EditorView.navigateToArticles] 路由未完成`,
        { articleId: savedArticleId.value, error: failure },
      )
    }
  } catch (caught) {
    if (!isCurrentSession(saveSession, saveTarget)) return
    navigationError.value = '文章已保存，但无法打开我的文章。请重试跳转。'
    console.error(`[DEBUG] ${new Date().toISOString()} [EditorView.navigateToArticles] 跳转失败`, {
      articleId: savedArticleId.value,
      error: caught,
    })
  } finally {
    if (isCurrentSession(saveSession, saveTarget)) navigationBusy.value = false
  }
}

async function retryNavigation(): Promise<void> {
  await navigateToArticles(sessionId.value, target.value)
}

const editorUploadHandler = computed(() => {
  const editorSession = sessionId.value
  return (value: boolean) => {
    if (editorSession === sessionId.value && ready.value) uploading.value = value
  }
})

async function handlePreviewBodyClick(event: MouseEvent): Promise<void> {
  const targetEl = event.target
  if (!(targetEl instanceof Element)) return
  const link = targetEl.closest('a')
  if (!link) return

  const fileName = extractManagedAttachmentFileName(link.getAttribute('href'))
  if (!fileName) return

  // 编辑器预览区同样拦截受管附件链接，走携带 JWT 的 Blob 下载，避免裸跳 API 返回 401 JSON。
  event.preventDefault()
  if (previewDownloading.value) return

  const downloadSession = sessionId.value
  const downloadTarget = target.value
  const fallbackName = link.textContent?.replace(/^下载附件：/, '').trim() || fileName
  previewDownloading.value = fileName
  previewDownloadMessage.value = ''
  previewDownloadError.value = ''
  try {
    const savedName = await mediaApi.downloadAttachment(fileName, fallbackName)
    if (!isCurrentSession(downloadSession, downloadTarget)) return
    previewDownloadMessage.value = `附件「${savedName}」已开始下载`
  } catch (caught) {
    if (!isCurrentSession(downloadSession, downloadTarget)) return
    previewDownloadError.value =
      caught instanceof AppError ? caught.message : '附件下载失败，请稍后重试'
    console.error(
      `[DEBUG] ${new Date().toISOString()} [EditorView.handlePreviewBodyClick] 预览附件下载失败`,
      caught,
    )
  } finally {
    if (isCurrentSession(downloadSession, downloadTarget)) {
      previewDownloading.value = ''
    }
  }
}

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  if (saved.value || (!dirty.value && !uploading.value && !busy.value)) return
  event.preventDefault()
}

watch(
  () => target.value.key,
  () => {
    startLoad(target.value)
  },
  { immediate: true },
)

onMounted(() => {
  window.addEventListener('beforeunload', handleBeforeUnload)
})
onBeforeUnmount(() => {
  disposed = true
  requestId += 1
  window.removeEventListener('beforeunload', handleBeforeUnload)
})
</script>

<template>
  <section class="page-container editor-page page-section">
    <PageState v-if="loadState === 'loading'" type="loading" />
    <PageState
      v-else-if="loadState === 'error'"
      type="error"
      :message="loadError"
      @retry="retryLoad"
    />
    <form v-else-if="ready" class="editor-paper editor-form" @submit.prevent="submit">
      <header class="editor-header">
        <div>
          <p class="page-kicker">{{ target.kind === 'edit' ? 'Revise' : 'New story' }}</p>
          <h1>{{ target.kind === 'edit' ? '编辑文章' : '写一篇新文章' }}</h1>
        </div>
        <div class="editor-actions">
          <button class="button" type="button" :disabled="!canEdit" @click="preview = !preview">
            <Eye :size="17" />{{ preview ? '返回编辑' : '预览' }}</button
          ><button class="button button--primary" type="submit" :disabled="!canSave">
            <Save :size="17" />{{ busy ? '保存中…' : saved ? '文章已保存' : '保存文章' }}
          </button>
        </div>
      </header>
      <div v-show="!preview" class="editor-fields">
        <div class="form-field">
          <label for="title">标题</label
          ><input
            id="title"
            v-model="form.title"
            class="form-control title-input"
            maxlength="200"
            placeholder="给这篇文章一个清楚的标题"
            :disabled="!canEdit"
            @input="markDirty"
          />
          <p v-if="fieldErrors.title" class="field-error">{{ fieldErrors.title }}</p>
        </div>
        <div class="editor-meta-grid">
          <div class="form-field">
            <label for="category">分类</label
            ><select
              id="category"
              v-model="form.categoryId"
              class="form-control"
              :disabled="!canEdit"
              @change="markDirty"
            >
              <option v-for="category in categories" :key="category.id" :value="category.id">
                {{ category.name }}
              </option>
            </select>
            <p v-if="fieldErrors.categoryId" class="field-error">{{ fieldErrors.categoryId }}</p>
          </div>
          <div class="form-field">
            <label for="status">状态</label
            ><select
              id="status"
              v-model="form.status"
              class="form-control"
              :disabled="!canEdit"
              @change="markDirty"
            >
              <option :value="1">发布</option>
              <option :value="0">草稿</option>
            </select>
          </div>
        </div>
        <div class="form-field">
          <label for="summary">摘要</label
          ><textarea
            id="summary"
            v-model="form.summary"
            class="form-control"
            maxlength="500"
            placeholder="留空时将从正文自动生成"
            :disabled="!canEdit"
            @input="markDirty"
          ></textarea>
        </div>
        <div class="form-field">
          <span class="field-label">正文</span>
          <RichTextEditor
            :key="sessionId"
            v-model="form.content"
            :disabled="!canEdit"
            @update:model-value="markDirty"
            @uploading-change="editorUploadHandler"
          />
          <p v-if="fieldErrors.content" class="field-error">{{ fieldErrors.content }}</p>
        </div>
      </div>
      <article v-if="preview" class="preview-paper">
        <p class="page-kicker">
          {{ categories.find((item) => item.id === form.categoryId)?.name || '未分类' }}
        </p>
        <h1>{{ form.title || '未命名文章' }}</h1>
        <p v-if="form.summary" class="preview-summary">{{ form.summary }}</p>
        <p v-if="previewDownloading" class="preview-download-status" role="status">
          正在下载受保护附件…
        </p>
        <p
          v-else-if="previewDownloadMessage"
          class="form-success preview-download-status"
          role="status"
        >
          {{ previewDownloadMessage }}
        </p>
        <p v-if="previewDownloadError" class="form-error preview-download-status" role="alert">
          {{ previewDownloadError }}
        </p>
        <div class="preview-body" @click="handlePreviewBodyClick" v-html="safePreview"></div>
      </article>
      <p v-if="formError" class="form-error" role="alert">{{ formError }}</p>
      <p v-if="navigationError && !saved" class="form-error" role="alert">
        {{ navigationError }}
      </p>
      <div v-if="saved && navigationError" class="form-error" role="alert">
        <p>{{ navigationError }}</p>
        <button class="button" type="button" :disabled="navigationBusy" @click="retryNavigation">
          重试跳转
        </button>
      </div>
      <p v-else-if="saved && navigationBusy" class="form-error" role="status">
        文章已保存，正在打开我的文章…
      </p>
    </form>
  </section>
</template>

<style scoped>
.editor-page {
  max-width: 1120px;
}
.editor-form {
  display: grid;
  gap: var(--space-5);
  padding: clamp(1.25rem, 4vw, 2.5rem);
}
.editor-fields {
  display: grid;
  gap: var(--space-5);
}
.editor-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-4);
  padding-bottom: var(--space-4);
  border-bottom: 1px solid var(--line);
}
.editor-header h1,
.editor-header p {
  margin: 0;
}
.editor-header h1 {
  font-family: var(--serif);
  font-size: 2.2rem;
}
.editor-actions {
  display: flex;
  gap: var(--space-3);
}
.title-input {
  height: auto;
  padding: 0.6rem 0;
  border-width: 0 0 1px;
  background: transparent;
  font-family: var(--serif);
  font-size: clamp(1.5rem, 3vw, 2.3rem);
}
.editor-meta-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-4);
}
.preview-paper {
  max-width: 760px;
  min-height: 520px;
  margin: 0 auto;
  padding: var(--space-6);
}
.preview-paper > h1 {
  margin: 0;
  font-family: var(--serif);
  font-size: 2.8rem;
  line-height: 1.3;
}
.preview-summary {
  color: var(--ink-soft);
  font-family: var(--serif);
  font-size: 1.1rem;
}
.preview-body {
  margin-top: var(--space-6);
  font-family: var(--serif);
  line-height: 2;
}
.preview-body :deep(pre) {
  overflow-x: auto;
  padding: 1rem;
  color: var(--paper-light);
  background: var(--ink);
}
.preview-body :deep(blockquote) {
  margin-left: 0;
  padding-left: 1rem;
  border-left: 3px solid var(--vermilion);
}
@media (max-width: 700px) {
  .editor-header {
    align-items: stretch;
    flex-direction: column;
  }
  .editor-actions .button {
    flex: 1;
  }
  .editor-meta-grid {
    grid-template-columns: 1fr;
  }
  .preview-paper {
    padding: var(--space-4) 0;
  }
}
</style>
