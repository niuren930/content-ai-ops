<script setup lang="ts">
import IndustryModules from './IndustryModules.vue'
import ContentTypesPanel from './ContentTypesPanel.vue'
import { ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { Workspace } from '../types/api'
import WorkspaceFeaturesPanel from './WorkspaceFeaturesPanel.vue'
import UploadPolicyPanel from './UploadPolicyPanel.vue'
import FileRetentionPanel from './FileRetentionPanel.vue'

defineProps<{
  /** 只使用已通过当前空间权限校验的会话。 */
  api: PlatformApi
  /** 系统设置只对当前工作空间生效。 */
  workspace: Workspace
}>()
/** 同一空间切换策略保留未保存输入，切空间由外壳销毁实例。 */
const tab = ref<'upload' | 'retention' | 'features' | 'types' | 'industry'>('upload')
const emit = defineEmits<{ changed: [workspace: Workspace] }>()
</script>

<template>
  <section class="page-section settings">
    <div class="page-heading">
      <div><h1>系统设置</h1><p class="muted">以下策略仅适用于「{{ workspace.name }}」 · {{ workspace.timezone }}</p></div>
    </div>
    <nav class="subnav-tabs" aria-label="空间策略">
      <button :class="{ active: tab === 'upload' }" :aria-pressed="tab === 'upload'" @click="tab = 'upload'">上传与配额</button>
      <button :class="{ active: tab === 'retention' }" :aria-pressed="tab === 'retention'" @click="tab = 'retention'">保留与清理</button>
      <button :class="{ active: tab === 'features' }" :aria-pressed="tab === 'features'" @click="tab = 'features'">模式与功能</button>
      <button :class="{ active: tab === 'types' }" :aria-pressed="tab === 'types'" @click="tab = 'types'">资料类型与审核</button>
      <button :class="{ active: tab === 'industry' }" :aria-pressed="tab === 'industry'" @click="tab = 'industry'">行业能力</button>
    </nav>
    <KeepAlive exclude="IndustryModules">
      <WorkspaceFeaturesPanel v-if="tab === 'features'" :api="api" :workspace="workspace" @changed="emit('changed', $event)" />
      <IndustryModules v-else-if="tab === 'industry'" :api="api" :workspace="workspace" />
      <ContentTypesPanel v-else-if="tab === 'types'" :api="api" :workspace-id="workspace.id" />
      <FileRetentionPanel v-else-if="tab === 'retention'" :api="api" :workspace-id="workspace.id" />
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
