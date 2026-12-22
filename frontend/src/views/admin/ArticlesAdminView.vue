<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import {
  ArrowDown,
  ArrowUp,
  ArrowUpDown,
  Download,
  Edit3,
  FileSpreadsheet,
  Trash2,
} from 'lucide-vue-next'
import { adminApi } from '@/api/blog'
import type { AdminArticleSortBy, Article, PageResult, SortOrder } from '@/api/types'
import { AppError } from '@/api/types'
import AdminLayout from '@/components/layout/AdminLayout.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import ConfirmDialog from '@/components/common/ConfirmDialog.vue'
import PageState from '@/components/common/PageState.vue'
import { formatServerDate } from '@/utils/date'
import { fetchPageWithFallback } from '@/utils/pagination'

const PAGE_SIZE = 15

const SORT_COLUMNS: ReadonlyArray<{ field: AdminArticleSortBy; label: string }> = [
  { field: 'title', label: '标题' },
  { field: 'status', label: '状态' },
  { field: 'viewCount', label: '阅读' },
  { field: 'createTime', label: '发布时间' },
]

const result = ref<PageResult<Article> | null>(null)
const page = ref(1)
const sortBy = ref<AdminArticleSortBy>('createTime')
const sortOrder = ref<SortOrder>('desc')
const loading = ref(true)
const loadError = ref('')
const actionError = ref('')
const feedback = ref('')
const selected = ref<number[]>([])
const deleteTarget = ref<Article | null>(null)
const batchConfirm = ref(false)
const busy = ref(false)
const exporting = ref<'csv' | 'excel' | null>(null)

let requestSeq = 0
let disposed = false

function ariaSortFor(field: AdminArticleSortBy): 'ascending' | 'descending' | 'none' {
  if (sortBy.value !== field) return 'none'
  return sortOrder.value === 'asc' ? 'ascending' : 'descending'
}

async function load(): Promise<void> {
  const seq = ++requestSeq
  loading.value = true
  loadError.value = ''
  try {
    // 修复 10.18：单删/批删清空末页后自动回退至 totalPages（最多一次）。
    const outcome = await fetchPageWithFallback(page.value, (targetPage) =>
      adminApi.articles({
        page: targetPage,
        pageSize: PAGE_SIZE,
        sortBy: sortBy.value,
        sortOrder: sortOrder.value,
      }),
    )
    if (disposed || seq !== requestSeq) return
    page.value = outcome.resolvedPage
    result.value = outcome.result
    selected.value = []
  } catch (caught) {
    if (disposed || seq !== requestSeq) return
    loadError.value = caught instanceof AppError ? caught.message : '文章列表加载失败'
    console.error(`[DEBUG] ${new Date().toISOString()} [ArticlesAdminView.load] 加载失败`, caught)
  } finally {
    if (!disposed && seq === requestSeq) {
      loading.value = false
    }
  }
}

async function changePage(next: number): Promise<void> {
  feedback.value = ''
  actionError.value = ''
  selected.value = []
  page.value = next
  await load()
}

async function toggleSort(field: AdminArticleSortBy): Promise<void> {
  feedback.value = ''
  actionError.value = ''
  selected.value = []
  if (sortBy.value === field) {
    sortOrder.value = sortOrder.value === 'desc' ? 'asc' : 'desc'
  } else {
    sortBy.value = field
    sortOrder.value = 'desc'
  }
  page.value = 1
  await load()
}

function toggleAll(event: Event): void {
  const checked = (event.target as HTMLInputElement).checked
  selected.value = checked ? (result.value?.items.flatMap((a) => (a.id ? [a.id] : [])) ?? []) : []
}

async function remove(ids: number[]): Promise<void> {
  if (ids.length === 0 || busy.value) return
  busy.value = true
  actionError.value = ''
  feedback.value = ''
  try {
    const firstId = ids[0]
    if (ids.length === 1) {
      await adminApi.deleteArticle(firstId)
      if (disposed) return
      feedback.value = '文章已删除'
    } else {
      const res = await adminApi.batchDeleteArticles(ids)
      if (disposed) return
      feedback.value = `已删除 ${res.deleted} 篇文章`
    }
    deleteTarget.value = null
    batchConfirm.value = false
    selected.value = []
    await load()
  } catch (caught) {
    if (disposed) return
    deleteTarget.value = null
    batchConfirm.value = false
    actionError.value = caught instanceof AppError ? caught.message : '文章删除失败'
    console.error(`[DEBUG] ${new Date().toISOString()} [ArticlesAdminView.remove] 删除失败`, caught)
  } finally {
    if (!disposed) {
      busy.value = false
    }
  }
}

async function handleExport(format: 'csv' | 'excel'): Promise<void> {
  if (exporting.value !== null) return
  exporting.value = format
  actionError.value = ''
  feedback.value = ''
  try {
    const savedName =
      format === 'excel' ? await adminApi.exportArticlesExcel() : await adminApi.exportArticlesCsv()
    if (disposed) return
    feedback.value = `已导出 ${savedName}`
  } catch (caught) {
    if (disposed) return
    actionError.value = caught instanceof AppError ? caught.message : '文章导出失败，请稍后重试'
    console.error(
      `[DEBUG] ${new Date().toISOString()} [ArticlesAdminView.handleExport] 导出失败`,
      caught,
    )
  } finally {
    if (!disposed) {
      exporting.value = null
    }
  }
}

onMounted(() => void load())

onBeforeUnmount(() => {
  disposed = true
  requestSeq += 1
})
</script>

<template>
  <AdminLayout title="文章管理" description="集中检查状态、编辑内容并导出数据。">
    <template #actions
      ><div class="header-actions">
        <button
          class="button button--danger"
          type="button"
          :disabled="selected.length === 0 || busy"
          @click="batchConfirm = true"
        >
          <Trash2 :size="16" />批量删除 ({{ selected.length }})</button
        ><button
          class="button"
          type="button"
          :disabled="exporting !== null"
          @click="handleExport('csv')"
        >
          <Download :size="16" />{{ exporting === 'csv' ? '导出 CSV 中…' : '导出 CSV' }}</button
        ><button
          class="button button--primary"
          type="button"
          :disabled="exporting !== null"
          @click="handleExport('excel')"
        >
          <FileSpreadsheet :size="16" />{{
            exporting === 'excel' ? '导出 Excel 中…' : '导出 Excel'
          }}
        </button>
      </div></template
    >
    <p v-if="actionError" class="form-error page-error" role="alert">{{ actionError }}</p>
    <p v-if="feedback" class="form-success page-feedback" role="status">{{ feedback }}</p>
    <PageState v-if="loading" type="loading" />
    <PageState v-else-if="loadError && !result" type="error" :message="loadError" @retry="load" />
    <template v-else-if="result">
      <p v-if="loadError" class="form-error page-error" role="alert">{{ loadError }}</p>
      <PageState v-if="!result.items.length" type="empty" message="当前暂无文章数据。" />
      <template v-else>
        <div class="mobile-sort-bar" role="group" aria-label="文章列表排序">
          <span>排序：</span>
          <button
            v-for="col in SORT_COLUMNS"
            :key="col.field"
            type="button"
            class="mobile-sort-chip"
            :class="{ active: sortBy === col.field }"
            @click="toggleSort(col.field)"
          >
            {{ col.label }}
            <ArrowUp v-if="sortBy === col.field && sortOrder === 'asc'" :size="13" />
            <ArrowDown v-else-if="sortBy === col.field && sortOrder === 'desc'" :size="13" />
            <ArrowUpDown v-else :size="13" />
          </button>
        </div>
        <div class="table-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th>
                  <input
                    type="checkbox"
                    aria-label="选择本页全部文章"
                    :checked="selected.length === result.items.length && result.items.length > 0"
                    @change="toggleAll"
                  />
                </th>
                <th :aria-sort="ariaSortFor('title')">
                  <button
                    type="button"
                    class="table-sort-button"
                    :class="{ active: sortBy === 'title' }"
                    @click="toggleSort('title')"
                  >
                    <span>标题</span>
                    <ArrowUp v-if="sortBy === 'title' && sortOrder === 'asc'" :size="14" />
                    <ArrowDown v-else-if="sortBy === 'title' && sortOrder === 'desc'" :size="14" />
                    <ArrowUpDown v-else :size="14" />
                  </button>
                </th>
                <th>作者</th>
                <th>分类</th>
                <th :aria-sort="ariaSortFor('status')">
                  <button
                    type="button"
                    class="table-sort-button"
                    :class="{ active: sortBy === 'status' }"
                    @click="toggleSort('status')"
                  >
                    <span>状态</span>
                    <ArrowUp v-if="sortBy === 'status' && sortOrder === 'asc'" :size="14" />
                    <ArrowDown v-else-if="sortBy === 'status' && sortOrder === 'desc'" :size="14" />
                    <ArrowUpDown v-else :size="14" />
                  </button>
                </th>
                <th :aria-sort="ariaSortFor('viewCount')">
                  <button
                    type="button"
                    class="table-sort-button"
                    :class="{ active: sortBy === 'viewCount' }"
                    @click="toggleSort('viewCount')"
                  >
                    <span>阅读</span>
                    <ArrowUp v-if="sortBy === 'viewCount' && sortOrder === 'asc'" :size="14" />
                    <ArrowDown
                      v-else-if="sortBy === 'viewCount' && sortOrder === 'desc'"
                      :size="14"
                    />
                    <ArrowUpDown v-else :size="14" />
                  </button>
                </th>
                <th :aria-sort="ariaSortFor('createTime')">
                  <button
                    type="button"
                    class="table-sort-button"
                    :class="{ active: sortBy === 'createTime' }"
                    @click="toggleSort('createTime')"
                  >
                    <span>发布时间</span>
                    <ArrowUp v-if="sortBy === 'createTime' && sortOrder === 'asc'" :size="14" />
                    <ArrowDown
                      v-else-if="sortBy === 'createTime' && sortOrder === 'desc'"
                      :size="14"
                    />
                    <ArrowUpDown v-else :size="14" />
                  </button>
                </th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="article in result.items" :key="article.id">
                <td data-label="选择">
                  <input
                    v-if="article.id"
                    v-model="selected"
                    type="checkbox"
                    :value="article.id"
                    :aria-label="`选择 ${article.title}`"
                  />
                </td>
                <td data-label="标题">
                  <strong>{{ article.title }}</strong>
                </td>
                <td data-label="作者">{{ article.authorNickname || article.authorName || '—' }}</td>
                <td data-label="分类">{{ article.categoryName || '—' }}</td>
                <td data-label="状态">
                  <span
                    class="status-badge"
                    :class="article.status === 1 ? 'status-badge--live' : 'status-badge--draft'"
                    >{{ article.status === 1 ? '发布' : '草稿' }}</span
                  >
                </td>
                <td data-label="阅读">{{ article.viewCount ?? 0 }}</td>
                <td data-label="发布时间">
                  {{ formatServerDate(article.createTime) }}
                </td>
                <td data-label="操作">
                  <div class="table-actions">
                    <RouterLink
                      class="button button--small"
                      :to="{ name: 'editor-edit', params: { id: article.id } }"
                      ><Edit3 :size="15" />编辑</RouterLink
                    ><button
                      class="button button--small button--danger"
                      type="button"
                      @click="deleteTarget = article"
                    >
                      <Trash2 :size="15" />删除
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <AppPagination :page="result.page" :total-pages="result.totalPages" @change="changePage" />
      </template>
    </template>
    <ConfirmDialog
      :open="deleteTarget !== null"
      title="删除这篇文章？"
      :message="`《${deleteTarget?.title ?? ''}》及其评论将被删除。`"
      :busy="busy"
      @cancel="deleteTarget = null"
      @confirm="deleteTarget?.id && remove([deleteTarget.id])"
    />
    <ConfirmDialog
      :open="batchConfirm"
      title="批量删除文章？"
      :message="`已选择 ${selected.length} 篇文章，删除后无法恢复。`"
      :busy="busy"
      @cancel="batchConfirm = false"
      @confirm="remove(selected)"
    />
  </AdminLayout>
</template>

<style scoped>
.header-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}
td strong {
  display: block;
  max-width: 320px;
  overflow: hidden;
  font-family: var(--serif);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.page-error,
.page-feedback {
  margin-bottom: var(--space-3);
}
@media (max-width: 620px) {
  .header-actions {
    width: 100%;
  }
  .header-actions .button {
    flex: 1;
  }
}
</style>
