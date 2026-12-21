<script setup lang="ts">
import { onMounted, watch } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import SiteHeader from '@/components/layout/SiteHeader.vue'
import SiteFooter from '@/components/layout/SiteFooter.vue'
import { useSessionStore } from '@/stores/session'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()

onMounted(() => {
  void session.bootstrap()
})

watch(
  () => session.authenticated,
  (isAuthenticated, wasAuthenticated) => {
    // 令牌过期或账号被撤权触发 401 时，若当前停留在受保护页面则自动回到登录页并保留回跳地址。
    if (
      wasAuthenticated &&
      !isAuthenticated &&
      session.sessionMessage &&
      (route.meta.requiresAuth || route.meta.requiresAdmin) &&
      route.name !== 'login'
    ) {
      void router.push({ name: 'login', query: { redirect: route.fullPath } })
    }
  },
)
</script>

<template>
  <div class="app-shell">
    <SiteHeader />
    <main class="app-main">
      <RouterView />
    </main>
    <SiteFooter />
  </div>
</template>
