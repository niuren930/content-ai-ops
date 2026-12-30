<script setup lang="ts">
import { ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { Workspace } from '../types/api'
import UploadPolicyPanel from './UploadPolicyPanel.vue'
import FileRetentionPanel from './FileRetentionPanel.vue'

defineProps<{
  /** 只使用已通过当前空间权限校验的会话。 */
  api: PlatformApi
  /** 系统设置只对当前工作空间生效。 */
  workspace: Workspace
}>()
/** 同一空间切换策略保留未保存输入，切空间由外壳销毁实例。 */
const retention = ref(false)
</script>

<template>
  <section class="page-section settings">
    <div class="page-heading">
      <div><h1>系统设置</h1><p class="muted">以下策略仅适用于「{{ workspace.name }}」 · {{ workspace.timezone }}</p></div>
    </div>
    <nav class="subnav-tabs" aria-label="空间策略">
      <button :class="{ active: !retention }" :aria-pressed="!retention" @click="retention = false">上传与配额</button>
      <button :class="{ active: retention }" :aria-pressed="retention" @click="retention = true">保留与清理</button>
    </nav>
    <KeepAlive>
      <FileRetentionPanel v-if="retention" :api="api" :workspace-id="workspace.id" />
      <UploadPolicyPanel v-else :api="api" :workspace-id="workspace.id" />
    </KeepAlive>
  </section>
</template>

<style>
.settings { overflow-wrap: anywhere; }
.settings form { grid-template-columns: minmax(0,1fr); gap: 20px; }
.settings form p { margin: 0; }
.settings .muted { font-size: 13px; }
.settings .policy-heading, .settings .actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.settings .policy-heading { justify-content: space-between; }
.settings .actions { border-top: 1px solid var(--line); padding-top: 16px; }
.settings .rule { padding: 14px; background: var(--soft); border-radius: 8px; }
.settings .rule p { margin-top: 5px; }
.settings .rule label { display: flex; align-items: center; }
.settings .rule input { flex: none; }
.settings .rule .warning { color: #983419; margin-top: 10px; }
</style>
