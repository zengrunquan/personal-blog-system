<script setup lang="ts">
import { onBeforeUnmount, reactive, ref } from 'vue'
import { ArrowRight } from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import { authApi } from '@/api/blog'
import { AppError } from '@/api/types'

type RegisterField = 'username' | 'nickname' | 'email' | 'password' | 'confirmPassword'

const USERNAME_PATTERN = /^[a-zA-Z0-9_]+$/
const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

const router = useRouter()
const form = reactive({ username: '', nickname: '', email: '', password: '', confirmPassword: '' })
const touched = reactive<Record<RegisterField, boolean>>({
  username: false,
  nickname: false,
  email: false,
  password: false,
  confirmPassword: false,
})
const fieldErrors = ref<Record<string, string>>({})
const usernameHint = ref('')
const error = ref('')
const busy = ref(false)

let checkSeq = 0
let disposed = false

function validateField(field: RegisterField): boolean {
  if (field === 'username') {
    const value = form.username.trim()
    if (!value) {
      fieldErrors.value.username = '请输入用户名'
      return false
    }
    if (value.length < 3 || value.length > 20) {
      fieldErrors.value.username = '用户名长度必须在3-20个字符之间'
      return false
    }
    if (!USERNAME_PATTERN.test(value)) {
      fieldErrors.value.username = '用户名只能包含字母、数字和下划线'
      return false
    }
    delete fieldErrors.value.username
    return true
  }

  if (field === 'nickname') {
    const value = form.nickname.trim()
    if (!value) {
      fieldErrors.value.nickname = '请输入昵称'
      return false
    }
    if (value.length > 50) {
      fieldErrors.value.nickname = '昵称长度不能超过50个字符'
      return false
    }
    delete fieldErrors.value.nickname
    return true
  }

  if (field === 'email') {
    const value = form.email.trim()
    if (!value || !EMAIL_PATTERN.test(value)) {
      fieldErrors.value.email = '请输入有效邮箱'
      return false
    }
    if (value.length > 100) {
      fieldErrors.value.email = '邮箱长度不能超过100个字符'
      return false
    }
    delete fieldErrors.value.email
    return true
  }

  if (field === 'password') {
    if (!form.password) {
      fieldErrors.value.password = '请输入密码'
      return false
    }
    if (form.password.length < 6 || form.password.length > 20) {
      fieldErrors.value.password = '密码长度必须在6-20个字符之间'
      return false
    }
    delete fieldErrors.value.password
    return true
  }

  if (!form.confirmPassword) {
    fieldErrors.value.confirmPassword = '请再次输入密码'
    return false
  }
  if (form.password !== form.confirmPassword) {
    fieldErrors.value.confirmPassword = '两次输入的密码不一致'
    return false
  }
  delete fieldErrors.value.confirmPassword
  return true
}

function handleInput(field: RegisterField): void {
  error.value = ''
  if (field === 'username') {
    usernameHint.value = ''
  }
  if (touched[field] || fieldErrors.value[field]) {
    validateField(field)
  }
  if (field === 'password' && (touched.confirmPassword || form.confirmPassword)) {
    validateField('confirmPassword')
  }
}

async function checkUsernameAvailability(): Promise<void> {
  const value = form.username.trim()
  usernameHint.value = ''
  if (!validateField('username')) return
  const seq = ++checkSeq
  try {
    const res = await authApi.checkUsername(value)
    if (disposed || seq !== checkSeq || form.username.trim() !== value) return
    if (res.available) {
      usernameHint.value = '用户名可用'
      delete fieldErrors.value.username
    } else {
      fieldErrors.value.username = '该用户名已被占用'
    }
  } catch {
    // 唯一性预检失败不阻断用户提交，最终以服务端校验结果为准。
  }
}

function handleBlur(field: RegisterField): void {
  touched[field] = true
  validateField(field)
  if (field === 'username') {
    void checkUsernameAvailability()
  }
}

async function submit(): Promise<void> {
  error.value = ''
  const fields: RegisterField[] = ['username', 'nickname', 'email', 'password', 'confirmPassword']
  let valid = true
  for (const field of fields) {
    touched[field] = true
    if (!validateField(field)) {
      valid = false
    }
  }
  if (!valid) return

  busy.value = true
  try {
    await authApi.register({
      username: form.username.trim(),
      nickname: form.nickname.trim(),
      email: form.email.trim(),
      password: form.password,
    })
    await router.push({ name: 'login', query: { registered: '1' } })
  } catch (caught) {
    if (caught instanceof AppError) {
      error.value = caught.message
      fieldErrors.value = caught.fieldErrors ? { ...caught.fieldErrors } : {}
    } else {
      error.value = '注册失败，请稍后重试'
    }
    console.error(`[DEBUG] ${new Date().toISOString()} [RegisterView.submit] 注册失败`, caught)
  } finally {
    busy.value = false
  }
}

onBeforeUnmount(() => {
  disposed = true
  checkSeq += 1
})
</script>

<template>
  <section class="page-container register-page page-section">
    <header class="register-intro">
      <p class="page-kicker">Join the journal</p>
      <h1 class="page-title">创建账号</h1>
      <p class="page-lead">保留自己的阅读轨迹，也开始写下第一篇文章。</p>
    </header>
    <form class="auth-paper register-form" novalidate @submit.prevent="submit">
      <div class="form-field">
        <label for="username">用户名</label
        ><input
          id="username"
          v-model="form.username"
          class="form-control"
          minlength="3"
          maxlength="20"
          autocomplete="username"
          placeholder="3-20 位字母、数字或下划线"
          required
          @blur="handleBlur('username')"
          @input="handleInput('username')"
        />
        <p v-if="fieldErrors.username" class="field-error">{{ fieldErrors.username }}</p>
        <p v-else-if="usernameHint" class="form-success">{{ usernameHint }}</p>
      </div>
      <div class="form-field">
        <label for="nickname">昵称</label
        ><input
          id="nickname"
          v-model="form.nickname"
          class="form-control"
          maxlength="50"
          required
          @blur="handleBlur('nickname')"
          @input="handleInput('nickname')"
        />
        <p v-if="fieldErrors.nickname" class="field-error">{{ fieldErrors.nickname }}</p>
      </div>
      <div class="form-field form-wide">
        <label for="email">邮箱</label
        ><input
          id="email"
          v-model="form.email"
          class="form-control"
          type="email"
          maxlength="100"
          autocomplete="email"
          required
          @blur="handleBlur('email')"
          @input="handleInput('email')"
        />
        <p v-if="fieldErrors.email" class="field-error">{{ fieldErrors.email }}</p>
      </div>
      <div class="form-field">
        <label for="password">密码</label
        ><input
          id="password"
          v-model="form.password"
          class="form-control"
          type="password"
          minlength="6"
          maxlength="20"
          autocomplete="new-password"
          placeholder="6-20 位字符"
          required
          @blur="handleBlur('password')"
          @input="handleInput('password')"
        />
        <p v-if="fieldErrors.password" class="field-error">{{ fieldErrors.password }}</p>
      </div>
      <div class="form-field">
        <label for="confirmPassword">确认密码</label
        ><input
          id="confirmPassword"
          v-model="form.confirmPassword"
          class="form-control"
          type="password"
          maxlength="20"
          autocomplete="new-password"
          required
          @blur="handleBlur('confirmPassword')"
          @input="handleInput('confirmPassword')"
        />
        <p v-if="fieldErrors.confirmPassword" class="field-error">
          {{ fieldErrors.confirmPassword }}
        </p>
      </div>
      <p v-if="error" class="form-error form-wide" role="alert">{{ error }}</p>
      <div class="register-actions form-wide">
        <p>已有账号？<RouterLink :to="{ name: 'login' }">直接登录</RouterLink></p>
        <button class="button button--primary" type="submit" :disabled="busy">
          {{ busy ? '正在创建…' : '完成注册' }}<ArrowRight :size="18" />
        </button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.register-page {
  max-width: 980px;
}

.register-intro {
  margin-bottom: var(--space-6);
  padding-bottom: var(--space-5);
  border-bottom: 1px solid var(--line);
}

.register-form {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-5);
  padding: clamp(1.5rem, 5vw, 3rem);
}

.form-wide {
  grid-column: 1 / -1;
}

.register-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding-top: var(--space-4);
  border-top: 1px solid var(--line-soft);
}

.register-actions p {
  margin: 0;
  color: var(--ink-soft);
  font-size: 0.88rem;
}

.register-actions a {
  color: var(--vermilion);
  font-weight: 700;
}

@media (max-width: 650px) {
  .register-form {
    grid-template-columns: 1fr;
  }

  .form-wide {
    grid-column: auto;
  }

  .register-actions {
    align-items: stretch;
    flex-direction: column;
  }
}
</style>
