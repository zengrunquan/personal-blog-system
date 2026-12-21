<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ArrowDown, ArrowUp, ArrowUpDown, Ban, CheckCircle2, Trash2 } from 'lucide-vue-next'
import { adminApi } from '@/api/blog'
import type { AdminUserSortBy, PageResult, SortOrder, User } from '@/api/types'
import { AppError } from '@/api/types'
import AdminLayout from '@/components/layout/AdminLayout.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import ConfirmDialog from '@/components/common/ConfirmDialog.vue'
import PageState from '@/components/common/PageState.vue'
import { useSessionStore } from '@/stores/session'
import { fetchPageWithFallback } from '@/utils/pagination'

const PAGE_SIZE = 15

const SORT_COLUMNS: ReadonlyArray<{ field: AdminUserSortBy; label: string }> = [
  { field: 'username', label: '用户' },
  { field: 'role', label: '角色' },
  { field: 'status', label: '状态' },
  { field: 'createTime', label: '加入时间' },
]

const session = useSessionStore()
const result = ref<PageResult<User> | null>(null)
const page = ref(1)
const sortBy = ref<AdminUserSortBy>('createTime')
const sortOrder = ref<SortOrder>('desc')
const loading = ref(true)
const error = ref('')
const busyId = ref<number | null>(null)
const deleteTarget = ref<User | null>(null)

let requestSeq = 0
let disposed = false

function ariaSortFor(field: AdminUserSortBy): 'ascending' | 'descending' | 'none' {
  if (sortBy.value !== field) return 'none'
  return sortOrder.value === 'asc' ? 'ascending' : 'descending'
}

async function load(): Promise<void> {
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  try {
    // 修复 10.18：删除末页唯一用户后自动回退至 totalPages（最多一次）。
    const outcome = await fetchPageWithFallback(page.value, (targetPage) =>
      adminApi.users({
        page: targetPage,
        pageSize: PAGE_SIZE,
        sortBy: sortBy.value,
        sortOrder: sortOrder.value,
      }),
    )
    if (disposed || seq !== requestSeq) return
    page.value = outcome.resolvedPage
    result.value = outcome.result
  } catch (caught) {
    if (disposed || seq !== requestSeq) return
    error.value = caught instanceof AppError ? caught.message : '用户列表加载失败'
    console.error(`[DEBUG] ${new Date().toISOString()} [UsersView.load] 加载失败`, caught)
  } finally {
    if (!disposed && seq === requestSeq) {
      loading.value = false
    }
  }
}

async function changePage(next: number): Promise<void> {
  page.value = next
  await load()
}

async function toggleSort(field: AdminUserSortBy): Promise<void> {
  if (sortBy.value === field) {
    sortOrder.value = sortOrder.value === 'desc' ? 'asc' : 'desc'
  } else {
    sortBy.value = field
    sortOrder.value = 'desc'
  }
  page.value = 1
  await load()
}

async function toggleStatus(user: User): Promise<void> {
  busyId.value = user.id
  error.value = ''
  try {
    await adminApi.setUserStatus(user.id, user.status === 1 ? 0 : 1)
    if (disposed) return
    await load()
  } catch (caught) {
    if (disposed) return
    error.value = caught instanceof AppError ? caught.message : '状态更新失败'
    console.error(`[DEBUG] ${new Date().toISOString()} [UsersView.toggleStatus] 更新失败`, caught)
  } finally {
    if (!disposed) {
      busyId.value = null
    }
  }
}

async function confirmDelete(): Promise<void> {
  if (!deleteTarget.value) return
  const targetId = deleteTarget.value.id
  busyId.value = targetId
  error.value = ''
  try {
    await adminApi.deleteUser(targetId)
    if (disposed) return
    deleteTarget.value = null
    await load()
  } catch (caught) {
    if (disposed) return
    deleteTarget.value = null
    error.value = caught instanceof AppError ? caught.message : '用户删除失败'
    console.error(`[DEBUG] ${new Date().toISOString()} [UsersView.delete] 删除失败`, caught)
  } finally {
    if (!disposed) {
      busyId.value = null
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
  <AdminLayout title="用户管理" description="启用、禁用或移除用户账号。">
    <PageState v-if="loading" type="loading" />
    <PageState v-else-if="error && !result" type="error" :message="error" @retry="load" />
    <template v-else-if="result">
      <p v-if="error" class="form-error page-error" role="alert">{{ error }}</p>
      <PageState v-if="!result.items.length" type="empty" message="当前暂无用户数据。" />
      <template v-else>
        <div class="mobile-sort-bar" role="group" aria-label="用户列表排序">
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
                <th :aria-sort="ariaSortFor('username')">
                  <button
                    type="button"
                    class="table-sort-button"
                    :class="{ active: sortBy === 'username' }"
                    @click="toggleSort('username')"
                  >
                    <span>用户</span>
                    <ArrowUp v-if="sortBy === 'username' && sortOrder === 'asc'" :size="14" />
                    <ArrowDown
                      v-else-if="sortBy === 'username' && sortOrder === 'desc'"
                      :size="14"
                    />
                    <ArrowUpDown v-else :size="14" />
                  </button>
                </th>
                <th>邮箱</th>
                <th :aria-sort="ariaSortFor('role')">
                  <button
                    type="button"
                    class="table-sort-button"
                    :class="{ active: sortBy === 'role' }"
                    @click="toggleSort('role')"
                  >
                    <span>角色</span>
                    <ArrowUp v-if="sortBy === 'role' && sortOrder === 'asc'" :size="14" />
                    <ArrowDown v-else-if="sortBy === 'role' && sortOrder === 'desc'" :size="14" />
                    <ArrowUpDown v-else :size="14" />
                  </button>
                </th>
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
                <th :aria-sort="ariaSortFor('createTime')">
                  <button
                    type="button"
                    class="table-sort-button"
                    :class="{ active: sortBy === 'createTime' }"
                    @click="toggleSort('createTime')"
                  >
                    <span>加入时间</span>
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
              <tr v-for="user in result.items" :key="user.id">
                <td data-label="用户">
                  <strong>{{ user.nickname }}</strong
                  ><small>@{{ user.username }}</small>
                </td>
                <td data-label="邮箱">{{ user.email }}</td>
                <td data-label="角色">{{ user.role === 1 ? '管理员' : '普通用户' }}</td>
                <td data-label="状态">
                  <span
                    class="status-badge"
                    :class="user.status === 1 ? 'status-badge--live' : 'status-badge--draft'"
                    >{{ user.status === 1 ? '正常' : '禁用' }}</span
                  >
                </td>
                <td data-label="加入时间">
                  {{
                    user.createTime ? new Date(user.createTime).toLocaleDateString('zh-CN') : '—'
                  }}
                </td>
                <td data-label="操作">
                  <div v-if="user.id !== session.user?.id" class="table-actions">
                    <button
                      class="button button--small"
                      type="button"
                      :disabled="busyId === user.id"
                      @click="toggleStatus(user)"
                    >
                      <Ban v-if="user.status === 1" :size="15" /><CheckCircle2
                        v-else
                        :size="15"
                      />{{ user.status === 1 ? '禁用' : '启用' }}</button
                    ><button
                      class="button button--small button--danger"
                      type="button"
                      @click="deleteTarget = user"
                    >
                      <Trash2 :size="15" />删除
                    </button>
                  </div>
                  <span v-else class="current-user">当前账号</span>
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
      title="删除这个用户？"
      :message="`账号 @${deleteTarget?.username ?? ''} 的关联内容可能同时受到影响。`"
      :busy="busyId !== null"
      @cancel="deleteTarget = null"
      @confirm="confirmDelete"
    />
  </AdminLayout>
</template>

<style scoped>
td strong,
td small {
  display: block;
}
td strong {
  font-family: var(--serif);
}
td small,
.current-user {
  color: var(--ink-faint);
  font-size: 0.76rem;
}
.page-error {
  margin-bottom: var(--space-3);
}
</style>
