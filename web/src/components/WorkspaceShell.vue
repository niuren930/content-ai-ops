<script setup lang="ts">
import type { Asset, AuditEvent, Member, PageKey, User, Workspace } from '../types/api'
import AssetsPanel from './AssetsPanel.vue'
import AuditPanel from './AuditPanel.vue'
import MembersPanel from './MembersPanel.vue'
import OverviewPanel from './OverviewPanel.vue'

const props = defineProps<{
  user: User | null
  workspaces: Workspace[]
  selectedWorkspaceId: string
  selectedWorkspace: Workspace | null
  page: PageKey
  assets: Asset[]
  members: Member[]
  auditEvents: AuditEvent[]
  membersDenied: boolean
  auditDenied: boolean
  errorMessage: string
  busy: boolean
}>()

const emit = defineEmits<{
  (event: 'switchWorkspace', workspaceId: string): void
  (event: 'setPage', page: PageKey): void
  (event: 'logout'): void
  (event: 'createWorkspace', name: string): void
  (event: 'createAsset', title: string): void
}>()

/** 读取下拉框当前值并通知状态层切换工作空间。 */
function onWorkspaceChange(event: Event) {
  emit('switchWorkspace', (event.target as HTMLSelectElement).value)
}
</script>

<template>
  <div class="app-shell">
    <aside class="sidebar">
      <div class="brand"><span class="brand-mark small">CA</span><strong>Content AI Ops</strong></div>
      <div class="workspace-picker">
        <span>当前工作空间</span>
        <select :value="props.selectedWorkspaceId" @change="onWorkspaceChange">
          <option value="" disabled>请选择工作空间</option>
          <option v-for="item in props.workspaces" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
      </div>
      <nav>
        <button type="button" :class="{ current: props.page === 'overview' }" @click="emit('setPage', 'overview')">
          概览
        </button>
        <button type="button" :class="{ current: props.page === 'assets' }" @click="emit('setPage', 'assets')">
          内容资产
        </button>
        <button type="button" :class="{ current: props.page === 'members' }" @click="emit('setPage', 'members')">
          成员与权限
        </button>
        <button type="button" :class="{ current: props.page === 'audit' }" @click="emit('setPage', 'audit')">
          审计记录
        </button>
      </nav>
      <div class="sidebar-footer">
        <span>{{ props.user?.displayName }}</span>
        <button type="button" @click="emit('logout')">退出登录</button>
      </div>
    </aside>

    <main class="content">
      <header class="topbar">
        <div>
          <span class="muted">工作空间</span>
          <h2>{{ props.selectedWorkspace?.name || '尚未创建工作空间' }}</h2>
        </div>
        <span class="user-pill">{{ props.user?.username }}</span>
      </header>
      <p v-if="props.errorMessage" class="notice page-notice">{{ props.errorMessage }}</p>

      <OverviewPanel
        v-if="props.page === 'overview'"
        :asset-count="props.assets.length"
        :member-count="props.members.length"
        :audit-count="props.auditEvents.length"
        :busy="props.busy"
        @create-workspace="emit('createWorkspace', $event)"
      />
      <AssetsPanel
        v-else-if="props.page === 'assets'"
        :assets="props.assets"
        :busy="props.busy"
        @create-asset="emit('createAsset', $event)"
      />
      <MembersPanel
        v-else-if="props.page === 'members'"
        :members="props.members"
        :denied="props.membersDenied"
      />
      <AuditPanel v-else :events="props.auditEvents" :denied="props.auditDenied" />
    </main>
  </div>
</template>
