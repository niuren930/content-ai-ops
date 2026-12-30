<script setup lang="ts">
import { workOrderLabels as statusLabels } from '../constants/workOrderLabels'
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { computed, onMounted, reactive, ref } from 'vue'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { CreateWorkOrderPayload, DeliverablePayload, PlatformApi } from '../api/platform'
import type {
  AssetFile,
  CoverageView,
  DeliverableReview,
  DeliverableVersion,
  Plan,
  ReviewCheck,
  SourceLicense,
  WorkOrder,
  WorkOrderCandidate,
  WorkOrderDetail,
  WorkOrderPath,
  WorkOrderPrefill,
  WorkOrderStatus,
  WorkspacePermission,
} from '../types/api'

const props = defineProps<{
  api: PlatformApi
  workspaceId: string
  timezone: string
  userId: string
  permissions: WorkspacePermission[]
  /** 从工作台打开的制作单，列表重读时仍需验证可见性。 */
  initialOrderId?: string
  prefill?: WorkOrderPrefill | null
}>()
const emit = defineEmits<{ (event: 'prefillConsumed'): void }>()

const orders = ref<WorkOrder[]>([])
const selectedOrderId = ref(props.initialOrderId ?? '')
const detail = ref<WorkOrderDetail | null>(null)
const stagingFiles = ref<AssetFile[]>([])
const candidates = ref<WorkOrderCandidate[]>([])
const plans = ref<Plan[]>([])
const createCoverage = ref<CoverageView | null>(null)
const loading = ref(false)
const detailLoading = ref(false)
const busy = ref(false)
/** 创建依赖与缺口预填完成前禁止编辑，避免迟到默认值覆盖操作者输入。 */
const createDependenciesLoading = ref(false)
/** 用户切换来源计划时，冻结表单直到相应缺口查询结束。 */
const createGapsLoading = ref(false)
/** 创建区统一等待依赖、缺口与提交，其他看板操作仍沿用原忙状态。 */
const createPending = computed(() => busy.value || createDependenciesLoading.value || createGapsLoading.value)

const error = ref('')
const notice = ref('')
const showCreate = ref(false)
const showAssign = ref(false)
const selectedFiles = ref<string[]>([])
const uploadedFile = ref<File | null>(null)
const evidence = reactive<Record<string, string>>({})
const checks = reactive<Record<string, ReviewCheck>>({})
const rejectReason = ref('')
const cancelReason = ref('')
const reviewReason = ref('')
let submitRequestKey = ''
let lastSubmitBody = ''
let createRequestKey = ''
let lastCreateBody = ''
let detailRequestSequence = 0

const createForm = reactive({
  planId: '',
  gapId: '',
  requirementRevisionId: '',
  path: 'CREATE' as WorkOrderPath,
  title: '',
  formatSpec: 'PDF，版式清晰可读',
  quantity: 1,
  assigneeId: '',
  reviewerId: '',
  dueAt: '',
  targetAssetId: '',
})
const assignForm = reactive({ assigneeId: '', reviewerId: '', dueAt: '' })
const deliverableForm = reactive({ title: '', notes: '' })
const licenseForm = reactive({
  sourceType: '自制',
  sourceName: '',
  author: '',
  acquisitionMethod: '',
  acquiredAt: '',
  reference: '',
  evidence: '',
  purposes: '',
  audiences: '',
  channels: '',
  regions: '',
  validFrom: '',
  validUntil: '',
})

const boardStatuses: WorkOrderStatus[] = [
  'UNASSIGNED', 'ASSIGNED', 'IN_PROGRESS', 'IN_REVIEW',
  'CHANGES_REQUESTED', 'APPROVED', 'PUBLISHED', 'CANCELLED',
]
const deliverableStatusLabels: Record<string, string> = {
  SUBMITTED: '待审核', CHANGES_REQUESTED: '已退回', APPROVED: '已通过',
}
const eventLabels: Record<string, string> = {
  CREATED: '创建', ASSIGNED: '分派', ACCEPTED: '接单', REJECTED: '拒接',
  DELIVERABLE_SUBMITTED: '提交稿件', DELIVERABLE_APPROVED: '审核通过',
  DELIVERABLE_CHANGES_REQUESTED: '退回修订', CANCELLED: '取消', PUBLISHED: '正式发布',
}
const checkLabels: Record<ReviewCheck, string> = { PASS: '通过', ISSUE: '有问题', NOT_APPLICABLE: '不适用' }

const can = (permission: WorkspacePermission) => props.permissions.includes(permission)
const selectedOrder = computed(() =>
  detail.value && detail.value.order.id === selectedOrderId.value ? detail.value.order : null)
const selectedPlan = computed(() => plans.value.find((plan) => plan.id === createForm.planId) ?? null)
const openGaps = computed(() => (createCoverage.value?.gaps ?? []).filter((gap) => gap.status === 'OPEN' && gap.availableQuantity > 0))
const selectedGapDeadline = computed(() => {
  const gap = createCoverage.value?.gaps.find((item) => item.id === createForm.gapId)
  return createCoverage.value?.lines.find((line) => line.requirementId === gap?.requirementId)?.deadlineAt ?? null
})
const reviewerCandidates = computed(() => candidates.value.filter((item) => item.canReview))
const producerCandidates = computed(() => candidates.value.filter((item) => item.canProduce))
const currentDeliverable = computed(() =>
  detail.value?.deliverables.find((item) => item.id === detail.value?.order.currentDeliverableId) ?? null)
const isAssignee = computed(() => Boolean(selectedOrder.value?.assigneeId && selectedOrder.value.assigneeId === props.userId))
const isReviewer = computed(() => selectedOrder.value?.reviewerId === props.userId)
const canApprove = computed(() => selectedOrder.value?.acceptanceItems.every((item) => checks[item] === 'PASS') ?? false)


function local(value: string | null | undefined) {
  return value ? localInWorkspace(value, props.timezone || 'UTC').slice(0, 16) : ''
}

function localAfter(days: number) {
  return localInWorkspace(new Date(Date.now() + days * 86_400_000).toISOString(), props.timezone || 'UTC').slice(0, 16)
}

function toUtc(value: string) {
  return utcFromWorkspace(value, props.timezone || 'UTC') ?? ''
}

function csv(value: string) {
  return [...new Set(value.split(',').map((item) => item.trim()).filter(Boolean))]
}

function initializeForms(order: WorkOrder) {
  evidenceReset(order.acceptanceItems)
  checksReset(order.acceptanceItems)
  selectedFiles.value = []
  rejectReason.value = ''
  cancelReason.value = ''
  reviewReason.value = ''
  deliverableForm.title = order.title
  deliverableForm.notes = ''
  licenseForm.sourceType = '自制'
  licenseForm.sourceName = ''
  licenseForm.author = ''
  licenseForm.acquisitionMethod = ''
  licenseForm.acquiredAt = localAfter(0)
  licenseForm.reference = ''
  licenseForm.evidence = ''
  licenseForm.purposes = order.purpose
  licenseForm.audiences = order.audience
  licenseForm.channels = order.channel
  licenseForm.regions = order.region
  licenseForm.validFrom = local(order.useFrom)
  licenseForm.validUntil = local(order.useUntil)
  submitRequestKey = ''
  lastSubmitBody = ''
}

function evidenceReset(items: string[]) {
  Object.keys(evidence).forEach((key) => delete evidence[key])
  items.forEach((item) => { evidence[item] = '' })
}

function checksReset(items: string[]) {
  Object.keys(checks).forEach((key) => delete checks[key])
  items.forEach((item) => { checks[item] = 'PASS' })
}

async function loadOrders() {
  loading.value = true
  error.value = ''
  try {
    const result = await props.api.listWorkOrders(props.workspaceId, '', 0, 100)
    orders.value = result.items
    if (!orders.value.some((item) => item.id === selectedOrderId.value)) {
      selectedOrderId.value = orders.value[0]?.id ?? ''
    }
    if (selectedOrderId.value) {
      await loadDetail(selectedOrderId.value)
    } else {
      detailRequestSequence += 1
      detail.value = null
      stagingFiles.value = []
      detailLoading.value = false
    }
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    loading.value = false
  }
}

async function loadDetail(orderId: string) {
  const requestId = ++detailRequestSequence
  selectedOrderId.value = orderId
  detail.value = null
  stagingFiles.value = []
  detailLoading.value = true
  try {
    const loaded = await props.api.getWorkOrder(props.workspaceId, orderId)
    if (requestId !== detailRequestSequence || selectedOrderId.value !== orderId) return
    detail.value = loaded
    initializeForms(detail.value.order)
    showAssign.value = false
    if (can('WORK_ORDER_EXECUTE') && detail.value.order.assigneeId === props.userId) {
      await loadStagingFiles(requestId)
    } else {
      stagingFiles.value = []
    }
  } finally {
    if (requestId === detailRequestSequence) detailLoading.value = false
  }
}

async function loadStagingFiles(requestId = detailRequestSequence) {
  const order = detail.value?.order
  if (!order) return
  try {
    const result = await props.api.listAssetFiles(props.workspaceId, order.stagingAssetId, 0, 100)
    if (requestId !== detailRequestSequence || detail.value?.order.id !== order.id) return
    stagingFiles.value = result.items
  } catch (cause) {
    if (requestId === detailRequestSequence) error.value = messageOf(cause)
  }
}

async function selectOrder(orderId: string) {
  error.value = ''
  notice.value = ''
  try {
    await loadDetail(orderId)
  } catch (cause) {
    error.value = messageOf(cause)
  }
}

/** 加载成员、计划与缺口预填，完成前冻结创建输入，防止默认值覆盖手工修改。 */
async function loadCreateDependencies() {
  if (!can('WORK_ORDER_CREATE')) return
  createDependenciesLoading.value = true
  try {
    const [candidatePage, planPage] = await Promise.all([
      props.api.listWorkOrderCandidates(props.workspaceId, 0, 100),
      props.api.listPlans(props.workspaceId, 0, 100),
    ])
    candidates.value = candidatePage.items
    plans.value = planPage.items.filter((plan) => plan.status === 'ACTIVE')
    createForm.reviewerId = reviewerCandidates.value[0]?.userId ?? ''
    createForm.dueAt = localAfter(1)
    if (props.prefill) {
      showCreate.value = true
      createForm.planId = props.prefill.planId
      await loadGapsForPlan()
      selectGap(props.prefill.gapId)
      emit('prefillConsumed')
    } else if (plans.value.length > 0 && !createForm.planId) {
      createForm.planId = plans.value[0]!.id
      await loadGapsForPlan()
    }
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    createDependenciesLoading.value = false
  }
}

/** 读取当前计划的可派缺口；查询期间不允许切换或提交尚未确定的范围。 */
async function loadGapsForPlan() {
  if (!createForm.planId) {
    createCoverage.value = null
    return
  }
  createGapsLoading.value = true
  try {
    createCoverage.value = await props.api.getCoverage(props.workspaceId, createForm.planId)
    if (!openGaps.value.some((gap) => gap.id === createForm.gapId)) {
      createForm.gapId = ''
      createForm.requirementRevisionId = ''
    }
  } finally {
    createGapsLoading.value = false
  }
}

function selectGap(gapId: string) {
  createForm.gapId = gapId
  const gap = openGaps.value.find((item) => item.id === gapId)
  if (!gap) return
  createForm.requirementRevisionId = gap.requirementRevisionId
  const line = createCoverage.value?.lines.find((item) => item.requirementId === gap.requirementId)
  createForm.title = line?.title ? `补充${line.title}` : `补充 ${gap.stableKey}`
  createForm.quantity = Math.min(1, gap.availableQuantity)
}

function openCreate(prefill?: WorkOrderPrefill) {
  showCreate.value = true
  if (prefill) {
    createForm.planId = prefill.planId
    createForm.gapId = prefill.gapId
    createForm.requirementRevisionId = prefill.requirementRevisionId
  }
}

/** 仅在预填就绪后提交制作单，重复点击仍复用原有幂等键与业务校验。 */
async function createWorkOrder() {
  if (createPending.value) return
  error.value = ''
  notice.value = ''
  try {
    if (!createForm.gapId || !createForm.requirementRevisionId) throw new Error('请选择存在可派份额的开放缺口')
    if (!createForm.reviewerId) throw new Error('请选择审核人')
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
    notice.value = '制作单已创建并预占缺口份额。'
    showCreate.value = false
    selectedOrderId.value = created.id
    await loadOrders()
    await loadCreateDependencies()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function runAction(action: 'assign' | 'accept' | 'reject' | 'cancel' | 'publish', body: object, success: string) {
  const order = selectedOrder.value
  if (!order) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    await props.api.workOrderAction(props.workspaceId, order.id, action, body)
    notice.value = success
    await loadOrders()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function acceptOrder() {
  const order = selectedOrder.value
  if (order) await runAction('accept', { lockVersion: order.lockVersion }, '已接单，可上传稿件文件。')
}

async function rejectOrder() {
  const order = selectedOrder.value
  if (order) await runAction('reject', { lockVersion: order.lockVersion, reason: rejectReason.value.trim() }, '已拒接并释放待分派状态。')
}

async function cancelOrder() {
  const order = selectedOrder.value
  if (order) await runAction('cancel', { lockVersion: order.lockVersion, reason: cancelReason.value.trim() }, '制作单已取消并释放缺口预占。')
}

async function publishOrder() {
  const order = selectedOrder.value
  if (order) await runAction('publish', { lockVersion: order.lockVersion }, '通过稿已生成正式资产版本。')
}

async function saveAssign() {
  const order = selectedOrder.value
  if (!order) return
  await runAction('assign', {
    lockVersion: order.lockVersion,
    assigneeId: assignForm.assigneeId || null,
    reviewerId: assignForm.reviewerId,
    dueAt: toUtc(assignForm.dueAt),
  }, '分派已更新。')
  showAssign.value = false
}

function openAssign() {
  const order = selectedOrder.value
  if (!order) return
  assignForm.assigneeId = order.assigneeId ?? ''
  assignForm.reviewerId = order.reviewerId
  assignForm.dueAt = local(order.dueAt)
  showAssign.value = true
}

function onUploadFileChange(event: Event) {
  uploadedFile.value = (event.target as HTMLInputElement).files?.[0] ?? null
}

async function uploadStagingFile() {
  const order = selectedOrder.value
  if (!order || !uploadedFile.value) return
  error.value = ''
  busy.value = true
  try {
    await props.api.uploadAssetFile(props.workspaceId, order.stagingAssetId, uploadedFile.value)
    uploadedFile.value = null
    notice.value = '文件已上传并进入安全扫描队列，刷新后查看结果。'
    await loadStagingFiles()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

function buildLicense(): SourceLicense {
  const acquiredAt = toUtc(licenseForm.acquiredAt)
  const validFrom = toUtc(licenseForm.validFrom)
  const validUntil = toUtc(licenseForm.validUntil)
  if (!acquiredAt || !validFrom || !validUntil) throw new Error('请填写取得时间和完整许可期限')
  return {
    sourceType: licenseForm.sourceType.trim(),
    sourceName: licenseForm.sourceName.trim(),
    author: licenseForm.author.trim(),
    acquisitionMethod: licenseForm.acquisitionMethod.trim(),
    acquiredAt,
    reference: licenseForm.reference.trim(),
    evidence: licenseForm.evidence.trim(),
    purposes: csv(licenseForm.purposes),
    audiences: csv(licenseForm.audiences),
    channels: csv(licenseForm.channels),
    regions: csv(licenseForm.regions),
    validFrom,
    validUntil,
  }
}

async function submitDeliverable() {
  const order = selectedOrder.value
  if (!order) return
  error.value = ''
  notice.value = ''
  try {
    if (selectedFiles.value.length === 0) throw new Error('请至少选择一个已上传文件')
    for (const item of order.acceptanceItems) {
      if (!evidence[item]?.trim()) throw new Error(`请填写“${item}”的验收证据`)
    }
    const payload: DeliverablePayload = {
      lockVersion: order.lockVersion,
      title: deliverableForm.title.trim(),
      fileIds: selectedFiles.value,
      sourceLicense: buildLicense(),
      evidence: Object.fromEntries(order.acceptanceItems.map((item) => [item, evidence[item]!.trim()])),
      notes: deliverableForm.notes.trim(),
    }
    const serialized = JSON.stringify(payload)
    if (!submitRequestKey || lastSubmitBody !== serialized) {
      submitRequestKey = crypto.randomUUID()
      lastSubmitBody = serialized
    }
    busy.value = true
    await props.api.submitDeliverable(props.workspaceId, order.id, submitRequestKey, payload)
    submitRequestKey = ''
    lastSubmitBody = ''
    notice.value = '稿件版本已冻结并送交独立审核。'
    await loadOrders()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function submitReview(approved: boolean) {
  const order = selectedOrder.value
  const deliverable = currentDeliverable.value
  if (!order || !deliverable) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    await props.api.reviewDeliverable(props.workspaceId, order.id, deliverable.id, {
      lockVersion: order.lockVersion,
      approved,
      reason: reviewReason.value.trim(),
      checks: Object.fromEntries(order.acceptanceItems.map((item) => [item, checks[item] ?? 'ISSUE'])),
    })
    notice.value = approved ? '稿件逐项审核通过。' : '稿件已退回，制作人可提交新版本。'
    await loadOrders()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function downloadFile(deliverable: DeliverableVersion, fileId: string) {
  const order = selectedOrder.value
  if (!order) return
  error.value = ''
  try {
    const blob = await props.api.downloadDeliverableFile(props.workspaceId, order.id, deliverable.id, fileId)
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = fileId
    document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    setTimeout(() => URL.revokeObjectURL(url), 0)
  } catch (cause) {
    error.value = messageOf(cause)
  }
}

function reviewOf(deliverableId: string): DeliverableReview | undefined {
  return detail.value?.reviews.find((item) => item.deliverableId === deliverableId)
}

/** 隐藏没有任务的列，保留所有实际状态，避免用户横向翻找空列。 */
const visibleStatuses = computed(() => boardStatuses.filter(status => orders.value.some(order => order.status === status)))

/** 按状态分列，保持接口返回的顺序。 */
function boardOrders(status: WorkOrderStatus) {
  return orders.value.filter((order) => order.status === status)
}

onMounted(async () => {
  await Promise.all([loadOrders(), loadCreateDependencies()])
})
</script>

<template>
  <section :aria-busy="loading || createPending" class="page-section work-orders-page">
    <div class="page-heading">
      <div>
        <h1>制作与审核</h1>
        <p class="muted">跟进制作和审核进度，审核通过后由发布负责人确认入库。</p>
      </div>
      <div class="inline-form">
        <button v-if="can('WORK_ORDER_CREATE')" class="primary" type="button" @click="openCreate()">从缺口创建制作单</button>
        <button class="secondary" type="button" :disabled="loading" @click="loadOrders">刷新看板</button>
      </div>
    </div>
    <RequestFeedback :error="error" :notice="notice" :pending="createPending || loading" reload-label="重新读取当前状态" @reload="loadOrders()" />

    <div v-if="showCreate" class="panel planning-form">
      <div class="panel-heading">
        <div><h2>从缺口创建制作单</h2><p class="muted">创建后会预留对应数量，重复提交不会多占份额。</p></div>
        <button class="secondary" type="button" @click="showCreate = false">关闭</button>
      </div>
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
        <label>制作路径
          <select :disabled="createPending" v-model="createForm.path">
            <option value="CREATE">新制</option><option value="SOURCE">外部补充</option><option value="REVISE">修订既有资产</option>
          </select>
        </label>
        <label>目标标题<input :disabled="createPending" v-model="createForm.title" /></label>
        <label>格式要求<input :disabled="createPending" v-model="createForm.formatSpec" /></label>
        <label>数量（首期每单固定 1 份）<input :disabled="createPending" v-model.number="createForm.quantity" type="number" min="1" max="1" readonly /></label>
        <label>制作人（可留空待分派）
          <select :disabled="createPending" v-model="createForm.assigneeId">
            <option value="">待分派</option>
            <option v-for="item in producerCandidates" :key="item.userId" :value="item.userId">{{ item.displayName }}</option>
          </select>
        </label>
        <label>独立审核人
          <select :disabled="createPending" v-model="createForm.reviewerId">
            <option value="">请选择审核人</option>
            <option v-for="item in reviewerCandidates" :key="item.userId" :value="item.userId">{{ item.displayName }}</option>
          </select>
        </label>
        <label>交付截止<input :disabled="createPending" v-model="createForm.dueAt" type="datetime-local" :max="selectedGapDeadline ? local(selectedGapDeadline) : undefined" /></label>
        <label v-if="createForm.path === 'REVISE'">目标资产 ID<input :disabled="createPending" v-model="createForm.targetAssetId" /></label>
      </div>
      <p v-if="selectedPlan" class="muted">冻结范围：{{ selectedPlan.audience }} · {{ selectedPlan.channel }} · {{ selectedPlan.region }} · {{ local(selectedPlan.useFrom) }} 至 {{ local(selectedPlan.useUntil) }}</p>
      <button class="primary" type="button" :disabled="createPending" @click="createWorkOrder">创建并预占份额</button>
    </div>

    <div v-if="orders.length" class="work-board" tabindex="0" role="region" aria-label="制作单看板，可横向滚动">
      <div v-for="status in visibleStatuses" :key="status" class="board-column">
        <header><span>{{ statusLabels[status] }}</span><strong>{{ boardOrders(status).length }}</strong></header>
        <button
          v-for="order in boardOrders(status)"
          :key="order.id"
          class="board-card"
          :class="{ selected: order.id === selectedOrderId }"
          type="button"
          @click="selectOrder(order.id)"
        >
          <strong>{{ order.title }}</strong>
          <span>{{ order.typeCode }} · {{ order.quantity }} 份</span>
          <span>制作：{{ order.assigneeDisplayName || '待分派' }} · 审核：{{ order.reviewerDisplayName || '未命名' }}</span>
          <span>截止 {{ local(order.dueAt).replace('T', ' ') }}</span>
        </button>
      </div>
    </div>

    <p v-if="detailLoading" class="panel empty" role="status">正在加载制作单…</p>
    <div v-else-if="!selectedOrder && !loading && !error && !showCreate" class="panel empty-state">
      <strong>{{ orders.length ? '选择制作单查看详情、稿件和审核历史。' : '暂无制作单' }}</strong>
      <span v-if="!orders.length">{{ can('WORK_ORDER_CREATE') ? '计划出现缺口后，可以从这里派发制作任务。' : '分派给你的任务会显示在这里。' }}</span>
    </div>
    <template v-else-if="selectedOrder">
      <article class="panel work-order-summary">
        <div class="panel-heading plan-summary__heading">
          <div>
            <h2>{{ selectedOrder.title }}</h2>
            <p class="muted">{{ selectedOrder.typeCode }} · {{ selectedOrder.path === 'CREATE' ? '新建' : '修订' }} · {{ statusLabels[selectedOrder.status] }} · 第 {{ selectedOrder.lockVersion }} 次变更</p>
          </div>
          <div class="version-actions">
            <button v-if="can('WORK_ORDER_EXECUTE') && selectedOrder.status === 'ASSIGNED' && isAssignee" class="primary" type="button" :disabled="busy" @click="acceptOrder">接单</button>
            <button v-if="can('WORK_ORDER_MANAGE') && !['PUBLISHED','CANCELLED'].includes(selectedOrder.status)" class="secondary" type="button" @click="openAssign">转派</button>
            <button v-if="can('ASSET_PUBLISH') && selectedOrder.status === 'APPROVED'" class="primary" type="button" :disabled="busy" @click="publishOrder">核验并发布入库</button>
          </div>
        </div>
        <dl class="version-facts">
          <dt>制作人</dt><dd>{{ selectedOrder.assigneeDisplayName || '待分派' }}</dd>
          <dt>独立审核人</dt><dd>{{ selectedOrder.reviewerDisplayName || selectedOrder.reviewerId }}</dd>
          <dt>交付截止</dt><dd>{{ local(selectedOrder.dueAt).replace('T', ' ') }}</dd>
          <dt>需求截止</dt><dd>{{ local(selectedOrder.requirementDeadlineAt).replace('T', ' ') }}</dd>
          <dt>冻结用途范围</dt><dd>{{ selectedOrder.purpose }} · {{ selectedOrder.audience }} · {{ selectedOrder.channel }} · {{ selectedOrder.region }}</dd>
          <dt>使用窗口</dt><dd>{{ local(selectedOrder.useFrom).replace('T', ' ') }} 至 {{ local(selectedOrder.useUntil).replace('T', ' ') }}</dd>
          <dt>格式要求</dt><dd>{{ selectedOrder.formatSpec }}</dd>
          <dt>验收项</dt><dd>{{ selectedOrder.acceptanceItems.join('、') }}</dd>
        </dl>
      </article>

      <div v-if="showAssign" class="panel planning-form">
        <h3>重新分派</h3>
        <div class="config-grid">
          <label>制作人
            <select v-model="assignForm.assigneeId">
              <option value="">待分派</option>
              <option v-for="item in producerCandidates" :key="item.userId" :value="item.userId">{{ item.displayName }}</option>
            </select>
          </label>
          <label>审核人
            <select v-model="assignForm.reviewerId">
              <option v-for="item in reviewerCandidates" :key="item.userId" :value="item.userId">{{ item.displayName }}</option>
            </select>
          </label>
          <label>交付截止<input v-model="assignForm.dueAt" type="datetime-local" :max="selectedOrder ? local(selectedOrder.requirementDeadlineAt) : undefined" /></label>
        </div>
        <button class="primary" type="button" :disabled="busy" @click="saveAssign">保存分派</button>
      </div>

      <div v-if="can('WORK_ORDER_MANAGE') && !['PUBLISHED','CANCELLED'].includes(selectedOrder.status)" class="panel version-action-form">
        <label>发布前取消原因<input v-model="cancelReason" placeholder="说明取消原因，便于释放预占" /></label>
        <button class="secondary danger-button" type="button" :disabled="busy || !cancelReason.trim()" @click="cancelOrder">取消制作单</button>
      </div>

      <div v-if="can('WORK_ORDER_EXECUTE') && isAssignee && selectedOrder.status === 'ASSIGNED'" class="panel version-action-form">
        <label>拒接原因<input v-model="rejectReason" placeholder="拒接后制作单回到待分派" /></label>
        <button class="secondary danger-button" type="button" :disabled="busy || !rejectReason.trim()" @click="rejectOrder">拒接制作单</button>
      </div>

      <article v-if="can('WORK_ORDER_EXECUTE') && isAssignee && ['IN_PROGRESS','CHANGES_REQUESTED'].includes(selectedOrder.status)" class="panel deliverable-submit">
        <div class="panel-heading">
          <div><h2>上传并提交稿件</h2><p class="muted">上传先进入本单暂存资产并经过安全扫描；每次提交会冻结为新稿件版本。</p></div>
        </div>
        <div class="file-upload staging-upload">
          <input class="file-picker" type="file" aria-label="选择制作稿件文件" @change="onUploadFileChange" />
          <button class="secondary" type="button" :disabled="busy || !uploadedFile" @click="uploadStagingFile">上传到本单</button>
          <button class="secondary" type="button" :disabled="busy" @click="loadStagingFiles()">刷新文件</button>
        </div>
        <div class="staging-file-list">
          <label v-for="file in stagingFiles" :key="file.fileId" class="checkbox-label">
            <input v-model="selectedFiles" type="checkbox" :value="file.fileId" />
            {{ file.originalName }} · {{ file.securityStatus }}
          </label>
          <p v-if="stagingFiles.length === 0" class="muted">尚未上传制作文件。</p>
        </div>
        <div class="config-grid">
          <label>稿件标题<input v-model="deliverableForm.title" /></label>
          <label>提交说明<input v-model="deliverableForm.notes" /></label>
          <label v-for="item in selectedOrder.acceptanceItems" :key="item">{{ item }} 验收证据<input v-model="evidence[item]" placeholder="说明满足该项的具体事实" /></label>
        </div>
        <fieldset>
          <legend>随稿来源许可声明（发布负责人发布时会再次核验）</legend>
          <div class="config-grid">
            <label>来源类型<input v-model="licenseForm.sourceType" /></label>
            <label>来源名称<input v-model="licenseForm.sourceName" /></label>
            <label>作者或机构<input v-model="licenseForm.author" /></label>
            <label>取得方式<input v-model="licenseForm.acquisitionMethod" /></label>
            <label>取得时间<input v-model="licenseForm.acquiredAt" type="datetime-local" /></label>
            <label>出处凭据<input v-model="licenseForm.reference" /></label>
            <label class="wide-label">许可证据<input v-model="licenseForm.evidence" /></label>
            <label>允许用途（逗号分隔）<input v-model="licenseForm.purposes" /></label>
            <label>允许受众<input v-model="licenseForm.audiences" /></label>
            <label>允许渠道<input v-model="licenseForm.channels" /></label>
            <label>允许地域<input v-model="licenseForm.regions" /></label>
            <label>许可开始<input v-model="licenseForm.validFrom" type="datetime-local" /></label>
            <label>许可结束<input v-model="licenseForm.validUntil" type="datetime-local" /></label>
          </div>
        </fieldset>
        <button class="primary" type="button" :disabled="busy" @click="submitDeliverable">冻结稿件并送审</button>
      </article>

      <article v-if="can('WORK_ORDER_REVIEW') && isReviewer && selectedOrder.status === 'IN_REVIEW' && currentDeliverable" class="panel review-form">
        <div class="panel-heading"><h2>逐项审核第 {{ currentDeliverable.submissionNumber }} 版稿件</h2><p class="muted">审核人不能审核自己提交的稿件；所有验收项通过后才可批准。</p></div>
        <div class="config-grid">
          <label v-for="item in selectedOrder.acceptanceItems" :key="item">{{ item }}
            <select v-model="checks[item]">
              <option value="PASS">通过</option><option value="ISSUE">有问题</option><option value="NOT_APPLICABLE">不适用</option>
            </select>
          </label>
          <label class="wide-label">审核说明 / 退回原因<input v-model="reviewReason" /></label>
        </div>
        <div class="version-actions">
          <button class="primary" type="button" :disabled="busy || !canApprove || !reviewReason.trim()" @click="submitReview(true)">批准稿件</button>
          <button class="secondary danger-button" type="button" :disabled="busy || !reviewReason.trim()" @click="submitReview(false)">退回修订</button>
        </div>
      </article>

      <div class="work-detail-grid">
        <article class="panel deliverable-history">
          <div class="panel-heading"><h2>稿件版本</h2><p class="muted">旧稿与退回意见永久保留，新稿不会覆盖旧版本。</p></div>
          <section v-for="item in detail?.deliverables ?? []" :key="item.id" class="deliverable-card">
            <header>
              <div><strong>第 {{ item.submissionNumber }} 版 · {{ item.title }}</strong><span class="status-tag" :class="{ danger: item.status === 'CHANGES_REQUESTED' }">{{ deliverableStatusLabels[item.status] }}</span></div>
              <small>{{ local(item.submittedAt) }}</small>
            </header>
            <p v-if="item.notes">{{ item.notes }}</p>
            <p class="muted">提交人：{{ item.submittedBy }}</p>
            <ul class="plain-list">
              <li v-for="(value, key) in item.evidence" :key="key"><strong>{{ key }}</strong>：{{ value }}</li>
            </ul>
            <div class="version-actions">
              <button v-for="fileId in item.fileIds" :key="fileId" class="secondary" type="button" @click="downloadFile(item, fileId)">下载文件 {{ fileId.slice(0, 8) }}</button>
            </div>
            <div v-if="reviewOf(item.id)" class="review-result">
              <strong>{{ reviewOf(item.id)!.approved ? '审核通过' : '审核退回' }}</strong>
              <p>{{ reviewOf(item.id)!.reason || '无附加说明' }}</p>
              <span v-for="(value, key) in reviewOf(item.id)!.checks" :key="key" class="reason-chip">{{ key }}：{{ checkLabels[value] }}</span>
            </div>
          </section>
          <p v-if="(detail?.deliverables.length ?? 0) === 0" class="empty">尚未提交稿件</p>
        </article>

        <article class="panel timeline-panel">
          <div class="panel-heading"><h2>里程碑与时间线</h2></div>
          <ol class="timeline-list">
            <li v-for="event in detail?.timeline ?? []" :key="event.id">
              <strong>{{ eventLabels[event.eventType] ?? event.eventType }}</strong>
              <span>{{ local(event.createdAt) }}</span>
              <p>{{ event.detail }}</p>
            </li>
          </ol>
          <p v-if="(detail?.timeline.length ?? 0) === 0" class="empty">暂无事件</p>
        </article>
      </div>
    </template>
  </section>
</template>
