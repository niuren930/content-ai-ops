<script setup lang="ts">
import { onMounted } from 'vue'
import AuthPanel from './components/AuthPanel.vue'
import WorkspaceShell from './components/WorkspaceShell.vue'
import { usePlatform } from './composables/usePlatform'

const {
  user,
  workspaces,
  selectedWorkspaceId,
  selectedWorkspace,
  assets,
  members,
  auditEvents,
  membersDenied,
  auditDenied,
  page,
  authMode,
  authNotice,
  errorMessage,
  busy,
  isLoggedIn,
  restoreSession,
  authenticate,
  createWorkspace,
  createAsset,
  switchWorkspace,
  logout,
  setAuthMode,
  setPage,
} = usePlatform()

// 首次挂载时尝试用本地令牌恢复会话，成功后再加载工作空间数据。
onMounted(() => {
  void restoreSession()
})
</script>

<template>
  <AuthPanel
    v-if="!isLoggedIn"
    :mode="authMode"
    :busy="busy"
    :error-message="errorMessage"
    :notice="authNotice"
    @update:mode="setAuthMode"
    @authenticate="authenticate"
  />
  <WorkspaceShell
    v-else
    :user="user"
    :workspaces="workspaces"
    :selected-workspace-id="selectedWorkspaceId"
    :selected-workspace="selectedWorkspace"
    :page="page"
    :assets="assets"
    :members="members"
    :audit-events="auditEvents"
    :members-denied="membersDenied"
    :audit-denied="auditDenied"
    :error-message="errorMessage"
    :busy="busy"
    @switch-workspace="switchWorkspace"
    @set-page="setPage"
    @logout="logout"
    @create-workspace="createWorkspace"
    @create-asset="createAsset"
  />
</template>
