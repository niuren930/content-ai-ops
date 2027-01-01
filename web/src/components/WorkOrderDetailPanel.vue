<script setup lang="ts">
import QualityHistory from './QualityHistory.vue'
import BusinessFieldsEditor from './BusinessFieldsEditor.vue'
import { fieldRows, fieldSnapshot, fieldSummary, type FieldRow } from './businessFields'
import { channelLabel, dictionaryLabel, itemLabel, purposes, typeLabel } from '../constants/contentDictionary'
import { workOrderLabels as statusLabels } from '../constants/workOrderLabels'
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { DeliverablePayload, PlatformApi } from '../api/platform'
import UiIcon from './UiIcon.vue'
import { remotePreview } from './remotePreview'
import LocalFilePreview from './LocalFilePreview.vue'
import { saveBlob } from '../api/download'
import type {
  AssetFile, DeliverableReview, DeliverableVersion, ReviewCheck, SourceLicense, WorkOrder,
  WorkOrderCandidate, WorkOrderDetail, WorkspacePermission,
} from '../types/api'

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
  /** 制作单地址，访问失败时不得回退到其他任务。 */
  orderId: string
}>()
const emit = defineEmits<{ (event: 'back'): void }>()
const detail = ref<WorkOrderDetail | null>(null)
const stagingFiles = ref<AssetFile[]>([])
const candidates = ref<WorkOrderCandidate[]>([])
const detailLoading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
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
let detailRequestSequence = 0
let live = true
const fileInput = ref<HTMLInputElement | null>(null)
/** 分派仅更新制作人、独立审核人与本地交付时间。 */
const assignForm = reactive({ assigneeId: '', reviewerId: '', dueAt: '' })
/** 稿件的展示标题与本次修订说明。 */
const deliverableForm = reactive({ title: '', notes: '' })
/** 按制作单的冻结定义录入补充事实。 */
const industryFields = ref<FieldRow[]>([])
const licenseForm = reactive({
  /** 随稿声明的来源分类。 */
  sourceType: '自制',
  /** 来源的展示名称。 */
  sourceName: '',
  /** 作者或授权机构。 */
  author: '',
  /** 取得途径。 */
  acquisitionMethod: '',
  /** 本地取得时间。 */
  acquiredAt: '',
  /** 来源凭据或编号。 */
  reference: '',
  /** 可核验的授权说明。 */
  evidence: '',
  /** 许可用途列表。 */
  purposes: '',
  /** 许可受众列表。 */
  audiences: '',
  /** 许可渠道列表。 */
  channels: '',
  /** 许可地域列表。 */
  regions: '',
  /** 许可起始时间。 */
  validFrom: '',
  /** 许可截止时间。 */
  validUntil: '',
})
const deliverableStatusLabels: Record<string, string> = {
  SUBMITTED: '待审核', CHANGES_REQUESTED: '已退回', APPROVED: '已通过',
}
const eventLabels: Record<string, string> = {
  CREATED: '创建', ASSIGNED: '分派', ACCEPTED: '接单', REJECTED: '拒接',
  DELIVERABLE_SUBMITTED: '提交稿件', DELIVERABLE_APPROVED: '审核通过',
  DELIVERABLE_CHANGES_REQUESTED: '退回修订', CANCELLED: '取消', PUBLISHED: '正式发布',
}
const checkLabels: Record<ReviewCheck, string> = { PASS: '通过', ISSUE: '有问题', NOT_APPLICABLE: '不适用' }

/** 权限与任务状态共同决定操作入口。 */
const can = (permission: WorkspacePermission) => props.permissions.includes(permission)
const selectedOrder = computed(() => detail.value?.order)
const reviewerCandidates = computed(() => candidates.value.filter((item) => item.canReview))
const producerCandidates = computed(() => candidates.value.filter((item) => item.canProduce))
const currentDeliverable = computed(() =>
  detail.value?.deliverables.find((item) => item.id === detail.value?.order.currentDeliverableId) ?? null)
const isAssignee = computed(() => Boolean(selectedOrder.value?.assigneeId && selectedOrder.value.assigneeId === props.userId))
const isReviewer = computed(() => selectedOrder.value?.reviewerId === props.userId)
const canApprove = computed(() => selectedOrder.value?.acceptanceItems.every((item) => checks[item] === 'PASS') ?? false)
/** 审核人必须逐项选择，未选项目不能自动通过。 */
const checkedCount = computed(() => selectedOrder.value?.acceptanceItems.filter(item => checks[item]).length ?? 0)
const complete = computed(() => checkedCount.value > 0 && checkedCount.value === selectedOrder.value?.acceptanceItems.length)
/** 最新稿件在前，不改变接口快照中的顺序。 */
const versions = computed(() => [...(detail.value?.deliverables ?? [])].sort((a, b) => b.submissionNumber - a.submissionNumber))
const priorFeedback = computed(() => selectedOrder.value?.status === 'CHANGES_REQUESTED'
  ? versions.value.find(item => item.status === 'CHANGES_REQUESTED' && reviewOf(item.id)) : undefined)
const pathLabels = { CREATE: '新制', SOURCE: '外部补充', REVISE: '修订既有资产' }

/** 按空间时区显示或回填到分钟。 */
function local(value: string | null | undefined) {
  return value ? localInWorkspace(value, props.timezone || 'UTC').slice(0, 16) : ''
}

/** 以工作空间本地时间初始化取得时间。 */
function localAfter(days: number) {
  return localInWorkspace(new Date(Date.now() + days * 86_400_000).toISOString(), props.timezone || 'UTC').slice(0, 16)
}

/** 将表单时间转换为接口要求的 UTC 时间。 */
function toUtc(value: string) {
  return utcFromWorkspace(value, props.timezone || 'UTC') ?? ''
}

/** 将逗号分隔的许可范围去重并丢弃空值。 */
function csv(value: string) {
  return [...new Set(value.split(',').map((item) => item.trim()).filter(Boolean))]
}

/** 详情变化后清空上一次的审核、文件与许可输入。 */
function initializeForms(order: WorkOrder) {
  evidenceReset(order.acceptanceItems)
  uploadedFile.value = null
  Object.keys(checks).forEach(key => delete checks[key])
  selectedFiles.value = []
  rejectReason.value = ''
  cancelReason.value = ''
  reviewReason.value = ''
  industryFields.value = fieldRows(order.businessFields)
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

/** 按冻结的验收项初始化证据字段。 */
function evidenceReset(items: string[]) {
  Object.keys(evidence).forEach((key) => delete evidence[key])
  items.forEach((item) => { evidence[item] = '' })
}

/** 刷新时重新验证空间与任务，失效响应不能恢复旧表单。 */
async function loadDetail() {
  if (!live) return
  const requestId = ++detailRequestSequence
  detail.value = null
  stagingFiles.value = []
  detailLoading.value = true
  error.value = ''
  try {
    const loaded = await props.api.getWorkOrder(props.workspaceId, props.orderId)
    if (requestId !== detailRequestSequence) return
    if (loaded.order.id !== props.orderId || loaded.order.workspaceId !== props.workspaceId) {
      throw new Error('制作单与当前工作空间或地址不匹配，请返回看板重新选择。')
    }
    detail.value = loaded
    initializeForms(loaded.order)
    showAssign.value = false
    if (can('WORK_ORDER_EXECUTE') && isAssignee.value && ['IN_PROGRESS', 'CHANGES_REQUESTED'].includes(loaded.order.status)) {
      await loadStagingFiles(requestId)
    }
  } catch (cause) {
    if (requestId === detailRequestSequence) error.value = messageOf(cause)
  } finally {
    if (requestId === detailRequestSequence) detailLoading.value = false
  }
}

/** 仅读取当前单暂存区，忽略旧详情的文件列表。 */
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

/** 提交状态变更，成功后重新读取服务端的最新状态。 */
async function runAction(action: 'assign' | 'accept' | 'reject' | 'cancel' | 'publish', body: object, success: string) {
  const order = selectedOrder.value
  if (!order) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    await props.api.workOrderAction(props.workspaceId, order.id, action, body)
    notice.value = success
    await loadDetail()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 受派制作人接单。 */
async function acceptOrder() {
  const order = selectedOrder.value
  if (order) await runAction('accept', { lockVersion: order.lockVersion }, '已接单，可上传稿件文件。')
}

/** 拒接时保留具体原因供重新分派。 */
async function rejectOrder() {
  const order = selectedOrder.value
  if (order) await runAction('reject', { lockVersion: order.lockVersion, reason: rejectReason.value.trim() }, '已拒接并释放待分派状态。')
}

/** 由管理员取消任务并释放预占。 */
async function cancelOrder() {
  const order = selectedOrder.value
  if (order) await runAction('cancel', { lockVersion: order.lockVersion, reason: cancelReason.value.trim() }, '制作单已取消并释放缺口预占。')
}

/** 由服务端核验后发布通过稿。 */
async function publishOrder() {
  const order = selectedOrder.value
  if (order) await runAction('publish', { lockVersion: order.lockVersion }, '通过稿已生成正式资产版本。')
}

/** 以制作单当前版本提交分派变更。 */
async function saveAssign() {
  const order = selectedOrder.value
  if (!order) return
  if (assignForm.assigneeId === assignForm.reviewerId) {
    error.value = '制作人和审核人不能是同一成员'
    return
  }
  await runAction('assign', {
    lockVersion: order.lockVersion,
    assigneeId: assignForm.assigneeId || null,
    reviewerId: assignForm.reviewerId,
    dueAt: toUtc(assignForm.dueAt),
  }, '分派已更新。')
  if (!error.value) showAssign.value = false
}

/** 仅转派时读取候选人。 */
async function openAssign() {
  const order = selectedOrder.value
  if (!order) return
  assignForm.assigneeId = order.assigneeId ?? ''
  assignForm.reviewerId = order.reviewerId
  assignForm.dueAt = local(order.dueAt)
  busy.value = true
  try {
    const result = await props.api.listWorkOrderCandidates(props.workspaceId, 0, 100)
    candidates.value = result.items
    showAssign.value = true
  } catch (cause) {
    error.value = messageOf(cause)
  } finally { busy.value = false }
}

/** 保存当前本地选择，确认上传前不写入服务端。 */
function onUploadFileChange(event: Event) {
  uploadedFile.value = (event.target as HTMLInputElement).files?.[0] ?? null
}

/** 上传到本单暂存区，等待安全扫描。 */
async function uploadStagingFile() {
  const order = selectedOrder.value
  if (!order || !uploadedFile.value) return
  error.value = ''
  busy.value = true
  try {
    await props.api.uploadAssetFile(props.workspaceId, order.stagingAssetId, uploadedFile.value)
    uploadedFile.value = null
    if (fileInput.value) fileInput.value.value = ''
    notice.value = '文件已上传并进入安全扫描队列，刷新后查看结果。'
    await loadStagingFiles()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 构造当前版本独立的许可声明。 */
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

/** 冻结所选文件与证据，同一次提交重试沿用幂等键。 */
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
      ...(order.typeRule?.industry ? { businessFields: fieldSnapshot(industryFields.value, order.typeRule) } : {}),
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
    await loadDetail()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 仅允许指定审核人对当前版本作出完整的逐项结论。 */
async function submitReview(approved: boolean) {
  const order = selectedOrder.value
  const deliverable = currentDeliverable.value
  if (!order || order.status !== 'IN_REVIEW' || !deliverable || busy.value || !isReviewer.value || !can('WORK_ORDER_REVIEW')
    || deliverable.submittedBy === props.userId || !complete.value || !reviewReason.value.trim()
    || (approved && !canApprove.value)) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    await props.api.reviewDeliverable(props.workspaceId, order.id, deliverable.id, {
      lockVersion: order.lockVersion,
      approved,
      reason: reviewReason.value.trim(),
      checks: Object.fromEntries(order.acceptanceItems.map((item) => [item, checks[item]!])),
    })
    notice.value = approved ? '稿件逐项审核通过。' : '稿件已退回，制作人可提交新版本。'
    await loadDetail()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}
/** 服务器按版本校验权限和扫描状态，只按响应媒体类型选择预览器。 */
async function readAttachment(item: DeliverableVersion, fileId: string) {
  const blob = await props.api.downloadDeliverableFile(props.workspaceId, props.orderId, item.id, fileId)
  return remotePreview(blob, fileId)
}

/** 离开制作单后，迟到的下载结果不再触发保存。 */
async function downloadFile(item: DeliverableVersion, fileId: string) {
  error.value = ''
  try {
    const file = await readAttachment(item, fileId)
    if (live) saveBlob(file, file.name)
  } catch (cause) {
    if (live) error.value = messageOf(cause)
  }
}

/** 按稿件版本关联对应的不可变审核记录。 */
function reviewOf(deliverableId: string): DeliverableReview | undefined {
  return detail.value?.reviews.find((item) => item.deliverableId === deliverableId)
}

onMounted(loadDetail)
onBeforeUnmount(() => {
  live = false
  detailRequestSequence++
})
</script>

<template>
  <section :aria-busy="detailLoading || busy" class="page-section task-detail">
    <div class="detail-nav">
      <button class="quiet" type="button" @click="emit('back')"><UiIcon name="back" />返回制作看板</button>
      <button class="quiet" type="button" :disabled="busy || detailLoading" @click="loadDetail"><UiIcon name="refresh" />刷新详情</button>
    </div>
    <RequestFeedback :error="error" :notice="notice" :pending="detailLoading || busy" reload-label="重新读取制作单" @reload="loadDetail" />
    <p v-if="detailLoading" role="status">正在读取制作单…</p>
    <template v-else-if="selectedOrder">
      <article class="work-order-summary">
        <div class="panel-heading plan-summary__heading">
          <div>
            <div class="task-title"><h2>{{ selectedOrder.title }}</h2>
              <span class="status-tag" :class="{ danger: selectedOrder.status === 'CHANGES_REQUESTED', info: ['IN_REVIEW', 'IN_PROGRESS'].includes(selectedOrder.status), pending: ['ASSIGNED','UNASSIGNED'].includes(selectedOrder.status), neutral: selectedOrder.status === 'CANCELLED' }">{{ statusLabels[selectedOrder.status] }}</span>
            </div>
            <p class="muted">{{ pathLabels[selectedOrder.path] }} · {{ typeLabel(selectedOrder.typeCode, selectedOrder.typeRule) }} · {{ selectedOrder.quantity }} 份</p>
          </div>
          <div class="version-actions">
            <button v-if="can('WORK_ORDER_EXECUTE') && selectedOrder.status === 'ASSIGNED' && isAssignee" class="primary" type="button" :disabled="busy" @click="acceptOrder">接单</button>
            <button v-if="can('WORK_ORDER_MANAGE') && ['UNASSIGNED', 'ASSIGNED', 'IN_PROGRESS', 'CHANGES_REQUESTED'].includes(selectedOrder.status)" class="secondary" type="button" :disabled="busy" @click="openAssign">{{ selectedOrder.assigneeId ? '转派' : '分派' }}</button>
            <button v-if="can('ASSET_PUBLISH') && selectedOrder.status === 'APPROVED'" class="primary" type="button" :disabled="busy" @click="publishOrder">核验并发布入库</button>
          </div>
        </div>
        <dl class="version-facts people">
          <dt>制作人</dt><dd>{{ selectedOrder.assigneeDisplayName || '待分派' }}</dd>
          <dt>独立审核人</dt><dd>{{ selectedOrder.reviewerDisplayName || selectedOrder.reviewerId }}</dd>
          <dt>交付截止</dt><dd>{{ local(selectedOrder.dueAt).replace('T', ' ') }}</dd>
          <dt>需求截止</dt><dd>{{ local(selectedOrder.requirementDeadlineAt).replace('T', ' ') }}</dd>
        </dl>
        <details class="requirements"><summary>格式、验收项与使用范围</summary>
          <dl class="version-facts">
          <dt>冻结用途范围</dt><dd>{{ dictionaryLabel(purposes, selectedOrder.purpose) }} · {{ selectedOrder.audience }} · {{ channelLabel(selectedOrder.channel) }} · {{ selectedOrder.region }}</dd>
          <dt>使用窗口</dt><dd>{{ local(selectedOrder.useFrom).replace('T', ' ') }} 至 {{ local(selectedOrder.useUntil).replace('T', ' ') }}</dd>
          <dt>格式要求</dt><dd>{{ selectedOrder.formatSpec }}</dd>
          <template v-if="fieldSummary(selectedOrder.businessFields)"><dt>业务字段</dt><dd>{{ fieldSummary(selectedOrder.businessFields, selectedOrder.typeRule) }}</dd></template>
          <dt>验收项</dt><dd>{{ selectedOrder.acceptanceItems.map(code => itemLabel(code, selectedOrder?.typeRule)).join('、') }}</dd>
          </dl>
        </details>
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
              <option v-for="item in reviewerCandidates" :disabled="item.userId === assignForm.assigneeId" :key="item.userId" :value="item.userId">{{ item.displayName }}</option>
            </select>
          </label>
          <label>交付截止<input v-model="assignForm.dueAt" type="datetime-local" :max="selectedOrder ? local(selectedOrder.requirementDeadlineAt) : undefined" /></label>
        </div>
        <div class="inline-form">
          <button class="primary" type="button" :disabled="busy" @click="saveAssign">保存分派</button>
          <button class="quiet" type="button" :disabled="busy" @click="showAssign = false">收起</button>
        </div>
      </div>

      <details v-if="can('WORK_ORDER_MANAGE') && !['PUBLISHED','CANCELLED'].includes(selectedOrder.status)" class="panel version-action-form">
        <summary>取消制作单</summary>
        <label>发布前取消原因<input v-model="cancelReason" placeholder="说明取消原因，便于释放预占" /></label>
        <button class="secondary danger-button" type="button" :disabled="busy || !cancelReason.trim()" @click="cancelOrder">取消制作单</button>
      </details>

      <details v-if="can('WORK_ORDER_EXECUTE') && isAssignee && selectedOrder.status === 'ASSIGNED'" class="panel version-action-form">
        <summary>拒接制作单</summary>
        <label>拒接原因<input v-model="rejectReason" placeholder="拒接后制作单回到待分派" /></label>
        <button class="secondary danger-button" type="button" :disabled="busy || !rejectReason.trim()" @click="rejectOrder">拒接制作单</button>
      </details>

      <article v-if="can('WORK_ORDER_EXECUTE') && isAssignee && ['IN_PROGRESS','CHANGES_REQUESTED'].includes(selectedOrder.status)" class="panel deliverable-submit">
        <aside v-if="priorFeedback && reviewOf(priorFeedback.id)" class="return-note">
          <strong>第 {{ priorFeedback.submissionNumber }} 版退回意见</strong>
          <p>{{ reviewOf(priorFeedback.id)!.reason }}</p>
          <span v-for="(value, key) in reviewOf(priorFeedback.id)!.checks" :key="key" class="reason-chip">{{ itemLabel(String(key), selectedOrder.typeRule) }} · {{ checkLabels[value] }}</span>
        </aside>
        <div class="panel-heading">
          <div><h2>上传并提交稿件</h2><p class="muted">上传先进入本单暂存资产并经过安全扫描，每次提交会冻结为新稿件版本。</p></div>
        </div>
        <div class="file-upload staging-upload">
          <input ref="fileInput" :disabled="busy" class="file-picker" type="file" aria-label="选择制作稿件文件" @change="onUploadFileChange" />
          <LocalFilePreview v-if="uploadedFile" :file="uploadedFile" />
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
          <label v-for="item in selectedOrder.acceptanceItems" :key="item">{{ itemLabel(item, selectedOrder.typeRule) }} 验收证据<input v-model="evidence[item]" placeholder="说明满足该项的具体事实" /></label>
        </div>
        <BusinessFieldsEditor v-if="selectedOrder.typeRule?.industry" v-model="industryFields" :code="selectedOrder.typeCode"
          :locked="Object.keys(selectedOrder.businessFields ?? {})" :frozen-rule="selectedOrder.typeRule" :disabled="busy" />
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
      <article v-if="selectedOrder.status === 'IN_REVIEW' && currentDeliverable && isReviewer && can('WORK_ORDER_REVIEW') && currentDeliverable.submittedBy !== userId" class="panel review-form">
        <div class="review-heading">
          <h2>逐项审核第 {{ currentDeliverable.submissionNumber }} 版稿件</h2>
          <span role="status">已检查 {{ checkedCount }} / {{ selectedOrder.acceptanceItems.length }}</span>
        </div>
        <div class="submission">
          <strong>{{ currentDeliverable.title }}</strong>
          <p v-if="fieldSummary(currentDeliverable.businessFields)">稿件字段 · {{ fieldSummary(currentDeliverable.businessFields, selectedOrder.typeRule) }}</p>
          <QualityHistory :labels="selectedOrder.typeRule?.industry?.labels" :checks="detail?.qualityChecks?.[currentDeliverable.id]" :timezone="timezone" />
          <p v-if="currentDeliverable.notes">{{ currentDeliverable.notes }}</p>
          <div v-for="(fileId, index) in currentDeliverable.fileIds" :key="fileId" class="attachment">
            <UiIcon name="file" />附件 {{ index + 1 }}
            <LocalFilePreview :label="'当前稿件附件 ' + (index + 1)" :load-file="() => readAttachment(currentDeliverable!, fileId)" />
            <button class="quiet" type="button" @click="downloadFile(currentDeliverable, fileId)">下载</button>
          </div>
        </div>
        <div class="checklist">
          <div v-for="item in selectedOrder.acceptanceItems" :key="item" class="check-row">
            <div><strong>{{ itemLabel(item, selectedOrder.typeRule) }}</strong><p class="muted">{{ currentDeliverable.evidence[item] || '未提供验收证据' }}</p></div>
            <select v-model="checks[item]" :aria-label="itemLabel(item, selectedOrder.typeRule)" :disabled="busy">
              <option disabled :value="undefined">请选择结论</option>
              <option v-for="(label, value) in checkLabels" :key="value" :value="value">{{ label }}</option>
            </select>
          </div>
        </div>
        <label>审核说明 / 退回原因<textarea v-model="reviewReason" maxlength="2000" rows="2" :disabled="busy" placeholder="具体说明审核依据或需要修改的内容" /></label>
        <div class="version-actions">
          <button class="primary" type="button" :disabled="busy || !complete || !canApprove || !reviewReason.trim()" @click="submitReview(true)">批准稿件</button>
          <button class="secondary danger-button" type="button" :disabled="busy || !complete || !reviewReason.trim()" @click="submitReview(false)">退回修订</button>
          <small class="muted">请逐项选择并填写说明，全部通过后才能批准。</small>
        </div>
      </article>
      <div class="work-detail-grid">
        <article class="panel deliverable-history">
          <div class="panel-heading"><h2>稿件版本</h2><p class="muted">按提交版本倒序排列，保留每次审核结论。</p></div>
          <section v-for="item in versions" :key="item.id" class="deliverable-card">
            <header>
              <div><strong>第 {{ item.submissionNumber }} 版 · {{ item.title }}</strong><span class="status-tag" :class="{ danger: item.status === 'CHANGES_REQUESTED', info: item.status === 'SUBMITTED' }">{{ deliverableStatusLabels[item.status] }}</span></div>
              <small>{{ local(item.submittedAt).replace('T', ' ') }}</small>
            </header>
            <p v-if="item.notes">{{ item.notes }}</p>
            <p v-if="fieldSummary(item.businessFields)">稿件字段 · {{ fieldSummary(item.businessFields, selectedOrder.typeRule) }}</p>
            <QualityHistory :labels="selectedOrder.typeRule?.industry?.labels" :checks="detail?.qualityChecks?.[item.id]" :timezone="timezone" />
            <p class="muted">提交人&emsp;{{ item.submittedBy === selectedOrder.assigneeId ? selectedOrder.assigneeDisplayName || item.submittedBy : item.submittedBy }}</p>
            <ul class="plain-list">
              <li v-for="(value, key) in item.evidence" :key="key"><strong>{{ itemLabel(String(key), selectedOrder.typeRule) }}</strong>：{{ value }}</li>
            </ul>
            <details class="license">
              <summary>来源与使用许可</summary>
              <p>{{ item.sourceLicense.sourceName || '未注明来源' }} · {{ item.sourceLicense.author || '未注明作者' }} · {{ item.sourceLicense.acquisitionMethod }}</p>
              <p>凭据&emsp;{{ item.sourceLicense.reference }} · {{ item.sourceLicense.evidence }}</p>
              <p>范围&emsp;{{ [...item.sourceLicense.purposes, ...item.sourceLicense.audiences, ...item.sourceLicense.channels, ...item.sourceLicense.regions].join(' · ') }}</p>
              <p>期限&emsp;{{ local(item.sourceLicense.validFrom) }} 至 {{ local(item.sourceLicense.validUntil) }}</p>
            </details>
            <div v-for="(fileId, index) in item.fileIds" :key="fileId" class="attachment">
              <UiIcon name="file" />附件 {{ index + 1 }}
              <LocalFilePreview :label="'第 ' + item.submissionNumber + ' 版附件 ' + (index + 1)" :load-file="() => readAttachment(item, fileId)" />
              <button class="quiet" type="button" @click="downloadFile(item, fileId)">下载文件 {{ fileId.slice(0, 8) }}</button>
            </div>
            <div v-if="reviewOf(item.id)" class="review-result" :class="{ returned: !reviewOf(item.id)!.approved }">
              <strong>{{ reviewOf(item.id)!.approved ? '审核通过' : '审核退回' }}</strong>
              <p>{{ reviewOf(item.id)!.reason || '无附加说明' }}</p>
              <span v-for="(value, key) in reviewOf(item.id)!.checks" :key="key" class="reason-chip">{{ itemLabel(String(key), selectedOrder.typeRule) }}：{{ checkLabels[value] }}</span>
            </div>
          </section>
          <p v-if="(detail?.deliverables.length ?? 0) === 0" class="empty">尚未提交稿件</p>
        </article>

        <article class="panel timeline-panel">
          <div class="panel-heading"><h2>里程碑与时间线</h2></div>
          <ol class="timeline-list">
            <li v-for="event in detail?.timeline ?? []" :key="event.id">
              <strong>{{ eventLabels[event.eventType] ?? event.eventType }}</strong>
              <span>{{ local(event.createdAt).replace('T', ' ') }}</span>
              <p>{{ event.detail }}</p>
            </li>
          </ol>
          <p v-if="(detail?.timeline.length ?? 0) === 0" class="empty">暂无事件</p>
        </article>
      </div>
    </template>
  </section>
</template>
<style scoped>
.detail-nav, .task-title, .review-heading, .attachment, .check-row { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.detail-nav, .review-heading, .check-row { justify-content: space-between; }
.detail-nav { margin-bottom: 16px; }
.task-detail { overflow-wrap: anywhere; }
.plan-summary__heading .version-actions { margin: 0; }
.plan-summary__heading .version-actions:empty { display: none; }
.task-title h2 { font-size: 24px; }
.task-title + p { margin: 5px 0 0; }
.neutral { background: var(--soft); color: var(--muted); }
.people { padding: 16px 18px; border-radius: 10px; background: var(--soft); }
.requirements, .license { margin: 10px 0; }
summary { padding: 6px 0; color: var(--accent); font-size: 13px; font-weight: 550; }
.version-action-form { padding: 0 14px; margin: 12px 0; }
.version-action-form summary { color: var(--muted); padding-block: 10px; }
.version-action-form button { margin: 10px 0; }
.review-heading span { color: var(--accent); font-size: 13px; }
.submission, .return-note { background: var(--soft); border-radius: 8px; padding: 15px; }
.submission p, .return-note p, .check-row p, .license p { margin: 6px 0 0; }
.return-note, .returned { background: #fff5ec; border-left: 3px solid #ce692e; }
.return-note { margin-bottom: 16px; }
.attachment { font-size: 13px; color: var(--muted); }
.check-row { border-bottom: 1px solid var(--line); padding: 12px 0; }
.check-row > div { flex: 1 1 240px; min-width: 0; }
.check-row select { width: 155px; }
.review-form .version-actions { align-items: center; margin: 0; }
.review-form .version-actions small { font-size: 13px; }
.license { font-size: 13px; }
.deliverable-card header { flex-wrap: wrap; }
.timeline-list li:last-child { padding-bottom: 0; }
.timeline-list li:last-child::before { box-shadow: 0 0 0 4px var(--tint); }
@media (max-width: 620px) {
  .check-row select { width: 100%; }
  .attachment { gap: 6px; }
  .people { grid-template-columns: 75px minmax(0, 1fr); }
  .task-title h2 { font-size: 21px; }
}
</style>
