<script setup lang="ts">
import { ref } from 'vue'
import RequestFeedback from './RequestFeedback.vue'
import type { AuthCredentials, AuthMode } from '../types/api'

const props = defineProps<{
  mode: AuthMode
  busy: boolean
  errorMessage: string
  notice: string
  /** 会话恢复尚未完成时保留统一加载提示。 */
  restoring?: boolean
  /** 原会话遇到临时故障时允许重新查询身份。 */
  recoverable?: boolean
}>()

const emit = defineEmits<{
  (event: 'update:mode', mode: AuthMode): void
  (event: 'restoreSession'): void
  (event: 'authenticate', payload: AuthCredentials): void
}>()

const username = ref('')
const password = ref('')
const displayName = ref('')

/** 收集当前认证表单并交给根状态层处理。 */
function submit() {
  if (props.busy) return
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
        <button type="button" :disabled="props.busy" :aria-pressed="props.mode === 'login'" :class="{ active: props.mode === 'login' }" @click="emit('update:mode', 'login')">
          登录
        </button>
        <button type="button" :disabled="props.busy" :aria-pressed="props.mode === 'register'" :class="{ active: props.mode === 'register' }" @click="emit('update:mode', 'register')">
          注册
        </button>
      </div>
      <form class="form-stack" :aria-busy="props.busy" @submit.prevent="submit">
        <label>
          用户名
          <input v-model="username" autocomplete="username" required :disabled="props.busy" />
        </label>
        <label v-if="props.mode === 'register'">
          显示名称
          <input v-model="displayName" autocomplete="name" required :disabled="props.busy" />
        </label>
        <label>
          密码
          <input
            v-model="password"
            type="password"
            :autocomplete="props.mode === 'register' ? 'new-password' : 'current-password'"
            minlength="8"
            required
            :disabled="props.busy"
          />
        </label>
        <p v-if="props.restoring" role="status">正在恢复登录会话…</p>
        <RequestFeedback :error="props.errorMessage" :notice="props.notice" :pending="props.busy" :reload-label="props.recoverable ? '重试恢复会话' : ''" @reload="emit('restoreSession')" />
        <button class="primary" type="submit" :disabled="props.busy">
          {{ props.busy ? '处理中…' : props.mode === 'login' ? '登录' : '创建账号' }}
        </button>
      </form>
    </section>
  </div>
</template>
