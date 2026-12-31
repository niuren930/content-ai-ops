<script setup lang="ts">
import { onMounted, provide, ref } from 'vue'
import { scanConfigKey, type ScanConfig } from './composables/useScanner'
import NetworkStatus from './components/NetworkStatus.vue'
import AuthPanel from './components/AuthPanel.vue'
import { RouterView, useRouter } from 'vue-router'
import { useWorkspaceNavigation } from './composables/useWorkspaceNavigation'
import { usePlatform } from './composables/usePlatform'

const platform = usePlatform()
/** 读取失败时保留未知提示，不能阻断会话恢复。 */
const scanConfig = ref<ScanConfig | null>(null)
provide(scanConfigKey, scanConfig)
const {
  api,
  currentMembership,
  user,
  workspaces,
  selectedWorkspaceId,
  selectedWorkspace,
  assets,
  detailAsset,
  detailError,
  openDetail,
  assetFiles,
  assetFilesError,
  assetFilesHasMore,
  members,
  auditEvents,
  adminList,
  readAdministration,
  membersDenied,
  auditDenied,
  permissions,
  workspaceLoading,
  workspaceLoadFailed,
  sessionRestoring,
  sessionRecoverable,
  memberBusy,
  page,
  authMode,
  authNotice,
  errorMessage,
  busy,
  fileBusy,
  isLoggedIn,
  restoreSession,
  authenticate,
  addMember,
  updateMember,
  updateMemberAudiences,
  refreshAssetFiles,
  refreshAsset,
  refreshAssets,
  assetRenamed,
  uploadAssetFile,
  loadMoreAssetFiles,
  downloadAssetFile,
  refreshWorkspace,
  featuresChanged,
  logout,
  setAuthMode,
} = platform
const { navigate, enterJoinedWorkspace, openAsset, detailId, openOrder, orderId, createWorkspace, createAsset } = useWorkspaceNavigation(platform, useRouter())

// 首次挂载时尝试用本地令牌恢复会话，成功后再加载工作空间数据。
onMounted(() => {
  void restoreSession()
  void api.scanConfig().then(value => { scanConfig.value = value }).catch(() => { scanConfig.value = null })
})
</script>

<template>
  <NetworkStatus />
  <AuthPanel
    v-if="!isLoggedIn"
    :mode="authMode"
    :busy="busy || sessionRestoring"
    :error-message="errorMessage"
    :notice="authNotice"
    :restoring="sessionRestoring"
    :recoverable="sessionRecoverable"
    @restore-session="restoreSession"
    @update:mode="setAuthMode"
    @authenticate="authenticate"
  />
  <RouterView
    v-else
    :user="user"
    :api="api"
    :current-membership="currentMembership"
    :workspaces="workspaces"
    :selected-workspace-id="selectedWorkspaceId"
    :selected-workspace="selectedWorkspace"
    :page="page"
    :assets="assets"
    :order-id="orderId"
    @open-order="openOrder"
    :selected-asset-id="detailId"
    :detail-asset="detailAsset"
    :detail-error="detailError"
    @retry-detail="openDetail(detailId)"
    :asset-files="assetFiles"
    :asset-files-error="assetFilesError"
    :asset-files-has-more="assetFilesHasMore"
    :members="members"
    :audit-events="auditEvents"
    :admin-list="adminList"
    @read-administration="readAdministration"
    :members-denied="membersDenied"
    :audit-denied="auditDenied"
    :permissions="permissions"
    :workspace-loading="workspaceLoading"
    :workspace-load-failed="workspaceLoadFailed"
    :member-busy="memberBusy"
    :error-message="errorMessage"
    :busy="busy"
    :file-busy="fileBusy"
    @switch-workspace="navigate(page, $event)"
    @refresh-workspace="refreshWorkspace"
    @joined="enterJoinedWorkspace"
    @features-changed="featuresChanged"
    @refresh-assets="refreshAssets"
    @asset-renamed="assetRenamed"
    @set-page="navigate"
    @logout="logout"
    @create-workspace="createWorkspace"
    @create-asset="createAsset"
    @add-member="addMember"
    @update-member="updateMember"
    @update-member-audiences="updateMemberAudiences"
    @select-asset="openAsset"
    @refresh-asset-files="refreshAssetFiles"
    @version-changed="refreshAsset"
    @upload-asset-file="uploadAssetFile"
    @load-more-asset-files="loadMoreAssetFiles"
    @download-asset-file="downloadAssetFile"
  />
</template>
