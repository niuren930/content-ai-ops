<script setup lang="ts">
import { ref, watch } from 'vue'
import BrandMark from './BrandMark.vue'
import UiIcon from './UiIcon.vue'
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

/** 密码只在当前表单中按需显示，切换模式时恢复隐藏。 */
const revealPassword = ref(false)
const username = ref('')
const password = ref('')
const displayName = ref('')
watch(() => props.mode, () => { revealPassword.value = false })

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
    <header class="brand"><BrandMark />Content AI Ops</header>
    <div class="auth-layout">
      <section class="auth-story">
        <div>
          <p class="eyebrow">内容管理与团队协作</p>
          <h2>找到可用的版本，<br />跟进每一次换版。</h2>
          <p>集中整理文件，与团队一起审核和发放。撤回旧版后，查看领取记录，跟进已下载的副本。</p>
        </div>
        <img src="../editions.svg" alt="" />
      </section>
      <section class="auth-card">
        <h1>{{ props.mode === 'login' ? '欢迎回来' : '创建账号' }}</h1>
        <p class="muted">{{ props.mode === 'login' ? '登录后继续处理团队的内容。' : '注册后可以创建工作空间，或接受团队邀请。' }}</p>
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
            <input v-model="username" placeholder="请输入用户名" autocomplete="username" required :disabled="props.busy" />
          </label>
          <label v-if="props.mode === 'register'">
            显示名称
            <input v-model="displayName" placeholder="团队中显示的名称" autocomplete="name" required :disabled="props.busy" />
          </label>
          <div class="password-field">
            <label for="auth-password">密码</label>
            <input
              id="auth-password"
              v-model="password"
              :type="revealPassword ? 'text' : 'password'"
              :placeholder="props.mode === 'login' ? '请输入密码' : '至少 8 个字符'"
              :autocomplete="props.mode === 'register' ? 'new-password' : 'current-password'"
              minlength="8"
              required
              :disabled="props.busy"
            />
            <button type="button" :disabled="props.busy" :aria-label="revealPassword ? '隐藏密码' : '显示密码'" @click="revealPassword = !revealPassword">
              <UiIcon :name="revealPassword ? 'hide' : 'eye'" />
            </button>
          </div>
          <p v-if="props.restoring" role="status">正在恢复登录会话…</p>
          <RequestFeedback :error="props.errorMessage" :notice="props.notice" :pending="props.busy" :reload-label="props.recoverable ? '重试恢复会话' : ''" @reload="emit('restoreSession')" />
          <button class="primary" type="submit" :disabled="props.busy">
            {{ props.busy ? '处理中…' : props.mode === 'login' ? '登录' : '创建账号' }} <UiIcon name="arrow" />
          </button>
        </form>
      </section>
    </div>
  </div>
</template>

<style scoped>
/* 登录与注册共用表单锚点，窄屏优先展示表单。 */
.auth-page { min-height: 100svh; display: grid; align-content: center; padding: 36px 6vw; background: #faf9f7; }
.brand, .auth-layout { width: min(100%, 1110px); margin-inline: auto; }
.auth-layout { display: grid; grid-template-columns: 1.12fr 1fr; align-items: center; gap: 6%; margin-block: clamp(36px, 7vh, 88px); }
.auth-story { padding: 8px 0 0; }
.auth-story h2 { font-size: clamp(34px, 3.7vw, 54px); line-height: 1.31; letter-spacing: -.035em; margin-bottom: 17px; }
.auth-story p { color: var(--muted); font-size: 15px; line-height: 1.9; }
.auth-story .eyebrow { color: var(--accent); font-size: 13px; font-weight: 600; letter-spacing: .1em; }
.auth-story img { display: block; width: min(98%, 470px); margin: 28px 0 -18px; }
.auth-card { width: min(100%, 425px); justify-self: end; padding: clamp(24px, 3.5vw, 44px); border: 1px solid var(--line); border-radius: 20px; background: var(--paper); box-shadow: 0 14px 48px #24244109, 0 3px 6px #24244103; }
.auth-card h1 { font-size: 26px; }
.auth-tabs { display: flex; gap: 26px; margin: 22px 0; border-bottom: 1px solid var(--line); }
.auth-tabs button { padding: 9px 4px; border: 0; border-bottom: 2px solid transparent; background: none; color: var(--muted); }
.auth-tabs button.active { border-color: currentColor; color: var(--accent); font-weight: 600; }
.auth-card input, .auth-card .primary { min-height: 44px; }
.auth-card .primary { margin-top: 8px; }
.password-field { position: relative; }
.password-field input { padding-right: 46px; margin-top: 7px; }
.password-field button { background: none; border: 0; position: absolute; right: 0; bottom: 0; width: 44px; height: 44px; display: grid; place-items: center; color: var(--muted); }
@media (max-width: 800px) {
  .auth-page { display: block; padding: 28px 6vw; }
  .auth-layout { display: block; margin-block: 32px; }
  .auth-story, .auth-card, .brand { max-width: 425px; margin-inline: auto; }
  .auth-story { display: flex; align-items: center; margin-bottom: 18px; }
  .auth-story h2 { font-size: clamp(18px, 5vw, 23px); margin: 0; }
  .auth-story p { display: none; }
  .auth-story img { width: 37%; margin: 0 0 0 auto; }
  .auth-card { padding: 22px; border-radius: 14px; }
  .auth-card h1 { font-size: 22px; }
  .auth-tabs { margin: 12px 0 17px; }
}
</style>
