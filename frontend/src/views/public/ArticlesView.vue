<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, ArrowUpDown, Search, X } from 'lucide-vue-next'
import { useRoute, useRouter, type LocationQueryRaw } from 'vue-router'
import { publicApi } from '@/api/blog'
import type { Article, Category, PageResult, PublicArticleSortBy, SortOrder } from '@/api/types'
import { AppError } from '@/api/types'
import ArticleListItem from '@/components/article/ArticleListItem.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import PageState from '@/components/common/PageState.vue'

const SORT_OPTIONS: ReadonlyArray<{ field: PublicArticleSortBy; label: string }> = [
  { field: 'createTime', label: '发布时间' },
  { field: 'viewCount', label: '阅读量' },
  { field: 'commentCount', label: '评论数' },
  { field: 'title', label: '标题' },
]

const VALID_SORT_FIELDS = new Set<PublicArticleSortBy>(SORT_OPTIONS.map((item) => item.field))

function parseSortBy(raw: unknown): PublicArticleSortBy {
  if (typeof raw === 'string' && VALID_SORT_FIELDS.has(raw as PublicArticleSortBy)) {
    return raw as PublicArticleSortBy
  }
  return 'createTime'
}

function parseSortOrder(raw: unknown): SortOrder {
  return raw === 'asc' ? 'asc' : 'desc'
}

const route = useRoute()
const router = useRouter()
const loading = ref(false)
const error = ref('')
const articles = ref<PageResult<Article> | null>(null)
const categories = ref<Category[]>([])
const searchText = ref(typeof route.query.q === 'string' ? route.query.q : '')

const page = computed(() => Math.max(Number(route.query.page) || 1, 1))
const category = computed(() => {
  const num = Number(route.query.category)
  return Number.isInteger(num) && num > 0 ? num : undefined
})
const keyword = computed(() => (typeof route.query.q === 'string' ? route.query.q : undefined))
const sortBy = computed<PublicArticleSortBy>(() => parseSortBy(route.query.sortBy))
const sortOrder = computed<SortOrder>(() => parseSortOrder(route.query.sortOrder))

// 请求代次与卸载标记（修复 10.17）：仅允许最新一次查询更新数据、错误与加载态。
let requestSeq = 0
let disposed = false

function isCurrentRequest(seq: number): boolean {
  return !disposed && seq === requestSeq
}

function buildQuery(overrides: {
  q?: string
  category?: number
  sortBy?: PublicArticleSortBy
  sortOrder?: SortOrder
  page?: number
}): LocationQueryRaw {
  const nextQuery: LocationQueryRaw = {}
  const nextQ = overrides.q !== undefined ? overrides.q : keyword.value
  const nextCategory = overrides.category !== undefined ? overrides.category : category.value
  const nextSortBy = overrides.sortBy ?? sortBy.value
  const nextSortOrder = overrides.sortOrder ?? sortOrder.value
  const nextPage = overrides.page

  if (nextCategory && nextCategory > 0) nextQuery.category = String(nextCategory)
  if (nextQ) nextQuery.q = nextQ
  if (nextSortBy !== 'createTime' || nextSortOrder !== 'desc') {
    nextQuery.sortBy = nextSortBy
    nextQuery.sortOrder = nextSortOrder
  }
  if (nextPage && nextPage > 1) nextQuery.page = String(nextPage)
  return nextQuery
}

async function load(): Promise<void> {
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  try {
    const data = await publicApi.articles({
      page: page.value,
      pageSize: 8,
      q: keyword.value,
      category: category.value,
      sortBy: sortBy.value,
      sortOrder: sortOrder.value,
    })
    if (!isCurrentRequest(seq)) return
    articles.value = data.articles
    categories.value = data.categories
  } catch (caught) {
    if (!isCurrentRequest(seq)) return
    articles.value = null
    error.value = caught instanceof AppError ? caught.message : '文章列表加载失败'
    console.error(`[DEBUG] ${new Date().toISOString()} [ArticlesView.load] 加载失败`, caught)
  } finally {
    if (isCurrentRequest(seq)) {
      loading.value = false
    }
  }
}

async function submitSearch(): Promise<void> {
  const q = searchText.value.trim()
  await router.push({
    name: 'articles',
    query: buildQuery({ q }),
  })
}

async function clearSearch(): Promise<void> {
  searchText.value = ''
  await router.push({
    name: 'articles',
    query: buildQuery({ q: '' }),
  })
}

async function selectCategory(id?: number): Promise<void> {
  await router.push({
    name: 'articles',
    query: buildQuery({ category: id ?? 0 }),
  })
}

async function toggleSort(field: PublicArticleSortBy): Promise<void> {
  const nextOrder: SortOrder =
    sortBy.value === field ? (sortOrder.value === 'desc' ? 'asc' : 'desc') : 'desc'
  await router.push({
    name: 'articles',
    query: buildQuery({ sortBy: field, sortOrder: nextOrder }),
  })
}

async function changePage(next: number): Promise<void> {
  await router.push({
    name: 'articles',
    query: buildQuery({ page: next }),
  })
}

watch(
  () => route.fullPath,
  () => {
    searchText.value = keyword.value ?? ''
    void load()
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  disposed = true
  requestSeq += 1
})
</script>

<template>
  <section class="page-container page-section">
    <header class="article-index-header">
      <div>
        <p class="page-kicker">Archive</p>
        <h1 class="page-title">文章</h1>
        <p class="page-lead">按主题慢慢翻阅技术记录、读书笔记与生活随笔。</p>
      </div>
      <form class="index-search" role="search" @submit.prevent="submitSearch">
        <Search :size="19" />
        <input
          v-model="searchText"
          type="search"
          placeholder="标题关键词"
          aria-label="文章关键词"
        />
        <button v-if="searchText" type="button" aria-label="清空搜索" @click="clearSearch">
          <X :size="17" />
        </button>
      </form>
    </header>

    <div class="index-controls">
      <nav class="category-filter" aria-label="分类筛选">
        <button type="button" :class="{ active: !category }" @click="selectCategory()">全部</button>
        <button
          v-for="item in categories"
          :key="item.id"
          type="button"
          :class="{ active: category === item.id }"
          @click="selectCategory(item.id)"
        >
          {{ item.name }} <span>{{ item.articleCount ?? 0 }}</span>
        </button>
      </nav>

      <div class="sort-bar" role="group" aria-label="文章排序">
        <span class="sort-label">排序</span>
        <button
          v-for="option in SORT_OPTIONS"
          :key="option.field"
          type="button"
          class="sort-button"
          :class="{ active: sortBy === option.field }"
          :aria-pressed="sortBy === option.field"
          :aria-label="`按${option.label}${sortBy === option.field ? (sortOrder === 'asc' ? '升序' : '降序') : '排序'}`"
          @click="toggleSort(option.field)"
        >
          <span>{{ option.label }}</span>
          <ArrowUp v-if="sortBy === option.field && sortOrder === 'asc'" :size="14" />
          <ArrowDown v-else-if="sortBy === option.field && sortOrder === 'desc'" :size="14" />
          <ArrowUpDown v-else :size="14" />
        </button>
      </div>
    </div>

    <PageState v-if="loading" type="loading" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load" />
    <PageState
      v-else-if="!articles?.items.length"
      type="empty"
      message="换一个关键词或分类试试。"
    />
    <div v-else class="article-index-list">
      <ArticleListItem v-for="article in articles.items" :key="article.id" :article="article" />
      <AppPagination
        :page="articles.page"
        :total-pages="articles.totalPages"
        @change="changePage"
      />
    </div>
  </section>
</template>

<style scoped>
.article-index-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-6);
  padding-bottom: var(--space-6);
  border-bottom: 1px solid var(--line);
}

.index-search {
  width: min(100%, 330px);
  display: flex;
  align-items: center;
  gap: 0.65rem;
  padding: 0.65rem 0;
  border-bottom: 1px solid var(--ink-soft);
}

.index-search input {
  min-width: 0;
  flex: 1;
  border: 0;
  outline: 0;
  background: transparent;
}

.index-search button {
  display: grid;
  padding: 0.25rem;
  border: 0;
  background: transparent;
  cursor: pointer;
}

.index-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3) var(--space-5);
  padding: var(--space-4) 0;
  border-bottom: 1px solid var(--line-soft);
}

.category-filter {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem 1.6rem;
}

.category-filter button {
  padding: 0.25rem 0;
  border: 0;
  border-bottom: 1px solid transparent;
  color: var(--ink-soft);
  background: transparent;
  cursor: pointer;
}

.category-filter button.active,
.category-filter button:hover {
  color: var(--vermilion);
  border-bottom-color: var(--vermilion);
}

.category-filter span {
  margin-left: 0.2rem;
  color: var(--ink-faint);
  font-size: 0.72rem;
}

.sort-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.35rem 0.75rem;
}

.sort-label {
  color: var(--ink-faint);
  font-size: 0.78rem;
  letter-spacing: 0.08em;
}

.sort-button {
  display: inline-flex;
  align-items: center;
  gap: 0.3rem;
  padding: 0.32rem 0.6rem;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--ink-soft);
  background: transparent;
  cursor: pointer;
  font-size: 0.84rem;
  transition:
    color 160ms ease,
    border-color 160ms ease,
    background-color 160ms ease;
}

.sort-button:hover {
  color: var(--ink);
  border-color: var(--line);
}

.sort-button.active {
  color: var(--vermilion);
  border-color: var(--vermilion);
  background: var(--paper-light);
  font-weight: 600;
}

.article-index-list {
  max-width: 980px;
}

@media (max-width: 700px) {
  .article-index-header {
    align-items: flex-start;
    flex-direction: column;
  }

  .index-search {
    width: 100%;
  }

  .index-controls {
    align-items: stretch;
    flex-direction: column;
  }

  .category-filter {
    flex-wrap: nowrap;
    overflow-x: auto;
  }

  .category-filter button {
    flex: 0 0 auto;
  }
}
</style>
