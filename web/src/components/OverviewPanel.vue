<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import { localInWorkspace } from '../api/time'
import { workOrderLabels } from '../constants/workOrderLabels'
import type { Asset, PageKey, WorkOrder, WorkspaceOptions, WorkspaceMode, WorkspacePermission } from '../types/api'
import WorkspaceModePicker from './WorkspaceModePicker.vue'
import UiIcon from './UiIcon.vue'
import RequestFeedback from './RequestFeedback.vue'

/** 概览只读取当前空间获准查看的数据，不把已加载的条数当作总量。 */
const props = defineProps<{
  /** 查询制作单的现有平台接口。 */
  api?: PlatformApi
  /** 没有空间时显示创建引导。 */
  workspaceId: string
  /** 制作单截止时间使用工作空间时区。 */
  timezone: string
  /** 当前空间的实际权限，已扣除显式拒绝。 */
  permissions: WorkspacePermission[]
  /** 空间已加载的资产。 */
  assets: Asset[]
  /** 空间创建期间冻结输入。 */
  busy: boolean
}>()

/** 跳转由外层统一处理，沿用页面权限检查。 */
const emit = defineEmits<{
  (event: 'createWorkspace', name: string, options: WorkspaceOptions): void
  (event: 'setPage', page: PageKey): void
  (event: 'openAsset', id: string): void
  (event: 'showOrder', id: string): void
  (event: 'configureSelf'): void
}>()

/** 未完成的空间名称，创建失败时保留。 */
const workspaceName = ref('')
/** 新空间默认从内容整理开始，兼任制作人必须主动勾选。 */
const mode = ref<WorkspaceMode>('SIMPLE')
/** 不自动给管理者授予内容权限。 */
const joinAsProducer = ref(false)
/** 只用实际权限决定入口，角色名称不代表权限。 */
function can(permission: WorkspacePermission) {
  return props.permissions.includes(permission)
}

/** 仅列出当前已加载且可以打开的最近资产。 */
const recent = computed(() => props.assets.filter(asset => asset.status !== 'WITHDRAWN')
  .sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)).slice(0, 4))
/** 管理身份不自动获得上传权限，提示手动配置业务角色。 */
const needsRole = computed(() => can('WORKSPACE_MANAGE_MEMBERS') && !can('FILE_WRITE') && !can('ASSET_READ')
  && !can('CLAIM_READ') && !can('WORK_ORDER_READ') && !can('RELEASE_READ'))
/** 与看板相同的可见范围，优先展示临近交付的进行中制作单。 */
const orders = ref<WorkOrder[]>([])
/** 首次读取及重试期间不展示空结果。 */
const loading = ref(false)
/** 与工作空间加载错误分开，避免制作单异常阻塞其他入口。 */
const error = ref('')
/** 只重试制作单读取，不重置创建表单。 */
const retry = ref(0)
watch(() => [props.workspaceId, can('WORK_ORDER_READ'), props.api, retry.value], async (_, __, invalidate) => {
  let active = true
  invalidate(() => { active = false })
  orders.value = []
  error.value = ''
  loading.value = false
  if (!props.workspaceId || !can('WORK_ORDER_READ') || !props.api) return
  loading.value = true
  try {
    const page = await props.api.listWorkOrders(props.workspaceId, '', 0, 100)
    if (active) orders.value = page.items.filter(order => order.status !== 'CANCELLED' && order.status !== 'PUBLISHED')
      .sort((a, b) => Date.parse(a.dueAt) - Date.parse(b.dueAt)).slice(0, 4)
  } catch (cause) {
    if (active) error.value = errorMessageOf(cause)
  } finally {
    if (active) loading.value = false
  }
}, { immediate: true })

/** 只提交去除首尾空白的空间名称。 */
function submitWorkspace() {
  if (!props.busy && workspaceName.value.trim()) emit('createWorkspace', workspaceName.value.trim(), { mode: mode.value, joinAsProducer: joinAsProducer.value })
}
</script>

<template>
  <section class="page-section overview">
    <div v-if="!workspaceId || needsRole" class="welcome">
      <div v-if="!workspaceId">
        <p class="kicker">欢迎使用 Content AI Ops</p>
        <h1>创建第一个工作空间</h1>
        <p class="muted">在这里管理团队的素材和版本。如果同事已邀请你，直接在下方接受邀请即可。</p>
      </div>
      <div v-else>
        <p class="kicker">空间管理</p>
        <h1>安排团队分工</h1>
        <p class="muted">你可以管理成员。需要亲自上传素材时，在自己的角色配置中勾选「运营负责人」或「制作人」，再保存配置。</p>
        <div class="inline-form">
          <button type="button" class="primary" @click="emit('configureSelf')">配置我的角色 <UiIcon name="arrow" /></button>
          <button type="button" class="secondary" @click="emit('setPage', 'members')">管理团队成员</button>
        </div>
      </div>
      <img src="../editions.svg" alt="" />
    </div>
    <template v-else>
      <div class="page-heading">
        <h1>工作台</h1>
        <slot v-if="can('FILE_WRITE')" name="upload">
          <button type="button" class="primary" @click="emit('setPage', 'uploads')"><UiIcon name="uploads" />上传内容</button>
        </slot>
        <button v-else-if="can('CLAIM_READ') || can('RELEASE_READ')" type="button" class="primary" @click="emit('setPage', 'distribution')">发布与领取 <UiIcon name="arrow" /></button>
      </div>
      <div v-if="can('CLAIM_READ') && !can('ASSET_READ')" class="panel">
        <h2>领取团队内容</h2>
        <p class="muted">在「发布与领取」中查看向你开放的内容、确认使用并查看领取记录。</p>
        <button v-if="can('FEEDBACK_READ')" type="button" class="quiet" @click="emit('setPage', 'feedback')">查看使用反馈 <UiIcon name="arrow" /></button>
      </div>
      <div v-if="can('WORK_ORDER_READ') || can('ASSET_READ')" class="overview-lists">
        <section v-if="can('WORK_ORDER_READ')" class="panel" :aria-busy="loading">
          <div class="list-head">
            <h2>进行中的制作单</h2>
            <button type="button" class="quiet" @click="emit('setPage', 'work-orders')">打开看板 <UiIcon name="arrow" /></button>
          </div>
          <p v-if="loading" role="status">正在读取制作单…</p>
          <RequestFeedback v-else-if="error" :error="error" reload-label="重新读取制作单" @reload="retry++" />
          <template v-else-if="orders.length">
            <button v-for="order in orders" :key="order.id" type="button" class="desk-item" @click="emit('showOrder', order.id)">
              <span>{{ order.title }}<small>交付 {{ localInWorkspace(order.dueAt, timezone).slice(0, 16).replace('T', ' ') }}</small></span>
              <span class="status-tag" :class="{ danger: order.status === 'CHANGES_REQUESTED', info: order.status === 'IN_PROGRESS', pending: ['UNASSIGNED', 'ASSIGNED', 'IN_REVIEW'].includes(order.status) }">{{ workOrderLabels[order.status] }}</span>
            </button>
            <p class="desk-zone">按交付时间排序 · {{ timezone }}</p>
          </template>
          <div v-else class="empty-state">
            <UiIcon name="work-orders" />
            <strong>当前列表没有进行中的制作单</strong>
            <button v-if="can('PLAN_READ')" type="button" class="quiet" @click="emit('setPage', 'planning')">查看计划与缺口 <UiIcon name="arrow" /></button>
            <span v-else>收到制作或审核任务后，可在这里打开。</span>
          </div>
        </section>
        <section v-if="can('ASSET_READ')" class="panel">
          <div class="list-head">
            <h2>最近创建的资产</h2>
            <button type="button" class="quiet" @click="emit('setPage', 'assets')">内容资产 <UiIcon name="arrow" /></button>
          </div>
          <button v-for="asset in recent" :key="asset.id" type="button" class="desk-item" @click="emit('openAsset', asset.id)">
            <UiIcon name="file" /><span>{{ asset.title }}<small>{{ asset.currentVersionId ? '已有正式版本' : '待版本发布' }}</small></span>
            <UiIcon name="arrow" />
          </button>
          <div v-if="!recent.length" class="empty-state">
            <UiIcon name="assets" />
            <strong>还没有可打开的资产</strong>
            <button v-if="can('ASSET_WRITE')" class="quiet" type="button" @click="emit('setPage', 'assets')">新建第一份资产 <UiIcon name="arrow" /></button>
            <span v-else>团队登记的内容会显示在这里。</span>
          </div>
        </section>
      </div>
      <p v-else-if="!can('CLAIM_READ')" class="muted">当前仅显示已启用且你有权使用的功能。需要其他功能时，请联系管理员检查空间设置和你的角色。</p>
    </template>
    <details class="space-create" :class="{ first: !workspaceId }" :open="!workspaceId">
      <summary v-if="workspaceId">新建工作空间</summary>
      <summary v-else hidden>创建第一个工作空间</summary>
      <div class="creation-fields">
        <label>工作空间名称
        <input v-model="workspaceName" placeholder="工作空间名称，例如品牌内容组" aria-label="工作空间名称" :disabled="busy" maxlength="160" @keyup.enter="submitWorkspace" />
        </label>
        <div><h2>选择空间模式</h2><p class="muted">创建后可在系统设置中调整，切换模式会保留已有内容。</p></div>
        <WorkspaceModePicker v-model="mode" :disabled="busy" />
        <label class="creator-role"><input v-model="joinAsProducer" type="checkbox" :disabled="busy" />
          <span>我也要上传和制作内容<small>为自己添加制作人角色。未勾选时仅管理空间。</small></span>
        </label>
        <button class="primary" type="button" :disabled="busy || !workspaceName.trim()" @click="submitWorkspace"><UiIcon name="plus" />创建</button>
      </div>
    </details>
  </section>
</template>

<style scoped>
.welcome { display: flex; align-items: center; justify-content: space-between; gap: 22px; padding: 22px 4% 18px 0; }
.welcome img { width: min(38%, 320px); }
.welcome h1 { font-size: clamp(24px, 2.5vw, 34px); }
.welcome .muted { max-width: 460px; margin: 12px 0 22px; line-height: 1.85; }
.kicker { font-size: 13px; color: var(--accent); font-weight: 600; margin-bottom: 12px; }
.overview-lists { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 340px), 1fr)); gap: 20px; }
.overview-lists .panel { padding-block: 14px 8px; }
.list-head, .desk-item { display: flex; align-items: center; gap: 12px; justify-content: space-between; flex-wrap: wrap; }
.list-head { margin-bottom: 10px; }
.desk-zone { color: var(--muted); font-size: 12px; }
.desk-item { width: 100%; background: none; border: 0; border-top: 1px solid var(--line); padding: 14px 0; text-align: left; color: var(--ink); flex-wrap: nowrap; font-weight: 550; }
.desk-item:hover { color: var(--accent); }
.desk-item span:first-of-type { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.desk-item small { display: block; color: var(--muted); font-weight: 400; font-size: 12px; margin-top: 4px; }
.desk-item .ui-icon { color: var(--accent); }
.space-create { padding: 22px 0 0; margin-top: 28px; border-top: 1px solid var(--line); }
.space-create summary { cursor: pointer; font-size: 14px; font-weight: 600; color: var(--accent); }
.creation-fields { display: grid; gap: 18px; margin-top: 18px; max-width: 920px; }
.creation-fields h2 { font-size: 15px; }
.creation-fields p, .creator-role small { display: block; margin: 5px 0 0; color: var(--muted); font-weight: 400; font-size: 13px; }
.creator-role { display: flex; align-items: flex-start; gap: 10px; }
.creator-role input { flex: none; margin-top: 3px; }
.creation-fields > button { justify-self: start; min-width: 112px; }
.space-create.first { padding: 0; border: none; margin: 0 0 36px; }
.space-create.first summary { display: none; }
@media (max-width: 600px) {
  .welcome { padding: 5px 0; display: block; }
  .welcome img { display: none; }
  .welcome .muted { margin: 8px 0 14px; }
}
</style>
