<script setup lang="ts">
import TeamReadiness from './TeamReadiness.vue'
import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import WorkspaceTimezone from './WorkspaceTimezone.vue'
import { browserTimezone, localInWorkspace } from '../api/time'
import { actionable, workOrderLabels } from '../constants/workOrderLabels'
import type { Asset, PageKey, WorkOrder, WorkspaceOptions, WorkspaceTemplate, WorkspacePermission, WorkspaceFeature } from '../types/api'
import WorkspaceCreator from './WorkspaceCreator.vue'
import AssetPublication from './AssetPublication.vue'
import UiIcon from './UiIcon.vue'
import RequestFeedback from './RequestFeedback.vue'

/** 概览只读取当前空间获准查看的数据，不把已加载的条数当作总量。 */
const props = defineProps<{
  /** 查询制作单的现有平台接口。 */
  api?: PlatformApi
  /** 没有空间时显示创建引导。 */
  workspaceId: string
  /** 初始场景仅决定提示文案，所有入口仍按当前权限展示。 */
  templateCode?: string | null
  /** 使用当前空间实际启用的功能，关闭分发后不再建议对应分工。 */
  features?: WorkspaceFeature[]
  /** 分派关系只用于筛选已授权的任务。 */
  userId?: string
  /** 欢迎语仅显示当前账号的名称。 */
  displayName?: string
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
  (event: 'invite'): void
}>()

/** 打开创建面板或进入行业空间时才读取目录。 */
const templates = ref<WorkspaceTemplate[]>([])
/** 加载中合并重复展开请求。 */
const loadingTemplates = ref(false)
/** 请求失败时提供重试。 */
const unavailable = ref(false)
/** 已下架的模板不再展示初始引导。 */
const scene = computed(() => templates.value.find(item => item.code === props.templateCode))
/** 展开创建入口时释放首页欢迎区域。 */
const creating = ref(false)

/** 目录异常不影响普通团队、个人和自定义模式。 */
async function loadTemplates() {
  if (!props.api?.listWorkspaceTemplates || templates.value.length || loadingTemplates.value) return
  loadingTemplates.value = true
  unavailable.value = false
  try {
    templates.value = await props.api.listWorkspaceTemplates()
  } catch { unavailable.value = true }
  finally { loadingTemplates.value = false }
}

/** 展开时收起欢迎插图，给表单留出空间。 */
function toggleCreation(event: Event) {
  // 浏览器可能在同一次展开中连续派发 toggle，失败后保留明确的手动重试入口。
  const expanded = (event.currentTarget as HTMLDetailsElement).open
  if (expanded && !creating.value) void loadTemplates()
  creating.value = expanded
}

/** 引导关闭状态跟随本机账号和空间，不影响其他成员。 */
const dismissed = ref(false)
/** 每个空间和成员独立控制引导。 */
const guideKey = computed(() => 'scene-guide.v1.' + props.userId + '.' + props.workspaceId)
watch([guideKey, () => props.templateCode], () => {
  dismissed.value = false
  if (!props.templateCode || !props.workspaceId) return
  try { dismissed.value = localStorage.getItem(guideKey.value) === 'hidden' } catch { /* 本机存储不可用时仍展示引导。 */ }
  if (!dismissed.value) void loadTemplates()
}, { immediate: true })

/** 可随时收起引导，不改变空间配置。 */
function dismiss() {
  dismissed.value = true
  try { localStorage.setItem(guideKey.value, 'hidden') } catch { /* 本次浏览仍可关闭。 */ }
}

/** 优先展示当前岗位真实可用的一项操作，角色改名不影响指引。 */
const next = computed<{ page: PageKey, label: string } | null>(() => {
  if (can('WORKSPACE_MANAGE_MEMBERS')) return { page: 'members', label: '分配团队角色' }
  if (can('PLAN_MANAGE') && can('PLAN_READ')) return { page: 'planning', label: '安排内容计划' }
  if (can('WORK_ORDER_REVIEW') && can('WORK_ORDER_READ')) return { page: 'work-orders', label: '查看待审核稿件' }
  if (can('RELEASE_CONTROL') && can('RELEASE_READ')) return { page: 'distribution', label: '查看发布清单' }
  if (can('CLAIM_USE') && can('CLAIM_READ')) return { page: 'distribution', label: '查看可领取内容' }
  if (can('ASSET_WRITE') && can('ASSET_READ')) return { page: 'assets', label: '准备第一份内容' }
  if (can('ASSET_READ')) return { page: 'assets', label: '浏览内容库' }
  return null
})

/** 只用实际权限决定入口，角色名称不代表权限。 */
function can(permission: WorkspacePermission) {
  return props.permissions.includes(permission)
}

/** 仅列出当前已加载且可以打开的最近资产。 */
const recent = computed(() => props.assets.filter(asset => asset.workspaceId === props.workspaceId && asset.status !== 'WITHDRAWN')
  .sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)).slice(0, 4))
/** 管理身份不自动获得上传权限，提示手动配置业务角色。 */
const needsRole = computed(() => can('WORKSPACE_MANAGE_MEMBERS') && !can('FILE_WRITE') && !can('ASSET_READ')
  && !can('CLAIM_READ') && !can('WORK_ORDER_READ') && !can('RELEASE_READ'))
/** 与看板相同的可见范围，优先展示临近交付的进行中制作单。 */
const orders = ref<WorkOrder[]>([])
/** 首页使用服务端待办优先排序，仅请求实际展示的数量。 */
const overviewLimit = 4
/** 首次读取及重试期间不展示空结果。 */
const loading = ref(false)
/** 与工作空间加载错误分开，避免制作单异常阻塞其他入口。 */
const error = ref('')
/** 只重试制作单读取，不重置创建表单。 */
const retry = ref(0)
watch(() => [props.workspaceId, props.permissions.join(','), props.api, retry.value], async (_, __, invalidate) => {
  let active = true
  invalidate(() => { active = false })
  orders.value = []
  error.value = ''
  loading.value = false
  if (!props.workspaceId || !can('WORK_ORDER_READ') || !props.api) return
  loading.value = true
  try {
    const { api, workspaceId } = props
    const tasks = await api.listWorkOrders(workspaceId, '', 0, overviewLimit, true)
    if (active) orders.value = tasks.items.filter(order => order.status !== 'CANCELLED' && order.status !== 'PUBLISHED')
      .sort((a, b) => Date.parse(a.dueAt) - Date.parse(b.dueAt))
  } catch (cause) {
    if (active) error.value = errorMessageOf(cause)
  } finally {
    if (active) loading.value = false
  }
}, { immediate: true })

/** 首页优先展示可推进的任务，管理者仍可在看板查看全部任务。 */
const mine = computed(() => orders.value.filter(order => actionable(order, props.userId ?? '', props.permissions)))
const upcoming = computed(() => (mine.value.length ? mine.value : orders.value).slice(0, overviewLimit))
/** 无上传权限的成员不会收到上传引导。 */
const firstUpload = computed(() => can('FILE_WRITE') && can('ASSET_READ') && can('ASSET_WRITE') && !recent.value.length)

/** 个人空间无需展开团队配置也能确认时区。 */
const personalTimezone = ref(browserTimezone())

/** 仅在本人明确选择后创建简洁空间并同时取得制作人身份。 */
function personal() {
  if (!props.busy && !props.workspaceId) emit('createWorkspace', '我的空间', { mode: 'SIMPLE', joinAsProducer: true, timezone: personalTimezone.value })
}

</script>

<template>
  <section class="page-section overview" :class="{ newcomer: !workspaceId }">
    <div v-if="!workspaceId" v-show="!creating" class="first-use">
      <div>
        <p class="kicker">欢迎使用 Content AI Ops</p>
        <h1>你想怎么开始？</h1>
        <p class="muted">创建「我的空间」后，你将拥有空间管理和制作权限，可以直接上传文件、整理内容。</p>
        <WorkspaceTimezone v-model="personalTimezone" :disabled="busy" />
        <button type="button" class="primary personal" :disabled="busy" @click="personal">创建个人空间 <UiIcon name="arrow" /></button>
      </div>
      <img src="../editions.svg" alt="" />
    </div>
    <div v-else-if="needsRole" class="welcome">
      <h1>先安排团队分工</h1>
      <p class="muted">你当前负责空间管理。要亲自上传，请为自己勾选「制作人」并保存。</p>
      <div class="inline-form">
        <button type="button" class="primary" @click="emit('configureSelf')">配置我的角色 <UiIcon name="arrow" /></button>
        <button type="button" class="secondary" @click="emit('invite')">邀请成员</button>
        <button type="button" class="quiet" @click="emit('setPage', 'members')">管理团队成员</button>
      </div>
    </div>
    <template v-else>
      <div class="home-heading" :class="{ start: firstUpload && !orders.length }">
        <div>
          <h1>{{ displayName ? '你好，' + displayName : '首页' }}</h1>
          <p v-if="firstUpload && !orders.length" class="muted">先上传一份文件。保存到内容库后，就能预览并分享给有权限的成员。</p>
          <p v-else-if="mine.length" class="muted">以下任务需要你处理，点击标题继续。</p>
          <p v-else-if="can('CLAIM_READ') && !can('ASSET_READ')" class="muted">到领取中心查看团队发来的内容，领取后可记录使用情况。</p>
          <p v-else-if="recent.length" class="muted">从最近添加的内容继续，或搜索整个内容库。</p>
          <p v-else-if="can('WORK_ORDER_READ')" class="muted">在协作任务中查看分工和交付时间。</p>
          <p v-else-if="!can('ASSET_READ') && !can('FILE_WRITE')" class="muted">按你的权限显示可用功能。如需其他访问权限，请联系空间管理员。</p>
          <div class="home-actions">
            <slot v-if="can('FILE_WRITE')" name="upload">
              <button type="button" class="primary" @click="emit('setPage', 'uploads')">上传文件</button>
            </slot>
            <button v-else-if="can('CLAIM_READ') || can('RELEASE_READ')" type="button" class="primary" @click="emit('setPage', 'distribution')">
              {{ can('RELEASE_READ') ? '内容分发' : '进入领取中心' }} <UiIcon name="arrow" />
            </button>
            <button v-if="can('WORKSPACE_MANAGE_MEMBERS')" type="button" class="secondary" @click="emit('invite')">
              <UiIcon name="members" />邀请成员
            </button>
            <button v-if="can('CLAIM_READ') && !can('ASSET_READ') && can('FEEDBACK_READ')" type="button" class="quiet" @click="emit('setPage', 'feedback')">查看使用反馈</button>
          </div>
        </div>
        <img v-if="firstUpload && !orders.length" src="../editions.svg" alt="" />
      </div>

      <div class="overview-lists">
        <section v-if="can('WORK_ORDER_READ') && (loading || error || upcoming.length || !can('ASSET_READ'))" :aria-busy="loading">
          <div class="list-head">
            <h2>{{ mine.length ? '我的待办' : '进行中的任务' }}</h2>
            <button type="button" class="quiet" @click="emit('setPage', 'work-orders')">全部任务 <UiIcon name="arrow" /></button>
          </div>
          <p v-if="loading" role="status">正在读取任务…</p>
          <RequestFeedback v-else-if="error" :error="error" reload-label="重新读取任务" @reload="retry++" />
          <template v-else-if="upcoming.length">
            <button v-for="order in upcoming" :key="order.id" type="button" class="desk-item" @click="emit('showOrder', order.id)">
              <UiIcon name="work-orders" />
              <span>{{ order.title }}<small>交付 {{ localInWorkspace(order.dueAt, timezone).slice(0, 16).replace('T', ' ') }} · {{ timezone }}</small></span>
              <span class="status-tag" :class="{ danger: order.status === 'CHANGES_REQUESTED', info: order.status === 'IN_PROGRESS', pending: ['UNASSIGNED', 'ASSIGNED', 'IN_REVIEW'].includes(order.status) }">{{ workOrderLabels[order.status] }}</span>
            </button>
          </template>
          <p v-else class="muted">暂无进行中的任务。收到分派后，可以从这里打开。</p>
        </section>
        <section v-if="can('ASSET_READ') && !firstUpload">
          <div class="list-head">
            <h2>最近添加</h2>
            <button type="button" class="quiet" @click="emit('setPage', 'assets')">打开内容库 <UiIcon name="arrow" /></button>
          </div>
          <button v-for="asset in recent" :key="asset.id" type="button" class="desk-item" @click="emit('openAsset', asset.id)">
            <UiIcon name="file" />
            <span>{{ asset.title }}<small>{{ localInWorkspace(asset.createdAt, timezone).slice(0, 10) }}</small></span>
            <AssetPublication :asset="asset" />
          </button>
          <p v-if="!recent.length" class="muted">还没有可打开的内容。{{ can('ASSET_WRITE') ? '进入内容库新建第一份草稿。' : '团队共享给你的内容会显示在这里。' }}</p>
        </section>
      </div>
    </template>
    <aside v-if="workspaceId && scene && next && !dismissed && !creating" class="guide">
      <div>
        <strong>{{ scene.name }} · 开始使用</strong>
        <p v-if="can('WORKSPACE_MANAGE_MEMBERS') && scene.audiences.length">邀请成员时可按{{ scene.audiences.join('、') }}分组。预设角色可在成员管理中修改。</p>
        <p v-else>{{ scene.summary }}</p>
      </div>
      <button type="button" class="secondary" @click="emit('setPage', next.page)">{{ next.label }} <UiIcon name="arrow" /></button>
      <button type="button" class="quiet" aria-label="关闭场景引导" @click="dismiss">关闭</button>
    </aside>
    <TeamReadiness v-if="workspaceId && api && features?.includes('PLANNING') && can('WORKSPACE_MANAGE_MEMBERS') && !creating"
      :api="api" :workspace-id="workspaceId" :features="features" :permissions="permissions"
      @configure-self="emit('configureSelf')" @invite="emit('invite')" @manage="emit('setPage', 'members')" />
    <details class="space-create" :class="{ first: !workspaceId }" @toggle="toggleCreation">
      <summary>
        <UiIcon :name="workspaceId ? 'plus' : 'members'" />
        <span>{{ workspaceId ? '新建其他空间' : '创建团队空间' }}<small v-if="!workspaceId">选择行业模板，或自定义团队功能</small></span>
        <UiIcon name="arrow" />
      </summary>
      <p v-if="loadingTemplates" class="muted" role="status">正在读取行业模板…</p>
      <p v-if="unavailable" class="muted" role="status">行业模板暂不可用，可继续创建通用空间。<button class="quiet" type="button" @click="loadTemplates">重试</button></p>
      <WorkspaceCreator :templates="templates" :busy="busy" :user-id="userId" @create="(name, options) => emit('createWorkspace', name, options)" />
    </details>
    <slot name="invitations" />
  </section>
</template>

<style scoped>
.newcomer { display: flex; flex-direction: column; }
.newcomer :deep(.invitations:not(.inbox)) { order: -1; margin-top: 12px; }
.newcomer:has(.invitations:not(.inbox)) .first-use { padding-block: 24px; }
.first-use, .home-heading { display: flex; align-items: center; justify-content: space-between; gap: 24px; }
/* 允许时区下拉框随首屏收窄，避免长时区名撑开手机视口。 */
.first-use > div { min-width: 0; max-width: 100%; }
.first-use { padding: clamp(24px,8vh,100px) 0 40px; }
.first-use img, .start img { width: min(38%,320px); }
.first-use h1, .home-heading h1 { font-size: clamp(26px, 2.6vw, 36px); }
.kicker { color: var(--accent); font-weight: 600; margin-bottom: 12px; }
.welcome .muted, .first-use .muted, .home-heading .muted { margin: 10px 0 18px; max-width: 460px; line-height: 1.85; }
.personal { padding: 12px 20px; }
.home-heading.start { padding: clamp(22px, 4vw, 52px); background: #f5f5fd; border-radius: 18px; }
.home-actions { display: flex; gap: 10px; flex-wrap: wrap; }
.home-actions:empty { display: none; }
.overview-lists { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 355px), 1fr)); gap: 32px; margin-top: 32px; }
.overview-lists:empty { display: none; }
.overview-lists section { min-width: 0; }
.list-head, .desk-item { display: flex; align-items: center; gap: 12px; justify-content: space-between; flex-wrap: wrap; }
.list-head { margin-bottom: 10px; }

.desk-item { width: 100%; background: none; border: 0; border-top: 1px solid var(--line); padding: 14px 0; text-align: left; color: var(--ink); flex-wrap: nowrap; font-weight: 550; }
.desk-item:hover { color: var(--accent); background: var(--soft); }
.desk-item span:first-of-type { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.desk-item small { display: block; color: var(--muted); font-weight: 400; font-size: 12px; margin-top: 4px; }
.desk-item .ui-icon { color: var(--accent); }
.space-create { padding: 0; margin-top: 28px; border-top: 1px solid var(--line); }

.guide { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; margin-top: 24px; border-top: 1px solid var(--line); padding-top: 20px; }
.guide div { flex: 1 1 300px; }
.guide p { color: var(--muted); font-size: 13px; margin: 6px 0 0; line-height: 1.65; }
.desk-item .status-tag { flex: none; }

.space-create.first { margin: 0; }
.space-create summary, .overview :deep(.join-team) { display: flex; align-items: center; gap: 14px; list-style: none; padding: 16px 0; font-weight: 550; color: var(--muted); font-size: 14px; text-align: left; }
.space-create summary::-webkit-details-marker { display: none; }
.space-create summary > span, .overview :deep(.join-team span) { flex: 1; }
.space-create summary small, .overview :deep(.join-team small) { display: block; color: var(--muted); font-size: 13px; margin-top: 3px; font-weight: 400; }
.space-create summary .ui-icon:last-child { transform: rotate(90deg); }
.space-create[open] summary .ui-icon:last-child { transform: rotate(-90deg); }
.space-create.first summary, .overview :deep(.join-team.first) { font-size: 16px; color: var(--ink); }
.space-create summary:hover, .overview :deep(.join-team:hover) { color: var(--accent); }
.overview :deep(.inbox) { margin: 0; padding: 0; }
.overview :deep(.join-team) { width: 100%; background: none; border: none; border-top: 1px solid var(--line); border-radius: 0; }
.overview :deep(.inbox:has(.secondary)) { padding: 14px 0; }
.space-create[open] { padding-bottom: 20px; }
@media (max-width: 600px) {
  .first-use { position: relative; padding: 36px 0; }
  .first-use img { position: absolute; width: 76px; right: 0; top: 31px; }
  .home-heading img { display: none; }
  .home-heading.start { padding: 20px 16px; }
  .first-use .muted { margin-top: 24px; }
  .overview-lists { gap: 20px; margin-top: 20px; }
}
</style>
