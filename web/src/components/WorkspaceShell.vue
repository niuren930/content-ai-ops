<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { workspaceMenu } from '../constants/workspaceMenu'
import BrandMark from './BrandMark.vue'
import UiIcon from './UiIcon.vue'
import RequestFeedback from './RequestFeedback.vue'
import type { Asset, AssetFile, AdminListState, AuditEvent, Member, MemberAudienceUpdate, MemberUpdate, PageKey, User, Workspace, WorkspaceOptions, WorkspaceRole, WorkspacePermission, WorkOrderPrefill } from '../types/api'
import AssetsPanel from './AssetsPanel.vue'
import AuditPanel from './AuditPanel.vue'
import { modes, preset, sameFeatures } from '../constants/workspaceModes'
import InvitationPanel from './InvitationPanel.vue'
import MembersPanel from './MembersPanel.vue'
import OverviewPanel from './OverviewPanel.vue'
import type { PlatformApi } from '../api/platform'
/** 版本详情仅在进入资产后使用。 */
const AssetVersionsPanel = defineAsyncComponent(() => import('./AssetVersionsPanel.vue'))
import PlanningPanel from './PlanningPanel.vue'
import WorkOrdersPanel from './WorkOrdersPanel.vue'
import DistributionPanel from './DistributionPanel.vue'
import FeedbackPanel from './FeedbackPanel.vue'
import QuickUpload from './QuickUpload.vue'
import UploadsPanel from './UploadsPanel.vue'
/** 文件保留策略与清理操作仅在内容库授权后使用。 */
const FileLifecyclePanel = defineAsyncComponent(() => import('./FileLifecyclePanel.vue'))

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
  /** 当前详情的附件加载失败原因。 */
  assetFilesError?: string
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
  /** 由导航层核对新空间成员身份后再切换。 */
  (event: 'joined', workspaceId: string): void
  (event: 'featuresChanged', workspace: Workspace): void
  /** 仅重读当前管理列表，追加仅适用于审计。 */
  (event: 'readAdministration', append?: boolean): void
  /** 上传登记后仅同步资产选项，保留导入对账及失败重试状态。 */
  (event: 'refreshAssets'): void
  (event: 'assetRenamed', asset: Asset): void
  (event: 'setPage', page: PageKey): void
  (event: 'logout'): void
  (event: 'createWorkspace', name: string, options: WorkspaceOptions): void
  (event: 'createAsset', title: string, folderId?: string): void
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
/** 日常功能和设置分开，只展示获授权的分区。 */
const menu = computed(() => workspaceMenu(props.permissions))
const primary = computed(() => menu.value.filter(item => item.group === 'main'))
const team = computed(() => menu.value.filter(item => item.group === 'team'))
const settings = computed(() => menu.value.filter(item => item.group === 'settings'))
const inSettings = computed(() => settings.value.some(item => item.key === props.page))
/** 小屏可展开协作功能。 */
const expanded = ref(false)
/** 小屏能直接容纳全部入口时，避免将两个常用动作收进更多。 */
const compact = computed(() => primary.value.length + team.value.length + Number(!!settings.value.length) <= 4)
/** 检索词只在当前空间内传递，不写入 URL 或本地存储。 */
const phrase = ref('')
const initialQuery = ref('')
watch(() => props.selectedWorkspaceId, () => { phrase.value = initialQuery.value = '' })
watch(() => props.page, page => {
  if (page !== 'assets') initialQuery.value = ''
})

/** 进入内容库使用原有服务端分页检索。 */
function searchLibrary() {
  if (!can('ASSET_READ') || !phrase.value.trim()) return
  initialQuery.value = phrase.value.trim()
  phrase.value = ''
  emit('setPage', 'assets')
}

watch([() => props.page, () => props.selectedWorkspaceId, () => props.selectedAssetId, () => props.orderId], () => {
  expanded.value = false
  content.value?.focus()
}, { flush: 'post' })

/** 仅在成员管理员主动选择配置时打开自己的角色表单。 */
const configureSelf = ref(false)
/** 首页邀请入口只在本次访问成员页时生效。 */
const inviteTeam = ref(false)

/** 首页直达邀请表单，切换空间后清除。 */
function showInvite() {
  inviteTeam.value = true
  emit('setPage', 'members')
}
watch([() => props.page, () => props.selectedWorkspaceId], ([page, workspace], [, previous]) => {
  if (workspace !== previous || page !== 'members') {
    configureSelf.value = false
    inviteTeam.value = false
  }
})

/** 复用成员编辑，不自动勾选或写入任何业务角色。 */
function showOwnRoles() {
  configureSelf.value = true
  emit('setPage', 'members')
}

const workOrderPrefill = ref<WorkOrderPrefill | null>(null)

/** 较长的工作空间选择器允许按名称查找，保留当前空间防止选中漂移。 */
const spaceQuery = ref('')
const spaceOptions = computed(() => props.workspaces.filter(space => space.id === props.selectedWorkspaceId
  || space.name.toLocaleLowerCase().includes(spaceQuery.value.trim().toLocaleLowerCase())))

watch(() => props.selectedWorkspaceId, () => {
  spaceQuery.value = ''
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
/** 将创建后的高级配置独立加载，避免首页为设置面板下载额外代码。 */
const SettingsPanel = defineAsyncComponent(() => import('./SettingsPanel.vue'))
</script>

<template>
  <div class="app-shell" :class="{ onboarding: !props.selectedWorkspaceId && !props.workspaces.length }">
    <a class="skip-link" href="#workspace-content" @click.prevent="content?.focus()">跳到主要内容</a>
    <aside class="sidebar">
      <div class="brand"><BrandMark />Content AI Ops</div>
      <input v-if="props.workspaces.length > 20" v-model="spaceQuery" type="search" aria-label="按名称查找工作空间" placeholder="查找工作空间" />
      <label v-if="props.workspaces.length || props.selectedWorkspaceId" class="workspace-picker">
        <span>当前工作空间</span>
        <select :value="props.selectedWorkspaceId" @change="onWorkspaceChange">
          <option value="" disabled>请选择工作空间</option>
          <option v-for="item in spaceOptions" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
      </label>
      <nav aria-label="工作空间功能" :class="{ expanded, compact }">
        <button v-for="item in primary" :key="item.key" type="button"
          :aria-current="page === item.key ? 'page' : undefined" :class="{ current: page === item.key }"
          @click="emit('setPage', item.key)"><UiIcon :name="item.key" />{{ item.label }}</button>
        <button v-if="team.length && !compact" class="more-nav" type="button" :aria-expanded="expanded"
          :class="{ current: !expanded && team.some(item => item.key === page) }" @click="expanded = !expanded">
          <UiIcon name="list" />{{ expanded ? '收起' : '更多' }}
        </button>
        <div v-if="team.length" class="team-links">
          <span class="nav-heading">团队协作</span>
          <button v-for="item in team" :key="item.key" type="button"
            :aria-current="page === item.key ? 'page' : undefined" :class="{ current: page === item.key }"
            @click="expanded = false; emit('setPage', item.key)"><UiIcon :name="item.key" />{{ item.label }}</button>
        </div>
        <button v-if="settings[0]" type="button" class="settings-link" :class="{ current: inSettings }"
          :aria-current="inSettings ? 'page' : undefined" @click="emit('setPage', settings[0].key)">
          <UiIcon name="settings" />设置
        </button>
      </nav>
      <div class="sidebar-footer">
        <span class="avatar" :title="props.user?.username" aria-hidden="true">{{ props.user?.displayName.slice(0, 1) }}</span>
        <span class="account-name">{{ props.user?.displayName }}<small v-if="props.user?.username !== props.user?.displayName">{{ props.user?.username }}</small></span>
        <button type="button" aria-label="退出登录" title="退出登录" @click="emit('logout')"><UiIcon name="logout" /></button>
      </div>
    </aside>

    <main id="workspace-content" ref="content" class="content" tabindex="-1" :aria-busy="props.workspaceLoading">
      <header v-if="props.selectedWorkspaceId || props.workspaceLoadFailed" class="topbar">
        <div>
          <h2>{{ props.selectedWorkspace?.name || '开始使用' }}</h2>
          <small v-if="props.selectedWorkspace?.mode" class="muted">{{ modeLabel(props.selectedWorkspace) }}</small>
        </div>
        <form v-if="can('ASSET_READ') && page !== 'assets' && !workspaceLoading" class="library-search" role="search" @submit.prevent="searchLibrary">
          <UiIcon name="search" />
          <input v-model="phrase" type="search" aria-label="搜索内容库"  :placeholder="can('FILE_READ') ? '搜索标题、标签或文件名' : '搜索标题或标签'" maxlength="512" />
          <button class="quiet" type="submit" :disabled="!phrase.trim()" aria-label="搜索"><UiIcon name="arrow" /></button>
        </form>
        <button class="quiet" type="button" :disabled="props.workspaceLoading" aria-label="刷新工作空间" title="刷新工作空间" @click="emit('refreshWorkspace')"><UiIcon name="refresh" />刷新</button>
      </header>
      <RequestFeedback :error="props.errorMessage" :pending="props.workspaceLoading || props.busy" reload-label="重新读取工作空间" @reload="emit('refreshWorkspace')" />

      <nav v-if="inSettings && !workspaceLoading && !workspaceLoadFailed" class="settings-sections" aria-label="空间设置">
        <button v-for="item in settings" :key="item.key" type="button" :aria-current="page === item.key ? 'page' : undefined"
          @click="emit('setPage', item.key)"><UiIcon :name="item.key" />{{ item.label }}</button>
      </nav>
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
          :template-code="props.selectedWorkspace?.templateCode"
          :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
          :permissions="props.permissions"
          :assets="props.assets"
          :busy="props.busy"
          @create-workspace="(name, options) => emit('createWorkspace', name, options)"
          @set-page="emit('setPage', $event)"
          @open-asset="openAsset"
          @show-order="emit('openOrder', $event)"
          :user-id="props.user?.id"
          :display-name="props.user?.displayName"
          @configure-self="showOwnRoles"
          @invite="showInvite"
        >
          <template v-if="props.api && can('FILE_WRITE') && can('ASSET_READ') && can('ASSET_WRITE')" #upload>
            <QuickUpload :api="props.api" :workspace-id="props.selectedWorkspaceId" :permissions="props.permissions"
              @changed="emit('refreshAssets')" @open-asset="openAsset" @show-queue="emit('setPage', 'uploads')" />
          </template>
          <template v-if="props.api" #invitations>
            <InvitationPanel :first="!props.selectedWorkspaceId" :key="props.user?.id" :api="props.api" @joined="emit('joined', $event)" />
          </template>
        </OverviewPanel>
      </template>
      <template v-else-if="props.page === 'assets' && can('ASSET_READ')">
      <AssetsPanel
        :key="props.selectedWorkspaceId"
        :assets="props.assets"
        :api="props.api"
        :workspace-id="props.selectedWorkspaceId"
        :selected-asset-id="props.selectedAssetId"
        :initial-query="initialQuery"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
        :member="props.currentMembership ?? undefined"
        :members="props.members"
        :detail-asset="props.detailAsset"
        :detail-error="props.detailError"
        :can-read-files="can('FILE_READ')"
        :simple="props.selectedWorkspace?.mode === 'SIMPLE'"
        @retry-detail="emit('retryDetail')"
        :asset-files="props.assetFiles"
        :asset-files-error="props.assetFilesError"
        :asset-files-has-more="props.assetFilesHasMore"
        :busy="props.busy"
        :file-busy="props.fileBusy"
        :can-create="can('ASSET_WRITE')"
        :can-upload="can('FILE_WRITE')"
        @create-asset="(title, folderId) => emit('createAsset', title, folderId)"
        @renamed="emit('assetRenamed', $event)"
        @select-asset="emit('selectAsset', $event)"
        @refresh-asset-files="emit('refreshAssetFiles')"
        @upload-asset-file="forwardUploadAssetFile"
        @load-more-asset-files="emit('loadMoreAssetFiles')"
        @download-asset-file="emit('downloadAssetFile', $event)"
      >
        <template v-if="props.api && can('FILE_WRITE') && can('ASSET_READ') && can('ASSET_WRITE')" #upload="{ folder }">
          <QuickUpload :folder="folder" :api="props.api" :workspace-id="props.selectedWorkspaceId" :permissions="props.permissions"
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
            :files-error="props.assetFilesError"
            :user-id="props.user?.id ?? ''"
            :permissions="props.permissions"
            :operator="props.currentMembership?.workspaceAssetWrite ?? props.currentMembership?.roles.includes('OPERATOR') ?? false"
            @changed="emit('versionChanged')"
          />
        </template>
      </AssetsPanel>
      </template>
      <UploadsPanel
        v-else-if="props.page === 'uploads' && can('FILE_WRITE') && props.api"
        :key="`uploads/${props.selectedWorkspaceId}`"
        :timezone="props.selectedWorkspace?.timezone ?? 'UTC'"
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
        :api="props.api" :workspace-id="props.selectedWorkspaceId"
        @refresh-self="emit('refreshWorkspace')"
        :state="props.adminList"
        :user-id="props.user?.id"
        @refresh="emit('readAdministration')"
        :key="props.selectedWorkspaceId"
        :members="props.members"
        :initial-invite="inviteTeam"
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
        <p role="alert">当前角色无权打开此页面，请返回首页或重新选择工作空间。</p>
        <button class="secondary" type="button" @click="emit('setPage', 'overview')">返回首页</button>
      </div>
      <details v-if="!props.selectedAssetId && !props.workspaceLoading && !props.workspaceLoadFailed && props.page === 'assets' && can('ASSET_READ') && props.api && can('FILE_READ')" class="archive-details">
        <summary>文件归档与保留</summary>
        <FileLifecyclePanel :timezone="props.selectedWorkspace?.timezone ?? 'UTC'" :key="`files/${props.selectedWorkspaceId}`" :api="props.api" :workspace-id="props.selectedWorkspaceId" :permissions="props.permissions" @changed="emit('refreshWorkspace')" />
      </details>
    </main>
  </div>
</template>

<style scoped>
.onboarding { display: block; }
.onboarding .sidebar { flex-direction: row; display: flex; align-items: center; justify-content: space-between; position: static; height: auto; padding: 16px 4%; background: var(--paper); border: 0; }
.onboarding .sidebar .brand { margin: 0; }
.onboarding .sidebar-footer { border: 0; padding: 0; margin: 0; }
.onboarding .sidebar nav, .sidebar nav .more-nav { display: none; }
.onboarding .content { max-width: 890px; }
.team-links { display: grid; gap: 3px; }
.sidebar nav .settings-link { margin-top: 18px; }
.settings-sections, .settings-sections button, .library-search { display: flex; align-items: center; gap: 8px; }
.settings-sections { margin-bottom: 26px; flex-wrap: wrap; }
.settings-sections button { border: 0; color: var(--muted); padding: 8px 12px; border-radius: 8px; background: var(--soft); }
.settings-sections [aria-current], .settings-sections button:hover { background: var(--tint); color: var(--accent); font-weight: 600; }
.library-search { margin-left: auto; color: var(--muted); background: var(--soft); border: 1px solid var(--line); border-radius: 10px; padding: 0 8px 0 12px; width: min(42%, 390px); }
.library-search:focus-within { border-color: var(--accent); background: var(--paper); }
.library-search input { background: transparent; padding: 6px 0; min-width: 0; box-shadow: none; outline: 0; border: 0; }
.library-search button { padding: 4px; }
@media (max-width: 800px) {
  .sidebar nav { flex-wrap: wrap; overflow: visible; }
  .sidebar nav button { flex: auto; justify-content: center; padding-inline: 4px; font-size: 13px; }
  .sidebar nav .more-nav { display: flex; }
  .sidebar nav .settings-link { margin: 0; }
  .team-links { display: none; order: 2; width: 100%; }
  .compact .team-links { display: contents; }
  .expanded .team-links { display: flex; flex-wrap: wrap; }
  .topbar:has(form) > div { display: none; }
  .library-search { width: auto; flex: 1; min-width: 0; }
  .settings-sections { gap: 6px; margin-bottom: 16px; }
  .settings-sections button { flex: auto; justify-content: center; padding: 9px 6px; font-size: 13px; }
}
@media (max-width: 540px) {
  .sidebar nav:has(.more-nav) .ui-icon, .settings-sections .ui-icon { display: none; }
}
@media (max-width: 370px) {
  .sidebar nav .ui-icon { display: none; }
}
</style>
