<script setup lang="ts">
import { ref, watch } from 'vue'
import RequestFeedback from './RequestFeedback.vue'
import type { Asset, AssetFile, AuditEvent, Member, MemberAudienceUpdate, MemberUpdate, PageKey, User, Workspace, WorkspaceRole, WorkspacePermission, WorkOrderPrefill } from '../types/api'
import AssetsPanel from './AssetsPanel.vue'
import AuditPanel from './AuditPanel.vue'
import OperationsPanel from './OperationsPanel.vue'
import UploadPolicyPanel from './UploadPolicyPanel.vue'
import InvitationPanel from './InvitationPanel.vue'
import MembersPanel from './MembersPanel.vue'
import OverviewPanel from './OverviewPanel.vue'
import type { PlatformApi } from '../api/platform'
import AssetVersionsPanel from './AssetVersionsPanel.vue'
import PlanningPanel from './PlanningPanel.vue'
import WorkOrdersPanel from './WorkOrdersPanel.vue'
import DistributionPanel from './DistributionPanel.vue'
import FeedbackPanel from './FeedbackPanel.vue'
import UploadsPanel from './UploadsPanel.vue'
import FileLifecyclePanel from './FileLifecyclePanel.vue'
import FileRetentionPanel from './FileRetentionPanel.vue'

const props = defineProps<{
  api?: PlatformApi
  currentMembership?: Member | null
  user: User | null
  workspaces: Workspace[]
  selectedWorkspaceId: string
  selectedWorkspace: Workspace | null
  page: PageKey
  assets: Asset[]
  selectedAssetId: string
  assetFiles: AssetFile[]
  assetFilesHasMore: boolean
  members: Member[]
  auditEvents: AuditEvent[]
  membersDenied: boolean
  auditDenied: boolean
  permissions: WorkspacePermission[]
  workspaceLoading: boolean
  /** 读取失败时提供恢复出口，避免展示空业务结果。 */
  workspaceLoadFailed?: boolean
  memberBusy: boolean
  errorMessage: string
  busy: boolean
  fileBusy: boolean
}>()

const emit = defineEmits<{
  (event: 'switchWorkspace', workspaceId: string): void
  (event: 'refreshWorkspace'): void
  /** 上传登记后仅同步资产选项，保留导入对账及失败重试状态。 */
  (event: 'refreshAssets'): void
  (event: 'setPage', page: PageKey): void
  (event: 'logout'): void
  (event: 'createWorkspace', name: string): void
  (event: 'createAsset', title: string): void
  (event: 'addMember', username: string, roles: WorkspaceRole[]): void
  (event: 'updateMember', userId: string, update: MemberUpdate): void
  (event: 'updateMemberAudiences', userId: string, update: MemberAudienceUpdate): void
  (event: 'selectAsset', assetId: string): void
  (event: 'refreshAssetFiles'): void
  (event: 'uploadAssetFile', assetId: string, file: File): void
  (event: 'loadMoreAssetFiles'): void
  (event: 'downloadAssetFile', file: AssetFile): void
  (event: 'versionChanged'): void
}>()

/** 读取下拉框当前值并通知状态层切换工作空间。 */
function onWorkspaceChange(event: Event) {
  emit('switchWorkspace', (event.target as HTMLSelectElement).value)
}

/** 将资产文件上传事件的两个参数显式转发给根组件。 */
function forwardUploadAssetFile(assetId: string, file: File) {
  emit('uploadAssetFile', assetId, file)
}

function forwardAddMember(username: string, roles: WorkspaceRole[]) {
  emit('addMember', username, roles)
}

function forwardUpdateMember(userId: string, update: MemberUpdate) {
  emit('updateMember', userId, update)
}

function forwardUpdateMemberAudiences(userId: string, update: MemberAudienceUpdate) {
  emit('updateMemberAudiences', userId, update)
}

function can(permission: WorkspacePermission) {
  return props.permissions.includes(permission)
}

/** 页面切换后让键盘和读屏用户直接进入正文；跳过导航链接复用同一焦点。 */
const content = ref<HTMLElement | null>(null)
watch([() => props.page, () => props.selectedWorkspaceId], () => {
  content.value?.focus()
}, { flush: 'post' })

const workOrderPrefill = ref<WorkOrderPrefill | null>(null)

watch(() => props.selectedWorkspaceId, () => {
  workOrderPrefill.value = null
})

/** 从覆盖结果打开当前正式资产，并把页面切到资源中心。 */
function openAsset(assetId: string) {
  emit('selectAsset', assetId)
  emit('setPage', 'assets')
}

/** 将缺口上下文带到制作单页面，便于运营直接派单。 */
function openWorkOrder(prefill: WorkOrderPrefill) {
  workOrderPrefill.value = prefill
  emit('setPage', 'work-orders')
}
</script>

<template>
  <div class="app-shell">
    <a class="skip-link" href="#workspace-content" @click.prevent="content?.focus()">跳到主要内容</a>
    <aside class="sidebar">
      <div class="brand"><span class="brand-mark small">CA</span><strong>Content AI Ops</strong></div>
      <label class="workspace-picker">
        <span>当前工作空间</span>
        <select :value="props.selectedWorkspaceId" @change="onWorkspaceChange">
          <option value="" disabled>请选择工作空间</option>
          <option v-for="item in props.workspaces" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
      </label>
      <nav aria-label="工作空间功能">
        <button type="button" :aria-current="props.page === 'overview' ? 'page' : undefined" :class="{ current: props.page === 'overview' }" @click="emit('setPage', 'overview')">
          概览
        </button>
        <button v-if="can('ASSET_READ')" type="button" :aria-current="props.page === 'assets' ? 'page' : undefined" :class="{ current: props.page === 'assets' }" @click="emit('setPage', 'assets')">
          内容资产
        </button>
        <button v-if="can('FILE_WRITE')" type="button" :aria-current="props.page === 'uploads' ? 'page' : undefined" :class="{ current: props.page === 'uploads' }" @click="emit('setPage', 'uploads')">
          上传与导入
        </button>
        <button v-if="can('PLAN_READ')" type="button" :aria-current="props.page === 'planning' ? 'page' : undefined" :class="{ current: props.page === 'planning' }" @click="emit('setPage', 'planning')">
          计划与缺口
        </button>
        <button v-if="can('WORK_ORDER_READ')" type="button" :aria-current="props.page === 'work-orders' ? 'page' : undefined" :class="{ current: props.page === 'work-orders' }" @click="emit('setPage', 'work-orders')">
          制作与审核
        </button>
        <button v-if="can('RELEASE_READ') || can('CLAIM_READ')" type="button" :aria-current="props.page === 'distribution' ? 'page' : undefined" :class="{ current: props.page === 'distribution' }" @click="emit('setPage', 'distribution')">
          发布与领取
        </button>
        <button v-if="can('FEEDBACK_READ') || can('EXPORT_DATA')" type="button" :aria-current="props.page === 'feedback' ? 'page' : undefined" :class="{ current: props.page === 'feedback' }" @click="emit('setPage', 'feedback')">
          反馈与导出
        </button>
        <button v-if="can('WORKSPACE_MANAGE_MEMBERS')" type="button" :aria-current="props.page === 'members' ? 'page' : undefined" :class="{ current: props.page === 'members' }" @click="emit('setPage', 'members')">
          成员与权限
        </button>
        <button v-if="can('WORKSPACE_VIEW_AUDIT')" type="button" :aria-current="props.page === 'audit' ? 'page' : undefined" :class="{ current: props.page === 'audit' }" @click="emit('setPage', 'audit')">
          审计记录
        </button>
      </nav>
      <div class="sidebar-footer">
        <span>{{ props.user?.displayName }}</span>
        <button type="button" @click="emit('logout')">退出登录</button>
      </div>
    </aside>

    <main id="workspace-content" ref="content" class="content" tabindex="-1" :aria-busy="props.workspaceLoading">
      <header class="topbar">
        <div>
          <span class="muted">工作空间</span>
          <h2>{{ props.selectedWorkspace?.name || '尚未创建工作空间' }}</h2>
        </div>
        <div class="inline-form"><button v-if="props.selectedWorkspaceId || props.workspaceLoadFailed" class="secondary" type="button" :disabled="props.workspaceLoading" @click="emit('refreshWorkspace')">刷新工作空间</button><span class="user-pill">{{ props.user?.username }}</span></div>
      </header>
      <RequestFeedback :error="props.errorMessage" :pending="props.workspaceLoading || props.busy" reload-label="重新读取工作空间" @reload="emit('refreshWorkspace')" />

      <p v-if="props.workspaceLoading" role="status">正在加载工作空间…</p>
      <div v-else-if="props.workspaceLoadFailed" class="panel">
        <h1>工作空间数据加载失败</h1>
        <p>请重新读取工作空间，或使用左侧选择器切换空间。</p>
      </div>
      <template v-else-if="props.page === 'overview'">
      <OverviewPanel
        :asset-count="can('ASSET_READ') ? props.assets.length : null"
        :member-count="can('WORKSPACE_MANAGE_MEMBERS') ? props.members.length : null"
        :audit-count="can('WORKSPACE_VIEW_AUDIT') ? props.auditEvents.length : null"
        :busy="props.busy"
        @create-workspace="emit('createWorkspace', $event)"
      />
      <InvitationPanel v-if="props.api" :key="props.user?.id" :api="props.api" @joined="emit('refreshWorkspace')" />
      </template>
      <template v-else-if="props.page === 'assets' && can('ASSET_READ')">
      <AssetsPanel
        :key="props.selectedWorkspaceId"
        :assets="props.assets"
        :selected-asset-id="props.selectedAssetId"
        :asset-files="props.assetFiles"
        :asset-files-has-more="props.assetFilesHasMore"
        :busy="props.busy"
        :file-busy="props.fileBusy"
        :can-create="can('ASSET_WRITE')"
        :can-upload="can('FILE_WRITE')"
        @create-asset="emit('createAsset', $event)"
        @select-asset="emit('selectAsset', $event)"
        @refresh-asset-files="emit('refreshAssetFiles')"
        @upload-asset-file="forwardUploadAssetFile"
        @load-more-asset-files="emit('loadMoreAssetFiles')"
        @download-asset-file="emit('downloadAssetFile', $event)"
      />
      <FileLifecyclePanel v-if="props.api && can('FILE_READ')" :key="`files/${props.selectedWorkspaceId}`" :api="props.api" :workspace-id="props.selectedWorkspaceId" :permissions="props.permissions" @changed="emit('refreshWorkspace')" />
      </template>
      <UploadsPanel
        v-else-if="props.page === 'uploads' && can('FILE_WRITE') && props.api"
        :key="`uploads/${props.selectedWorkspaceId}`"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :assets="props.assets"
        :permissions="props.permissions"
        @changed="emit('refreshAssets')"
        @open-asset="openAsset"
      />
      <PlanningPanel
        v-else-if="props.page === 'planning' && can('PLAN_READ') && props.api"
        :key="`planning/${props.selectedWorkspaceId}`"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
        :permissions="props.permissions"
        @open-asset="openAsset"
        @open-work-order="openWorkOrder"
      />
      <WorkOrdersPanel
        v-else-if="props.page === 'work-orders' && can('WORK_ORDER_READ') && props.api"
        :key="`work-orders/${props.selectedWorkspaceId}`"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
        :user-id="props.user?.id ?? ''"
        :permissions="props.permissions"
        :prefill="workOrderPrefill"
        @prefill-consumed="workOrderPrefill = null"
      />
      <DistributionPanel
        v-else-if="props.page === 'distribution' && (can('RELEASE_READ') || can('CLAIM_READ')) && props.api"
        :key="`distribution/${props.selectedWorkspaceId}`"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
        :permissions="props.permissions"
      />
      <FeedbackPanel
        v-else-if="props.page === 'feedback' && (can('FEEDBACK_READ') || can('EXPORT_DATA')) && props.api"
        :key="`feedback/${props.selectedWorkspaceId}`"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
        :permissions="props.permissions"
      />
      <template v-else-if="props.page === 'members' && can('WORKSPACE_MANAGE_MEMBERS')">
      <MembersPanel
        :key="props.selectedWorkspaceId"
        :members="props.members"
        :denied="props.membersDenied"
        :busy="props.memberBusy"
        @add-member="forwardAddMember"
        @update-member="forwardUpdateMember"
        @update-member-audiences="forwardUpdateMemberAudiences"
      />
      <InvitationPanel v-if="props.api && !props.membersDenied" :key="`invite/${props.selectedWorkspaceId}`" :api="props.api" :workspace-id="props.selectedWorkspaceId" />
      <FileRetentionPanel v-if="props.api" :key="`retention/${props.selectedWorkspaceId}`" :api="props.api" :workspace-id="props.selectedWorkspaceId" />
      </template>
      <template v-else-if="props.page === 'audit' && can('WORKSPACE_VIEW_AUDIT')">
        <AuditPanel :events="props.auditEvents" :denied="props.auditDenied">
          <OperationsPanel v-if="props.api && !props.auditDenied" :key="props.selectedWorkspaceId" :api="props.api" :workspace-id="props.selectedWorkspaceId" />
        </AuditPanel>
      </template>
      <div v-else class="notice">
        <p role="alert">当前角色无权打开此页面，请返回概览或重新选择工作空间。</p>
        <button class="secondary" type="button" @click="emit('setPage', 'overview')">返回概览</button>
      </div>
      <UploadPolicyPanel v-if="!props.workspaceLoading && !props.workspaceLoadFailed && props.page === 'members' && can('WORKSPACE_MANAGE_MEMBERS') && props.api" :key="'upload-policy-' + props.selectedWorkspaceId" :api="props.api" :workspace-id="props.selectedWorkspaceId" />
      <AssetVersionsPanel
        v-if="!props.workspaceLoading && !props.workspaceLoadFailed && props.page === 'assets' && can('ASSET_READ') && props.api && props.assets.find(asset => asset.id === props.selectedAssetId)"
        :key="`${props.selectedWorkspaceId}/${props.selectedAssetId}`"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
        :asset="props.assets.find(asset => asset.id === props.selectedAssetId)!"
        :files="props.assetFiles"
        :user-id="props.user?.id ?? ''"
        :permissions="props.permissions"
        :operator="props.currentMembership?.roles.includes('OPERATOR') ?? false"
        @changed="emit('versionChanged')"
      />
    </main>
  </div>
</template>
