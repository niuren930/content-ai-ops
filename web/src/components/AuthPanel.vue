<script setup lang="ts">
import { ref } from 'vue'
import type { AuthCredentials, AuthMode } from '../types/api'

const props = defineProps<{
  mode: AuthMode
  busy: boolean
  errorMessage: string
  notice: string
}>()

const emit = defineEmits<{
  (event: 'update:mode', mode: AuthMode): void
  (event: 'authenticate', payload: AuthCredentials): void
}>()

const username = ref('')
const password = ref('')
const displayName = ref('')

/** 收集当前认证表单并交给根状态层处理。 */
function submit() {
  emit('authenticate', {
    mode: props.mode,
    username: username.value,
    password: password.value,
    displayName: displayName.value,
  })
}
</script>

<template>
  <div class="auth-page">
    <section class="auth-card">
      <div class="brand-mark">CA</div>
      <p class="eyebrow">CONTENT AI OPS</p>
      <h1>内容资产运营平台</h1>
      <p class="muted">管理工作空间、内容资产、版本和运营记录。</p>
      <div class="auth-tabs">
        <button type="button" :class="{ active: props.mode === 'login' }" @click="emit('update:mode', 'login')">
          登录
        </button>
        <button type="button" :class="{ active: props.mode === 'register' }" @click="emit('update:mode', 'register')">
          注册
        </button>
      </div>
      <form class="form-stack" @submit.prevent="submit">
        <label>
          用户名
          <input v-model="username" autocomplete="username" required />
        </label>
        <label v-if="props.mode === 'register'">
          显示名称
          <input v-model="displayName" autocomplete="name" required />
        </label>
        <label>
          密码
          <input
            v-model="password"
            type="password"
            :autocomplete="props.mode === 'register' ? 'new-password' : 'current-password'"
            minlength="8"
            required
          />
        </label>
        <p v-if="props.notice" class="notice">{{ props.notice }}</p>
        <p v-if="props.errorMessage" class="notice">{{ props.errorMessage }}</p>
        <button class="primary" type="submit" :disabled="props.busy">
          {{ props.busy ? '处理中…' : props.mode === 'login' ? '登录' : '创建账号' }}
        </button>
      </form>
    </section>
  </div>
</template>
