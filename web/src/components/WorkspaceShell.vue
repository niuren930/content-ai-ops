<script setup lang="ts">
import { ref, watch } from 'vue'
import BrandMark from './BrandMark.vue'
import UiIcon from './UiIcon.vue'
import RequestFeedback from './RequestFeedback.vue'
import type { Asset, AssetFile, AdminListState, AuditEvent, Member, MemberAudienceUpdate, MemberUpdate, PageKey, User, Workspace, WorkspaceOptions, WorkspaceRole, WorkspacePermission, WorkOrderPrefill } from '../types/api'
import AssetsPanel from './AssetsPanel.vue'
import AuditPanel from './AuditPanel.vue'
import { modes, preset, sameFeatures } from '../constants/workspaceModes'
import SettingsPanel from './SettingsPanel.vue'
import InvitationPanel from './InvitationPanel.vue'
import MembersPanel from './MembersPanel.vue'
import OverviewPanel from './OverviewPanel.vue'
import type { PlatformApi } from '../api/platform'
import AssetVersionsPanel from './AssetVersionsPanel.vue'
import PlanningPanel from './PlanningPanel.vue'
import WorkOrdersPanel from './WorkOrdersPanel.vue'
import DistributionPanel from './DistributionPanel.vue'
import FeedbackPanel from './FeedbackPanel.vue'
import QuickUpload from './QuickUpload.vue'
import UploadsPanel from './UploadsPanel.vue'
import FileLifecyclePanel from './FileLifecyclePanel.vue'

const props = defineProps<{
  api?: PlatformApi
  currentMembership?: Member | null
  user: User | null
  workspaces: Workspace[]
  selectedWorkspaceId: string
  selectedWorkspace: Workspace | null
  page: PageKey
  assets: Asset[]
  /** 路由指向的制作单，为空时显示看板。 */
  orderId?: string
  selectedAssetId: string
  /** 指定资产的读取结果，允许不在首批资产中。 */
  detailAsset?: Asset | null
  /** 详情加载失败时仅在对应页面内提示。 */
  detailError?: string
  assetFiles: AssetFile[]
  assetFilesHasMore: boolean
  members: Member[]
  auditEvents: AuditEvent[]
  /** 管理页面的独立加载、分页与写入结果。 */
  adminList?: AdminListState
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
  (event: 'featuresChanged', workspace: Workspace): void
  /** 仅重读当前管理列表，追加仅适用于审计。 */
  (event: 'readAdministration', append?: boolean): void
  /** 上传登记后仅同步资产选项，保留导入对账及失败重试状态。 */
  (event: 'refreshAssets'): void
  (event: 'assetRenamed', asset: Asset): void
  (event: 'setPage', page: PageKey): void
  (event: 'logout'): void
  (event: 'createWorkspace', name: string, options: WorkspaceOptions): void
  (event: 'createAsset', title: string): void
  (event: 'addMember', username: string, roles: WorkspaceRole[]): void
  (event: 'updateMember', userId: string, update: MemberUpdate): void
  (event: 'updateMemberAudiences', userId: string, update: MemberAudienceUpdate): void
  (event: 'retryDetail'): void
  (event: 'openOrder', id: string): void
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

/** 仅展示当前空间实际授权的功能。 */
function can(permission: WorkspacePermission) {
  return props.permissions.includes(permission)
}

/** 标明实际组合与预设的差异。 */
function modeLabel(workspace: Workspace) {
  if (!workspace.mode) return ''
  const custom = workspace.enabledFeatures && !sameFeatures(workspace.enabledFeatures, preset(workspace.mode))
  return modes[workspace.mode].name + '模式' + (custom ? ' · 已自定义' : '')
}

/** 页面切换后让键盘和读屏用户直接进入正文；跳过导航链接复用同一焦点。 */
const content = ref<HTMLElement | null>(null)
/** 通过工作台快捷入口切页时，让窄屏横向导航中的当前项保持可见。 */
const navigation = ref<HTMLElement | null>(null)
watch([() => props.page, () => props.selectedWorkspaceId, () => props.selectedAssetId, () => props.orderId], () => {
  const nav = navigation.value
  if (nav && nav.scrollWidth > nav.clientWidth) {
    nav.querySelector('[aria-current="page"]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  }
  content.value?.focus()
}, { flush: 'post' })

/** 仅在成员管理员主动选择配置时打开自己的角色表单。 */
const configureSelf = ref(false)
watch([() => props.page, () => props.selectedWorkspaceId], ([page, workspace], [, previous]) => {
  if (workspace !== previous || page !== 'members') configureSelf.value = false
})

/** 复用成员编辑，不自动勾选或写入任何业务角色。 */
function showOwnRoles() {
  configureSelf.value = true
  emit('setPage', 'members')
}

const workOrderPrefill = ref<WorkOrderPrefill | null>(null)

watch(() => props.selectedWorkspaceId, () => {
  workOrderPrefill.value = null
})

/** 从覆盖结果打开当前正式资产，并把页面切到资源中心。 */
function openAsset(assetId: string) {
  emit('selectAsset', assetId)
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
      <div class="brand"><BrandMark />Content AI Ops</div>
      <label v-if="props.workspaces.length || props.selectedWorkspaceId" class="workspace-picker">
        <span>当前工作空间</span>
        <select :value="props.selectedWorkspaceId" @change="onWorkspaceChange">
          <option value="" disabled>请选择工作空间</option>
          <option v-for="item in props.workspaces" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
      </label>
      <nav ref="navigation" aria-label="工作空间功能">
        <button type="button" :aria-current="props.page === 'overview' ? 'page' : undefined" :class="{ current: props.page === 'overview' }" @click="emit('setPage', 'overview')">
          <UiIcon name="overview" />概览
        </button>
        <span v-if="can('ASSET_READ') || can('FILE_WRITE') || can('PLAN_READ') || can('WORK_ORDER_READ')" class="nav-heading">内容协作</span>
        <button v-if="can('ASSET_READ')" type="button" :aria-current="props.page === 'assets' ? 'page' : undefined" :class="{ current: props.page === 'assets' }" @click="emit('setPage', 'assets')">
          <UiIcon name="assets" />内容资产
        </button>
        <button v-if="can('FILE_WRITE')" type="button" :aria-current="props.page === 'uploads' ? 'page' : undefined" :class="{ current: props.page === 'uploads' }" @click="emit('setPage', 'uploads')">
          <UiIcon name="uploads" />上传与导入
        </button>
        <button v-if="can('PLAN_READ')" type="button" :aria-current="props.page === 'planning' ? 'page' : undefined" :class="{ current: props.page === 'planning' }" @click="emit('setPage', 'planning')">
          <UiIcon name="planning" />计划与缺口
        </button>
        <button v-if="can('WORK_ORDER_READ')" type="button" :aria-current="props.page === 'work-orders' ? 'page' : undefined" :class="{ current: props.page === 'work-orders' }" @click="emit('setPage', 'work-orders')">
          <UiIcon name="work-orders" />制作与审核
        </button>
        <span v-if="can('RELEASE_READ') || can('CLAIM_READ') || can('FEEDBACK_READ') || can('EXPORT_DATA')" class="nav-heading">分发与反馈</span>
        <button v-if="can('RELEASE_READ') || can('CLAIM_READ')" type="button" :aria-current="props.page === 'distribution' ? 'page' : undefined" :class="{ current: props.page === 'distribution' }" @click="emit('setPage', 'distribution')">
          <UiIcon name="distribution" />发布与领取
        </button>
        <button v-if="can('FEEDBACK_READ') || can('EXPORT_DATA')" type="button" :aria-current="props.page === 'feedback' ? 'page' : undefined" :class="{ current: props.page === 'feedback' }" @click="emit('setPage', 'feedback')">
          <UiIcon name="feedback" />{{ can('FEEDBACK_READ') ? '反馈与报表' : '业务导出' }}
        </button>
        <span v-if="can('WORKSPACE_MANAGE_MEMBERS') || can('WORKSPACE_VIEW_AUDIT')" class="nav-heading">空间管理</span>
        <button v-if="can('WORKSPACE_MANAGE_MEMBERS')" type="button" :aria-current="props.page === 'members' ? 'page' : undefined" :class="{ current: props.page === 'members' }" @click="emit('setPage', 'members')">
          <UiIcon name="members" />成员与权限
        </button>
        <button v-if="can('WORKSPACE_MANAGE_MEMBERS')" type="button" :aria-current="props.page === 'settings' ? 'page' : undefined" :class="{ current: props.page === 'settings' }" @click="emit('setPage', 'settings')">
          <UiIcon name="settings" />系统设置
        </button>
        <button v-if="can('WORKSPACE_VIEW_AUDIT')" type="button" :aria-current="props.page === 'audit' ? 'page' : undefined" :class="{ current: props.page === 'audit' }" @click="emit('setPage', 'audit')">
          <UiIcon name="audit" />审计记录
        </button>
      </nav>
      <div class="sidebar-footer">
        <span class="avatar" :title="props.user?.username" aria-hidden="true">{{ props.user?.displayName.slice(0, 1) }}</span>
        <span class="account-name">{{ props.user?.displayName }}<small v-if="props.user?.username !== props.user?.displayName">{{ props.user?.username }}</small></span>
        <button type="button" aria-label="退出登录" title="退出登录" @click="emit('logout')"><UiIcon name="logout" /></button>
      </div>
    </aside>

    <main id="workspace-content" ref="content" class="content" tabindex="-1" :aria-busy="props.workspaceLoading">
      <header class="topbar">
        <div>
          <h2>{{ props.selectedWorkspace?.name || '开始使用' }}</h2>
          <small v-if="props.selectedWorkspace?.mode" class="muted">{{ modeLabel(props.selectedWorkspace) }}</small>
        </div>
        <button v-if="props.selectedWorkspaceId || props.workspaceLoadFailed" class="quiet" type="button" :disabled="props.workspaceLoading" aria-label="刷新工作空间" title="刷新工作空间" @click="emit('refreshWorkspace')"><UiIcon name="refresh" />刷新</button>
      </header>
      <RequestFeedback :error="props.errorMessage" :pending="props.workspaceLoading || props.busy" reload-label="重新读取工作空间" @reload="emit('refreshWorkspace')" />

      <p v-if="props.workspaceLoading" role="status">正在加载工作空间…</p>
      <div v-else-if="props.workspaceLoadFailed" class="panel">
        <h1>工作空间数据加载失败</h1>
        <p>请重新读取工作空间，或使用左侧选择器切换空间。</p>
      </div>
      <template v-else-if="props.page === 'overview'">
        <OverviewPanel
          :key="props.selectedWorkspaceId"
          :api="props.api"
          :workspace-id="props.selectedWorkspaceId"
          :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
          :permissions="props.permissions"
          :assets="props.assets"
          :busy="props.busy"
          @create-workspace="(name, options) => emit('createWorkspace', name, options)"
          @set-page="emit('setPage', $event)"
          @open-asset="openAsset"
          @show-order="emit('openOrder', $event)"
          @configure-self="showOwnRoles"
        >
          <template v-if="props.api && can('FILE_WRITE') && can('ASSET_READ') && can('ASSET_WRITE')" #upload>
            <QuickUpload :api="props.api" :workspace-id="props.selectedWorkspaceId" :permissions="props.permissions"
              @changed="emit('refreshAssets')" @open-asset="openAsset" @show-queue="emit('setPage', 'uploads')" />
          </template>
        </OverviewPanel>
        <InvitationPanel v-if="props.api" :key="props.user?.id" :api="props.api" @joined="emit('refreshWorkspace')" />
      </template>
      <template v-else-if="props.page === 'assets' && can('ASSET_READ')">
      <AssetsPanel
        :key="props.selectedWorkspaceId"
        :assets="props.assets"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :selected-asset-id="props.selectedAssetId"
        :detail-asset="props.detailAsset"
        :detail-error="props.detailError"
        :can-read-files="can('FILE_READ')"
        :simple="props.selectedWorkspace?.mode === 'SIMPLE'"
        @retry-detail="emit('retryDetail')"
        :asset-files="props.assetFiles"
        :asset-files-has-more="props.assetFilesHasMore"
        :busy="props.busy"
        :file-busy="props.fileBusy"
        :can-create="can('ASSET_WRITE')"
        :can-upload="can('FILE_WRITE')"
        @create-asset="emit('createAsset', $event)"
        @renamed="emit('assetRenamed', $event)"
        @select-asset="emit('selectAsset', $event)"
        @refresh-asset-files="emit('refreshAssetFiles')"
        @upload-asset-file="forwardUploadAssetFile"
        @load-more-asset-files="emit('loadMoreAssetFiles')"
        @download-asset-file="emit('downloadAssetFile', $event)"
      >
        <template v-if="props.api && can('FILE_WRITE') && can('ASSET_READ') && can('ASSET_WRITE')" #upload>
          <QuickUpload :api="props.api" :workspace-id="props.selectedWorkspaceId" :permissions="props.permissions"
              @changed="emit('refreshAssets')" @open-asset="openAsset" @show-queue="emit('setPage', 'uploads')" />
        </template>
        <template #default="{ asset }">
          <AssetVersionsPanel
            v-if="props.api"
            :key="`${props.selectedWorkspaceId}/${props.selectedAssetId}`"
            :api="props.api"
            :workspace-id="props.selectedWorkspaceId"
            :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
            :asset="asset"
            :files="props.assetFiles"
            :user-id="props.user?.id ?? ''"
            :permissions="props.permissions"
            :operator="props.currentMembership?.roles.includes('OPERATOR') ?? false"
            @changed="emit('versionChanged')"
          />
        </template>
      </AssetsPanel>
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
        :order-id="props.orderId"
        @open-order="emit('openOrder', $event)"
        :prefill="workOrderPrefill"
        @prefill-consumed="workOrderPrefill = null"
      />
      <DistributionPanel
        :user-id="props.user?.id"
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
        :user-id="props.user?.id"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
        :permissions="props.permissions"
      />
      <MembersPanel
        v-else-if="props.page === 'members' && can('WORKSPACE_MANAGE_MEMBERS')"
        :state="props.adminList"
        :user-id="props.user?.id"
        @refresh="emit('readAdministration')"
        :key="props.selectedWorkspaceId"
        :members="props.members"
        :initial-member="configureSelf ? props.currentMembership : null"
        :denied="props.membersDenied"
        :busy="props.memberBusy"
        @add-member="forwardAddMember"
        @update-member="forwardUpdateMember"
        @update-member-audiences="forwardUpdateMemberAudiences"
      >
        <InvitationPanel v-if="props.api && !props.membersDenied" :api="props.api" :workspace-id="props.selectedWorkspaceId" :timezone="props.selectedWorkspace?.timezone" />
      </MembersPanel>
      <SettingsPanel v-else-if="props.page === 'settings' && can('WORKSPACE_MANAGE_MEMBERS') && props.api && props.selectedWorkspace"
        :key="props.selectedWorkspaceId" :api="props.api" :workspace="props.selectedWorkspace" @changed="emit('featuresChanged', $event)" />
      <AuditPanel v-else-if="props.page === 'audit' && can('WORKSPACE_VIEW_AUDIT')"
        :key="props.selectedWorkspaceId" :workspace-id="props.selectedWorkspaceId" :api="props.api"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'" :events="props.auditEvents" :denied="props.auditDenied" :state="props.adminList"
        @refresh="emit('readAdministration', $event)" />
      <div v-else class="notice">
        <p role="alert">当前角色无权打开此页面，请返回概览或重新选择工作空间。</p>
        <button class="secondary" type="button" @click="emit('setPage', 'overview')">返回概览</button>
      </div>
      <details v-if="!props.selectedAssetId && !props.workspaceLoading && !props.workspaceLoadFailed && props.page === 'assets' && can('ASSET_READ') && props.api && can('FILE_READ')" class="archive-details">
        <summary>文件归档与保留</summary>
        <FileLifecyclePanel :key="`files/${props.selectedWorkspaceId}`" :api="props.api" :workspace-id="props.selectedWorkspaceId" :permissions="props.permissions" @changed="emit('refreshWorkspace')" />
      </details>
    </main>
  </div>
</template>
