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
  selectedAssetId,
  assetFiles,
  assetFilesHasMore,
  members,
  auditEvents,
  membersDenied,
  auditDenied,
  page,
  authMode,
  authNotice,
  errorMessage,
  busy,
  fileBusy,
  isLoggedIn,
  restoreSession,
  authenticate,
  createWorkspace,
  createAsset,
  selectAsset,
  refreshAssetFiles,
  uploadAssetFile,
  loadMoreAssetFiles,
  downloadAssetFile,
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
    :selected-asset-id="selectedAssetId"
    :asset-files="assetFiles"
    :asset-files-has-more="assetFilesHasMore"
    :members="members"
    :audit-events="auditEvents"
    :members-denied="membersDenied"
    :audit-denied="auditDenied"
    :error-message="errorMessage"
    :busy="busy"
    :file-busy="fileBusy"
    @switch-workspace="switchWorkspace"
    @set-page="setPage"
    @logout="logout"
    @create-workspace="createWorkspace"
    @create-asset="createAsset"
    @select-asset="selectAsset"
    @refresh-asset-files="refreshAssetFiles"
    @upload-asset-file="uploadAssetFile"
    @load-more-asset-files="loadMoreAssetFiles"
    @download-asset-file="downloadAssetFile"
  />
</template>
