<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { planningItems, withPlanGaps } from '../api/planning'
import RequestFeedback from './RequestFeedback.vue'
import RevisionAssetPicker from './RevisionAssetPicker.vue'
import ProductionPanel from './ProductionPanel.vue'
import WorkOrderBoard from './WorkOrderBoard.vue'
import WorkOrderDetailPanel from './WorkOrderDetailPanel.vue'
import UiIcon from './UiIcon.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { CreateWorkOrderPayload, PlatformApi } from '../api/platform'
import type { CoverageView, Plan, WorkOrder, WorkOrderCandidate, WorkOrderPath, WorkOrderPrefill, WorkspacePermission } from '../types/api'

const props = defineProps<{
  /** 复用当前会话的接口客户端。 */
  api: PlatformApi
  /** 当前空间限定所有查询与写入。 */
  workspaceId: string
  /** 按工作空间时区录入和显示时间。 */
  timezone: string
  /** 当前用户标识用于核对分派关系。 */
  userId: string
  /** 当前成员在此空间的有效权限。 */
  permissions: WorkspacePermission[]
  /** 路由指定的制作单独立读取，不依赖当前列表。 */
  orderId?: string
  /** 由计划覆盖页带入的一次性缺口信息。 */
  prefill?: WorkOrderPrefill | null
}>()
const emit = defineEmits<{
  (event: 'prefillConsumed'): void
  (event: 'openOrder', id: string): void
}>()

const orders = ref<WorkOrder[]>([])
const candidates = ref<WorkOrderCandidate[]>([])
const plans = ref<Plan[]>([])
const createCoverage = ref<CoverageView | null>(null)
const loading = ref(false)
const busy = ref(false)
/** 创建依赖与缺口预填完成前禁止编辑，避免迟到默认值覆盖操作者输入。 */
const createDependenciesLoading = ref(false)
/** 用户切换来源计划时，冻结表单直到相应缺口查询结束。 */
const createGapsLoading = ref(false)
/** 创建区统一等待依赖、缺口与提交，其他看板操作仍沿用原忙状态。 */
const createPending = computed(() => busy.value || createDependenciesLoading.value || createGapsLoading.value)

const error = ref('')
/** 创建请求的错误单独展示，避免看板刷新清除表单反馈。 */
const createError = ref('')
const showCreate = ref(false)
/** 仅显式展开时查询当前授权范围的统计。 */
const showReport = ref(false)
let createRequestKey = ''
let lastCreateBody = ''
const createForm = reactive({
  /** 限定可派缺口的启用计划。 */
  planId: '',
  /** 仅允许尚有可派数量的开放缺口。 */
  gapId: '',
  /** 与所选缺口同时更新的需求版本。 */
  requirementRevisionId: '',
  /** 决定是否需要既有资产。 */
  path: 'CREATE' as WorkOrderPath,
  /** 可编辑的任务标题。 */
  title: '',
  /** 随任务冻结的格式要求。 */
  formatSpec: 'PDF，版式清晰可读',
  /** 当前每单固定占用一份。 */
  quantity: 1,
  /** 制作人可留空，等待分派。 */
  assigneeId: '',
  /** 审核人必须独立于制作人。 */
  reviewerId: '',
  /** 工作空间本地的交付截止时间。 */
  dueAt: '',
  /** 修订时由选择器或手工填写的资产标识。 */
  targetAssetId: '',
})

/** 控制当前空间可用的操作入口。 */
const can = (permission: WorkspacePermission) => props.permissions.includes(permission)
const selectedPlan = computed(() => plans.value.find((plan) => plan.id === createForm.planId) ?? null)
const openGaps = computed(() => (createCoverage.value?.stale ? [] : createCoverage.value?.gaps ?? []).filter((gap) => gap.status === 'OPEN' && gap.availableQuantity > 0))
const selectedGapDeadline = computed(() => {
  const gap = createCoverage.value?.gaps.find((item) => item.id === createForm.gapId)
  return createCoverage.value?.lines.find((line) => line.requirementId === gap?.requirementId)?.deadlineAt ?? null
})
const reviewerCandidates = computed(() => candidates.value.filter((item) => item.canReview))
const producerCandidates = computed(() => candidates.value.filter((item) => item.canProduce))
/** 将接口时间转换为本地日期控件的值。 */
function local(value: string | null | undefined) {
  return value ? localInWorkspace(value, props.timezone || 'UTC').slice(0, 16) : ''
}

/** 为新任务提供默认截止时间。 */
function localAfter(days: number) {
  return localInWorkspace(new Date(Date.now() + days * 86_400_000).toISOString(), props.timezone || 'UTC').slice(0, 16)
}

/** 提交前按空间时区转换为 UTC。 */
function toUtc(value: string) {
  return utcFromWorkspace(value, props.timezone || 'UTC') ?? ''
}

/** 依次读取可见任务，直到服务端确认没有下一页，避免快捷筛选遗漏第 101 条以后的任务。 */
let listSequence = 0
let live = true
onBeforeUnmount(() => {
  live = false
  listSequence++
})

/** 离开看板后丢弃尚未完成的分页结果。 */
async function loadOrders() {
  const request = ++listSequence
  loading.value = true
  error.value = ''
  try {
    const found = new Map<string, WorkOrder>()
    let page = 0
    do {
      const result = await props.api.listWorkOrders(props.workspaceId, '', page++, 100)
      const previousSize = found.size
      if (request !== listSequence) return
      for (const order of result.items) {
        if (order.workspaceId === props.workspaceId) found.set(order.id, order)
      }
      if (!result.hasMore || found.size === previousSize) break
    } while (request === listSequence)
    orders.value = Array.from(found.values())
  } catch (cause) {
    if (request === listSequence) {
      orders.value = []
      error.value = messageOf(cause)
    }
  } finally {
    if (request === listSequence) loading.value = false
  }
}

/** 加载成员、计划与缺口预填，完成前冻结创建输入，防止默认值覆盖手工修改。 */
async function loadCreateDependencies() {
  if (!can('WORK_ORDER_CREATE') || createPending.value) return
  const prefill = props.prefill
  createError.value = ''
  createDependenciesLoading.value = true
  try {
    const [candidatePage, planItems] = await Promise.all([
      props.api.listWorkOrderCandidates(props.workspaceId, 0, 100),
      planningItems((page, size) => props.api.listPlans(props.workspaceId, page, size), plan => plan.id, () => live),
    ])
    if (!live) return
    candidates.value = candidatePage.items
    plans.value = planItems.filter(plan => plan.workspaceId === props.workspaceId && plan.status === 'ACTIVE')
    createForm.reviewerId = reviewerCandidates.value[0]?.userId ?? ''
    createForm.dueAt = localAfter(1)
    if (prefill) {
      createForm.planId = prefill.planId
      await loadGapsForPlan()
      if (!live || !createCoverage.value) return
      const gap = openGaps.value.find(item => item.id === prefill.gapId)
      if (gap?.requirementRevisionId === prefill.requirementRevisionId) selectGap(gap.id)
      else if (!createError.value) createError.value = '该缺口已变化，请重新选择可派缺口。'
      emit('prefillConsumed')
    } else if (plans.value.length > 0) {
      createForm.planId = plans.value[0]!.id
      await loadGapsForPlan()
    }
  } catch (cause) {
    createError.value = messageOf(cause)
  } finally {
    createDependenciesLoading.value = false
  }
}

/** 读取当前计划的可派缺口；查询期间不允许切换或提交尚未确定的范围。 */
async function loadGapsForPlan() {
  createError.value = ''
  createCoverage.value = null
  createForm.gapId = ''
  createForm.requirementRevisionId = ''
  if (!createForm.planId) return
  createGapsLoading.value = true
  try {
    const planId = createForm.planId
    const view = await props.api.getCoverage(props.workspaceId, planId)
    createCoverage.value = await withPlanGaps(props.api, props.workspaceId, planId, view, can('GAP_READ'), () => live)
    if (createCoverage.value.stale) createError.value = '覆盖结果已过时，请先回到内容计划重新计算。'
  } catch (cause) {
    createError.value = messageOf(cause)
  } finally {
    createGapsLoading.value = false
  }
}

/** 同时更新缺口和需求版本，取消选择时清空两者。 */
function selectGap(gapId: string) {
  const gap = openGaps.value.find((item) => item.id === gapId)
  createForm.gapId = gap?.id ?? ''
  createForm.requirementRevisionId = gap?.requirementRevisionId ?? ''
  if (!gap) return
  const line = createCoverage.value?.lines.find((item) => item.requirementId === gap.requirementId)
  createForm.title = line?.title ? `补充${line.title}` : `补充 ${gap.stableKey}`
  createForm.quantity = Math.min(1, gap.availableQuantity)
}

/** 从看板打开时按需加载创建依赖，避免每次查看制作单都请求计划与缺口。 */
function openCreate() {
  showCreate.value = true
  if ((!plans.value.length || !createCoverage.value) && !createPending.value) {
    createForm.planId = ''
    void loadCreateDependencies()
  }
}

/** 仅在预填就绪后提交制作单，重复点击仍复用原有幂等键与业务校验。 */
async function createWorkOrder() {
  if (createPending.value || !can('WORK_ORDER_CREATE')) return
  createError.value = ''
  try {
    if (!createForm.gapId || !createForm.requirementRevisionId || !openGaps.value.some(gap => gap.id === createForm.gapId)) throw new Error('请选择存在可派份额的开放缺口')
    if (createForm.path === 'REVISE' && !createForm.targetAssetId.trim()) throw new Error('请选择要修订的目标资产')
    if (!createForm.reviewerId) throw new Error('请选择审核人')
    if (createForm.assigneeId === createForm.reviewerId) throw new Error('制作人和审核人不能是同一成员')
    busy.value = true
    const payload: CreateWorkOrderPayload = {
      gapId: createForm.gapId,
      requirementRevisionId: createForm.requirementRevisionId,
      path: createForm.path,
      title: createForm.title.trim(),
      formatSpec: createForm.formatSpec.trim(),
      quantity: Number(createForm.quantity),
      assigneeId: createForm.assigneeId || null,
      reviewerId: createForm.reviewerId,
      dueAt: toUtc(createForm.dueAt),
      targetAssetId: createForm.path === 'REVISE' ? createForm.targetAssetId.trim() || null : null,
    }
    const serialized = JSON.stringify(payload)
    if (!createRequestKey || lastCreateBody !== serialized) {
      createRequestKey = crypto.randomUUID()
      lastCreateBody = serialized
    }
    const created = await props.api.createWorkOrder(props.workspaceId, createRequestKey, payload)
    createRequestKey = ''
    lastCreateBody = ''
    showCreate.value = false
    if (live && !props.orderId) emit('openOrder', created.id)
    createForm.targetAssetId = ''
    createForm.path = 'CREATE'
    plans.value = []
    createCoverage.value = null
    createForm.assigneeId = ''
    selectGap('')
  } catch (cause) {
    createError.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}
/** 从详情退回时保留看板搜索和视图，重新核对任务状态。 */
watch(() => props.orderId, id => {
  if (id) {
    listSequence++
    loading.value = false
    showCreate.value = false
    return
  }
  void loadOrders()
  if (props.prefill && can('WORK_ORDER_CREATE')) {
    showCreate.value = true
    void loadCreateDependencies()
  }
}, { immediate: true })
/** 选择器卸载后不能保留界面上不可见的修订目标。 */
watch([() => createForm.path, showCreate], () => { createForm.targetAssetId = '' })
</script>

<template>
  <WorkOrderDetailPanel v-if="orderId" :key="orderId" :api="api" :order-id="orderId" :workspace-id="workspaceId"
    :timezone="timezone" :user-id="userId" :permissions="permissions" @back="emit('openOrder', '')" />
  <section v-show="!orderId" :aria-busy="loading || createPending" class="page-section work-orders-page">
    <div class="page-heading">
      <div>
        <h1>协作任务</h1>
        <p class="muted">按分工跟进交付、审核与发布。</p>
      </div>
      <div class="inline-form">
        <button v-if="can('WORK_ORDER_CREATE')" class="primary" type="button" @click="openCreate()"><UiIcon name="plus" />从缺口创建制作单</button>
        <button v-if="can('WORK_ORDER_READ')" type="button" class="secondary" :aria-expanded="showReport" @click="showReport = !showReport">{{ showReport ? '收起制作统计' : '制作统计' }}</button>
        <button class="secondary" type="button" :disabled="loading" @click="loadOrders"><UiIcon name="refresh" />刷新看板</button>
      </div>
    </div>
    <RequestFeedback :error="error" :pending="createPending || loading" reload-label="重新读取当前状态" @reload="loadOrders()" />

    <ProductionPanel v-if="showReport && !orderId && can('WORK_ORDER_READ')" :key="[workspaceId, userId, ...permissions].join('/')" :api="api" :workspace-id="workspaceId" @open="emit('openOrder', $event)" />
    <div v-if="showCreate && can('WORK_ORDER_CREATE')" class="panel planning-form">
      <div class="panel-heading">
        <div><h2>从缺口创建制作单</h2><p class="muted">创建后会预留对应数量，重复提交不会多占份额。</p></div>
        <button class="secondary" type="button" :disabled="createPending" @click="showCreate = false">关闭</button>
      </div>
      <RequestFeedback :error="createError" :pending="createPending"
        :reload-label="!plans.length || !createCoverage ? '重新读取计划和缺口' : ''" @reload="loadCreateDependencies" />
      <h3>计划与缺口</h3>
      <div class="config-grid">
        <label>启用计划
          <select :disabled="createPending" v-model="createForm.planId" @change="loadGapsForPlan">
            <option value="">请选择计划</option>
            <option v-for="plan in plans" :key="plan.id" :value="plan.id">{{ plan.title }}</option>
          </select>
        </label>
        <label>开放缺口
          <select :disabled="createPending" v-model="createForm.gapId" @change="selectGap(createForm.gapId)">
            <option value="">请选择缺口</option>
            <option v-for="gap in openGaps" :key="gap.id" :value="gap.id">{{ gap.stableKey }} · 可派 {{ gap.availableQuantity }} 份</option>
          </select>
        </label>
      </div>
      <p v-if="!createPending && !createError && !plans.length" class="muted">暂无启用计划，请先在计划页启用计划。</p>
      <p v-else-if="!createPending && createCoverage && !openGaps.length" class="muted">当前计划没有可派缺口，请切换计划或重新计算覆盖。</p>
      <h3>制作要求</h3>
      <div class="config-grid">
        <label>制作路径
          <select :disabled="createPending" v-model="createForm.path">
            <option value="CREATE">新制</option><option value="SOURCE">外部补充</option><option value="REVISE">修订既有资产</option>
          </select>
        </label>
        <label>目标标题<input :disabled="createPending" v-model="createForm.title" /></label>
        <label>格式要求<input :disabled="createPending" v-model="createForm.formatSpec" /></label>
        <label>数量（首期每单固定 1 份）<input :disabled="createPending" v-model.number="createForm.quantity" type="number" min="1" max="1" readonly /></label>
      </div>
      <template v-if="createForm.path === 'REVISE'">
        <RevisionAssetPicker v-if="can('ASSET_READ')" v-model="createForm.targetAssetId" :api="api" :workspace-id="workspaceId" :disabled="createPending" />
        <label v-else>目标资产 ID<input v-model="createForm.targetAssetId" :disabled="createPending" /></label>
      </template>
      <h3>分工与交付</h3>
      <div class="config-grid">
        <label>制作人（可留空待分派）
          <select :disabled="createPending" v-model="createForm.assigneeId">
            <option value="">待分派</option>
            <option v-for="item in producerCandidates" :key="item.userId" :value="item.userId">{{ item.displayName }}</option>
          </select>
        </label>
        <label>独立审核人
          <select :disabled="createPending" v-model="createForm.reviewerId">
            <option value="">请选择审核人</option>
            <option v-for="item in reviewerCandidates" :disabled="item.userId === createForm.assigneeId" :key="item.userId" :value="item.userId">{{ item.displayName }}</option>
          </select>
        </label>
        <label>交付截止<input :disabled="createPending" v-model="createForm.dueAt" type="datetime-local" :max="selectedGapDeadline ? local(selectedGapDeadline) : undefined" /></label>
      </div>
      <p v-if="!createPending && plans.length && !reviewerCandidates.length" class="muted">暂无可用审核人，请先在成员管理中配置审核权限。</p>
      <p v-if="selectedPlan" class="muted">冻结范围：{{ selectedPlan.audience }} · {{ selectedPlan.channel }} · {{ selectedPlan.region }} · {{ local(selectedPlan.useFrom) }} 至 {{ local(selectedPlan.useUntil) }}</p>
      <button class="primary" type="button" :disabled="createPending || !createForm.gapId || !createForm.reviewerId" @click="createWorkOrder">创建并预占份额</button>
    </div>
    <p v-if="loading" role="status" class="muted">正在读取制作单…</p>
    <WorkOrderBoard v-if="orders.length" :orders="orders" :permissions="permissions" :user-id="userId"
      :timezone="timezone" @open="emit('openOrder', $event)" />
    <div v-else-if="!loading && !error && !showCreate" class="panel empty-state">
      <UiIcon name="work-orders" /><strong>暂无制作单</strong>
      <span>{{ can('WORK_ORDER_CREATE') ? '计划出现缺口后，可在这里派发制作任务。' : '分派给你的任务会显示在这里。' }}</span>
    </div>
  </section>
</template>

<style scoped>
.planning-form .panel-heading { display: flex; align-items: start; justify-content: space-between; gap: 10px; margin: 0; }
.planning-form .panel-heading button { flex: none; }
.planning-form h3 { margin: 0; padding-top: 14px; border-top: 1px solid var(--line); }
.planning-form .config-grid { margin: 0; }
.planning-form > .primary { justify-self: start; }
.planning-form p { margin: 0; }
.planning-form { margin-bottom: 22px; }
</style>
