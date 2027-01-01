<script setup lang="ts">
import BusinessFieldsEditor from './BusinessFieldsEditor.vue'
import { fieldSummary, fieldSnapshot, importedFields, type FieldRow } from './businessFields'
import ContentCodeInput from './ContentCodeInput.vue'
import { utcFromWorkspace, workspaceTime } from '../api/time'
import { contentCatalogKey } from '../composables/useContentTypes'
import { useScanner } from '../composables/useScanner'
import UploadIntake from './UploadIntake.vue'
import RevisionAssetPicker from './RevisionAssetPicker.vue'
import UploadProgress from './UploadProgress.vue'
import LocalFilePreview from './LocalFilePreview.vue'
import { formatBytes, queuedUpload, type LocalUpload } from './uploadFiles'
import { saveBlob } from '../api/download'
import UiIcon from './UiIcon.vue'
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { computed, inject, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import type { ImportRowDecisionPayload, PlatformApi } from '../api/platform'
import type {
  Asset,
  ImportAction,
  ImportJobDetail,
  ImportJobSummary,
  PageResult,
  ImportRow,
  ImportRowResult,
  ImportSuggestion,
  UploadBatch,
  UploadBatchDetail,
  UploadJob,
  UploadJobStatus,
  WorkspacePermission,
  WorkspaceUploadPolicy,
  UploadTransferOptions,
} from '../types/api'

/** 同一批次的不同文件可分别选用空间资料类型。 */
const typeCatalog = inject(contentCatalogKey, null)
const props = defineProps<{
  /** 来自当前工作空间的 IANA 时区。 */
  timezone?: string
  api: PlatformApi
  workspaceId: string
  assets: Asset[]
  permissions: WorkspacePermission[]
  /** 快速入口只展示本次传输，完整队列与 CSV 保留在上传页。 */
  quick?: boolean
  /** 仅在个人或团队目录内快速上传时设置。 */
  folderId?: string
}>()

const emit = defineEmits<{
  (event: 'changed'): void
  (event: 'working', value: boolean): void
  (event: 'showQueue'): void
  (event: 'openAsset', assetId: string): void
}>()

const jobs = ref<UploadJob[]>([])
const batches = ref<UploadBatch[]>([])
const loading = ref(false)
const actionBusy = ref(false)
const transferBusy = ref(false)
/** 单项操作结束不能解除仍在进行的传输保护。 */
const busy = computed({
  get: () => actionBusy.value || transferBusy.value,
  set: (value: boolean) => { actionBusy.value = value },
})
/** 快速入口处理期间不允许意外关闭对话框。 */
watch(busy, value => emit('working', value), { flush: 'sync' })
const hasMore = ref(false)
/** 队列独立翻页，批次按需续取，不能替换用户正在对账的 CSV 批次。 */
const queuePageSize = 50
const jobPage = ref(0)
const nextBatchPage = ref(0)
const loadingBatches = ref(false)
const error = ref('')
const notice = ref('')
/** 导入预览与确认分别显示等待状态，不误报文件传输百分比。 */
const importPhase = ref<'preview' | 'confirm' | ''>('')
const statusFilter = ref<UploadJobStatus | ''>('')
const batchFilter = ref('')
const uploaderFilter = ref('')
const extensionFilter = ref('')
const failureCodeFilter = ref('')
const createdFromFilter = ref('')
const createdToFilter = ref('')
const batchDetail = ref<UploadBatchDetail | null>(null)
const retryFiles = reactive<Record<string, File | null>>({})
const selectedFiles = ref<File[]>([])
const uploadPolicy = ref<WorkspaceUploadPolicy | null>(null)
const { description: scanDescription, cleanLabel } = useScanner()
const queuePaused = ref(false)
const queueBatchId = ref('')
const localQueue = ref<LocalUpload[]>([])
/** 暂停后的待传文件必须继续或取消，不能被单项重试替换。 */
const hasQueuedFiles = computed(() => localQueue.value.some(row => row.state === 'QUEUED'))
let currentController: AbortController | null = null
let currentRow: LocalUpload | null = null
let pollTimer: ReturnType<typeof setInterval> | null = null
const versionTypes = reactive<Record<string, string>>({})
/** 追加版本字段按任务分别保存，不与同批其他文件串用。 */
const versionFields = reactive<Record<string, FieldRow[]>>({})
const titleDrafts = reactive<Record<string, string>>({})
const linkAssetDrafts = reactive<Record<string, string>>({})
/** 仅在主动搜索时装载选择器，避免每个待确认任务都请求内容库。 */
const searchingJob = ref('')
const pickedDrafts = reactive<Record<string, Asset | undefined>>({})

/** 合并同一任务可见的重复候选与本空间最近草稿，候选按身份去重。 */
function linkOptions(job: UploadJob) {
  const options = new Map<string, string>()
  for (const item of job.duplicateAssets) {
    if (item.status === 'DRAFT') options.set(item.assetId, item.title + '（重复候选）')
  }
  for (const asset of draftAssets.value) {
    if (asset.workspaceId === props.workspaceId && !options.has(asset.id)) options.set(asset.id, asset.title)
  }
  const picked = pickedDrafts[job.id]
  if (picked && picked.workspaceId === props.workspaceId) options.set(picked.id, picked.title)
  return Array.from(options, ([id, title]) => ({ id, title }))
}

/** 搜索与快捷选项共用同一确认目标，选择后关闭搜索，防止两个目标同时显示。 */
function pickDraft(job: UploadJob, asset?: Asset) {
  if (!asset || asset.workspaceId !== props.workspaceId || asset.status !== 'DRAFT') return
  pickedDrafts[job.id] = asset
  linkAssetDrafts[job.id] = asset.id
  searchingJob.value = ''
}

const csvFile = ref<File | null>(null)
const csvBatchId = ref('')
const importMapping = reactive<Record<string, string>>({
  external_key: '',
  title: '',
  type_code: '',
  file_key: '',
  scenario_code: '',
  tags: '',
  source_label: '',
  license_ref: '',
  valid_from: '',
  valid_to: '',
})
/** 历史列表仅用于下载，不恢复或改写当前导入表单。 */
const importHistory = ref<PageResult<ImportJobSummary> | null>(null)
/** 单独管理历史查询，避免状态误报为正在确认。 */
const historyBusy = ref(false)
/** 同一时刻最多保存一个错误附件。 */
const downloadingErrors = ref(false)
const currentImport = ref<ImportJobDetail | null>(null)
const problemsOnly = ref(false)
/** 只改变表格显示范围，确认仍按完整预览提交。 */
const importRows = computed(() => {
  const job = currentImport.value
  if (!job) return []
  if (!problemsOnly.value) return job.rows
  return job.rows.filter(row => ['FAILED', 'PENDING_EVIDENCE'].includes(job.status === 'PREVIEW' ? row.suggestedResult : row.resultStatus))
})
const importActionDrafts = reactive<Record<number, ImportAction | ''>>({})
const importAssetDrafts = reactive<Record<number, string>>({})
const importBusy = ref(false)
const importError = ref('')
const importNotice = ref('')
let jobsRequestSequence = 0
let batchesRequestSequence = 0
let batchDetailRequestSequence = 0
/** CSV 输入、当前范围或权限改变后，旧预览和确认响应不再恢复详情。 */
let importRequestSequence = 0
/** 批次响应丢失后原选择继续使用同一键，避免第二次开始创建空批次。 */
let pendingBatchCreate: { files: File[]; key: string } | null = null
/** CSV 响应丢失后保留文件、映射和批次对应的命令身份。 */
let pendingImportCreate: { file: File; batchId: string; mapping: string; key: string } | null = null
let live = true

onBeforeUnmount(() => {
  live = false
  currentController?.abort()
  if (currentRow?.jobId && !currentRow.partStage && currentRow.state === 'UPLOADING') void props.api.cancelUploadJob(props.workspaceId, currentRow.jobId).catch(() => {})
  if (pollTimer) clearInterval(pollTimer)
  jobsRequestSequence += 1
  batchesRequestSequence += 1
  batchDetailRequestSequence += 1
  importRequestSequence += 1
})

const canWrite = computed(() => props.permissions.includes('FILE_WRITE'))
const canCreateAsset = computed(() => props.permissions.includes('ASSET_WRITE'))
/** 目标补读期间撤权，即使之后恢复权限也必须重新选择并确认。 */
watch([canWrite, canCreateAsset, () => props.permissions.includes('ASSET_READ'), () => props.workspaceId], () => {
  searchingJob.value = ''
  for (const id of Object.keys(linkAssetDrafts)) delete linkAssetDrafts[id]
  for (const id of Object.keys(pickedDrafts)) delete pickedDrafts[id]
}, { flush: 'sync' })
/** 只在明确点击“上传并新建草稿”后启用，不影响普通预检与历史任务。 */
const quickBatch = ref(false)
const canQuick = computed(() => canWrite.value && canCreateAsset.value && props.permissions.includes('ASSET_READ'))
const draftAssets = computed(() => props.assets.filter((asset) => asset.status === 'DRAFT'))

/** 同时保留安全状态代码供排障，避免把预检通过误认为可下载。 */
const securityLabels = { NOT_SCANNED: '待扫描', SCANNING: '扫描中', CLEAN: '扫描通过', INFECTED: '发现风险', SCAN_FAILED: '扫描失败' }

const statusLabels: Record<UploadJobStatus, string> = {
  QUEUED: '排队中', RETRYING: '重试排队', UPLOADING: '传输中', UPLOADED: '已接收', CHECKING: '预检中',
  READY_FOR_CONFIRM: '待确认',
  IMPORTED: '已确认登记',
  FAILED: '失败',
  QUARANTINED: '已隔离',
  CANCELLED: '已取消',
}

const statusFilterOptions: { value: UploadJobStatus | ''; label: string }[] = [
  { value: '', label: '全部状态' },
  ...(['QUEUED', 'RETRYING', 'UPLOADING', 'UPLOADED', 'CHECKING'] as UploadJobStatus[]).map(value => ({ value, label: statusLabels[value] })),
  { value: 'READY_FOR_CONFIRM', label: '待确认' },
  { value: 'IMPORTED', label: '已确认登记' },
  { value: 'FAILED', label: '失败' },
  { value: 'QUARANTINED', label: '已隔离' },
  { value: 'CANCELLED', label: '已取消' },
]

const mappingFields: { key: string; label: string; required?: boolean }[] = [
  { key: 'external_key', label: '外部行键' },
  { key: 'title', label: '标题', required: true },
  { key: 'type_code', label: '类型编码', required: true },
  { key: 'file_key', label: '文件键', required: true },
  { key: 'scenario_code', label: '场景编码' },
  { key: 'tags', label: '标签（分号/逗号分隔）' },
  { key: 'source_label', label: '来源标签' },
  { key: 'license_ref', label: '许可引用' },
  { key: 'valid_from', label: '开始日期（yyyy-MM-dd）' },
  { key: 'valid_to', label: '结束日期（yyyy-MM-dd）' },
]

const actionOptions: ImportAction[] = ['CREATE_ASSET', 'APPEND_VERSION', 'LINK_EXISTING', 'SKIP']

const importActionLabels: Record<ImportAction, string> = {
  CREATE_ASSET: '新建资产',
  APPEND_VERSION: '追加版本',
  LINK_EXISTING: '关联已有资产',
  SKIP: '跳过',
}

const importSuggestionLabels: Record<ImportSuggestion, string> = {
  CREATE_ASSET: '建议新建资产',
  APPEND_VERSION: '建议追加版本',
  LINK_EXISTING: '建议关联重复',
  PENDING_EVIDENCE: '待补证据',
  FAILED: '失败',
}

const importResultLabels: Record<ImportRowResult, string> = {
  PENDING: '待确认',
  CREATED: '已新建',
  APPENDED: '已追加',
  LINKED: '已关联',
  SKIPPED: '已跳过',
  PENDING_EVIDENCE: '待补证据',
  FAILED: '失败',
}

const candidateReasonLabels: Record<string, string> = {
  DUPLICATE_CONTENT: '同摘要重复',
  SAME_TITLE: '同名异文',
}

const writeLabels: Record<string, string> = {
  ASSET: '资产',
  ASSET_VERSION: '资产版本',
  FILE_LINK: '文件关联',
}



/** 为状态选择标签样式，失败与隔离使用风险样式。 */
function statusClass(job: UploadJob) {
  if (job.status === 'FAILED' || job.status === 'QUARANTINED') return 'danger'
  if (job.status === 'READY_FOR_CONFIRM' || job.status === 'IMPORTED') return ''
  return 'pending'
}

/** 根据文件名生成默认资产标题（去除扩展名）。 */
function defaultTitle(originalName: string) {
  const dot = originalName.lastIndexOf('.')
  return dot > 0 ? originalName.slice(0, dot) : originalName
}

function ensureDrafts(job: UploadJob) {
  if (titleDrafts[job.id] === undefined) titleDrafts[job.id] = defaultTitle(job.originalName)
  if (linkAssetDrafts[job.id] === undefined) linkAssetDrafts[job.id] = ''
}

/** 任务终态与并发版本单调合并，迟到响应不能复活取消或完成的尝试。 */
function preferJob(current: UploadJob, incoming: UploadJob): UploadJob {
  if (incoming.lockVersion < current.lockVersion || Date.parse(incoming.updatedAt) < Date.parse(current.updatedAt)) return current
  if (current.status === 'CANCELLED' && incoming.status !== 'CANCELLED') return current
  if (current.status === 'IMPORTED' && incoming.status !== 'IMPORTED') return current
  if (['FAILED', 'QUARANTINED'].includes(current.status) && !['CANCELLED', current.status].includes(incoming.status)) return current
  if (current.status === 'READY_FOR_CONFIRM' && ['QUEUED', 'RETRYING', 'UPLOADING', 'UPLOADED', 'CHECKING'].includes(incoming.status)) return current
  return incoming
}

/** 轮询与传输回执可能乱序，后续登记也必须使用合并后的状态。 */
function replaceJob(updated: UploadJob) {
  const current = jobs.value.find(job => job.id === updated.id)
  const merged = current ? preferJob(current, updated) : updated
  jobs.value = current ? jobs.value.map(job => job.id === updated.id ? merged : job) : [merged, ...jobs.value]
  ensureDrafts(merged)
  return merged
}

/** 传输完成与业务登记分开，已经登记的结果同样属于成功传输。 */
function localOutcome(job: UploadJob): LocalUpload['state'] {
  if (job.status === 'CANCELLED') return 'CANCELLED'
  return ['READY_FOR_CONFIRM', 'IMPORTED'].includes(job.status) ? 'COMPLETED' : 'FAILED'
}

/** 加载当前工作空间的上传任务列表；支持组合筛选并忽略过期响应。 */
async function loadJobs(page = jobPage.value) {
  const requestId = ++jobsRequestSequence
  const workspaceId = props.workspaceId
  loading.value = true
  error.value = ''
  try {
    const zone = props.timezone ?? 'UTC'
    const createdFrom = utcFromWorkspace(createdFromFilter.value, zone) ?? undefined
    const createdTo = utcFromWorkspace(createdToFilter.value, zone) ?? undefined
    if (createdFrom && createdTo && createdFrom > createdTo) throw new Error('结束时间不能早于开始时间。')
    const result = await props.api.listUploadJobs(workspaceId, {
      status: statusFilter.value,
      batchId: batchFilter.value || undefined,
      createdBy: uploaderFilter.value || undefined,
      extension: extensionFilter.value || undefined,
      failureCode: failureCodeFilter.value || undefined,
      createdFrom,
      createdTo,
      page,
      size: queuePageSize,
    })
    if (!live || requestId !== jobsRequestSequence || props.workspaceId !== workspaceId) return
    jobs.value = result.items.map(item => { const current = jobs.value.find(job => job.id === item.id); return current ? preferJob(current, item) : item })
    jobPage.value = page
    searchingJob.value = ''
    hasMore.value = result.hasMore
    jobs.value.forEach(ensureDrafts)
  } catch (cause) {
    if (!live || requestId !== jobsRequestSequence || props.workspaceId !== workspaceId) return
    error.value = messageOf(cause)
  } finally {
    if (live && requestId === jobsRequestSequence && props.workspaceId === workspaceId) loading.value = false
  }
}

/** 按当前批次筛选加载批次详情；清空批次时同步清理详情。 */
async function loadBatchDetail(batchId = batchFilter.value) {
  const requestId = ++batchDetailRequestSequence
  const workspaceId = props.workspaceId
  if (!batchId) {
    batchDetail.value = null
    return
  }
  try {
    const detail = await props.api.getUploadBatch(workspaceId, batchId)
    if (!live || requestId !== batchDetailRequestSequence || props.workspaceId !== workspaceId) return
    if (batchFilter.value === batchId) batchDetail.value = detail
  } catch (cause) {
    if (!live || requestId !== batchDetailRequestSequence || props.workspaceId !== workspaceId) return
    error.value = messageOf(cause)
  }
}

/** 应用当前筛选条件并同步刷新选中批次的详情汇总。 */
async function applyFilters() {
  await Promise.all([loadJobs(0), loadBatchDetail()])
}

/** 取消当前选中批次中尚未登记的任务，保留已确认登记的资产与任务。 */
async function cancelCurrentBatch() {
  const detail = batchDetail.value
  if (!detail || (busy.value && queueBatchId.value !== detail.id)) return
  const workspaceId = props.workspaceId
  const batchId = detail.id
  const interrupting = queueBatchId.value === batchId && (transferBusy.value || hasQueuedFiles.value)
  if (interrupting) {
    queuePaused.value = false
    for (const row of localQueue.value) if (row.state === 'QUEUED' || row.state === 'UPLOADING') row.state = 'CANCELLED'
    currentController?.abort()
  }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const result = await props.api.cancelUploadBatch(workspaceId, batchId)
    if (!live || props.workspaceId !== workspaceId) return
    notice.value = `批次 ${batchId.slice(0, 8)} 已取消 ${result.cancelledCount} 个任务，保留 ${result.importedKeptCount} 个已登记任务${result.alreadyCancelledCount ? `，${result.alreadyCancelledCount} 个原本已取消` : ''}`
    await Promise.all([loadJobs(), loadBatchDetail(batchId)])
  } catch (cause) {
    if (!live || props.workspaceId !== workspaceId) return
    error.value = messageOf(cause)
  } finally {
    if (live && props.workspaceId === workspaceId) busy.value = false
  }
}

/** 记录失败或隔离任务单项重试时选择的替换文件。 */
function onRetryFileChange(jobId: string, event: Event) {
  const files = Array.from((event.target as HTMLInputElement).files ?? [])
  retryFiles[jobId] = files.length ? files[0] : null
}

/** 进行中、待确认或已登记的子任务均阻止再次重试。 */
function hasActiveRetry(jobId: string) {
  return jobs.value.some(
    (item) =>
      item.retryOfJobId === jobId &&
      ['QUEUED', 'RETRYING', 'UPLOADING', 'UPLOADED', 'CHECKING', 'READY_FOR_CONFIRM', 'IMPORTED'].includes(item.status),
  )
}

/** 重新选择原件时沿用已有批次，刷新后的续传只做预检，由本人再次决定如何登记。 */
async function resumeJob(job: UploadJob) {
  const file = retryFiles[job.id]
  if (!file || !canWrite.value || busy.value || hasQueuedFiles.value || job.status !== 'UPLOADING' || job.receivedPartBytes == null) return
  quickBatch.value = false
  if (queueBatchId.value !== job.batchId) localQueue.value = []
  queueBatchId.value = job.batchId
  queuePaused.value = false
  localQueue.value = localQueue.value.filter(item => item.jobId !== job.id)
  localQueue.value.push({ ...queuedUpload(file), jobId: job.id, resumeJob: job })
  delete retryFiles[job.id]
  await processQueue()
}

/** 替换失败或隔离文件时保留同批其他传输结果，来源任务仍由服务器校验。 */
async function retryJob(job: UploadJob) {
  if (!canWrite.value || busy.value || hasQueuedFiles.value || hasActiveRetry(job.id)) return
  const file = retryFiles[job.id]
  if (!file) return
  if (queueBatchId.value !== job.batchId) localQueue.value = []
  // 手动选择替换文件只重做预检，不继承上一个批次的自动登记意图。
  quickBatch.value = false
  queueBatchId.value = job.batchId
  queuePaused.value = false
  localQueue.value.push(queuedUpload(file, job.id))
  delete retryFiles[job.id]
  await processQueue()
}

/** 登记与归类各自确认，归类失败不得重传文件或重复创建草稿。 */
async function fileDraft(row: LocalUpload, workspace: string, assetId: string) {
  if (!props.quick || !props.folderId || !live || props.workspaceId !== workspace) return
  try {
    await props.api.moveAssets(workspace, [assetId], props.folderId)
  } catch (cause) {
    if (live && props.workspaceId === workspace) row.error = '草稿已保存，归类未确认，请在全部内容中核对。' + messageOf(cause)
  }
}

/** 仅为本次通过预检且没有重复候选的文件建草稿。登记失败时保留任务，绝不重新传输。 */
async function registerDraft(row: LocalUpload, job: UploadJob, workspace: string) {
  if (!quickBatch.value || !canQuick.value || job.status !== 'READY_FOR_CONFIRM'
    || job.batchId !== queueBatchId.value || row.state !== 'COMPLETED') return
  if (job.duplicateFileId || job.duplicateAssets.length) {
    row.error = '发现重复文件，请在上传队列中选择关联或跳过。'
    return
  }
  if (job.fileSecurityStatus === 'INFECTED' || job.fileSecurityStatus === 'SCAN_FAILED' || !job.fileId) {
    row.error = '文件暂不可登记，请在上传队列中核对安全状态。'
    return
  }
  const title = defaultTitle(job.originalName).trim() || job.originalName.trim()
  if (!title || title.length > 512) {
    row.error = '文件名无法直接用作标题，请在上传队列中手动输入。'
    return
  }
  row.registering = true
  try {
    const updated = await props.api.confirmUploadJob(workspace, job.id, { action: 'CREATE_ASSET', title })
    if (!live || props.workspaceId !== workspace) return
    if (updated.id !== job.id || updated.batchId !== job.batchId || updated.status !== 'IMPORTED' || !updated.resultAssetId) {
      throw new Error('草稿登记结果待核对')
    }
    replaceJob(updated)
    await fileDraft(row, workspace, updated.resultAssetId)
  } catch (cause) {
    if (!live || props.workspaceId !== workspace) return
    // 确认回执丢失时只读核对，服务端可能已经创建草稿。
    try {
      const verified = await props.api.getUploadJob(workspace, job.id)
      if (!live || props.workspaceId !== workspace) return
      if (verified.id === job.id && verified.batchId === job.batchId) {
        replaceJob(verified)
        if (verified.status === 'IMPORTED' && verified.resultAssetId) return await fileDraft(row, workspace, verified.resultAssetId)
        row.state = localOutcome(verified)
      }
    } catch { /* 保留原始失败原因，交由用户在完整队列中确认。 */ }
    row.error = '请在上传队列核对登记结果。' + messageOf(cause)
  } finally {
    row.registering = false
  }
}

/** 网络结果未知先核对原任务，确认失败后才允许生成关联重试，隔离文件必须手动替换。 */
async function recoverTransfer(row: LocalUpload) {
  if (busy.value || hasQueuedFiles.value || !row.interrupted || !canWrite.value) return
  const workspace = props.workspaceId
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    if (row.jobId) {
      const response = await props.api.getUploadJob(workspace, row.jobId)
      if (!live || workspace !== props.workspaceId || !canWrite.value) return
      const job = replaceJob(response)
      if (['IMPORTED', 'READY_FOR_CONFIRM', 'CANCELLED', 'QUARANTINED'].includes(job.status)) {
        row.state = localOutcome(job)
        row.error = job.failureReason
        row.interrupted = false
        await registerDraft(row, job, workspace)
        if (live && props.workspaceId === workspace && jobs.value.some(item => item.id === job.id && item.resultAssetId)) emit('changed')
        return
      }
      if (row.partStage && ['QUEUED', 'RETRYING', 'UPLOADING'].includes(job.status)) {
        row.state = 'QUEUED'
        row.interrupted = false
        row.error = ''
      } else if (job.status !== 'FAILED') {
        row.error = '原任务仍在处理中，请稍后再核对。'
        return
      } else if (hasActiveRetry(job.id)) {
        row.error = '此文件已有重试任务，请查看上传队列。'
        row.interrupted = false
        return
      } else {
        Object.assign(row, queuedUpload(row.file, job.id), { resumeJob: undefined, partStage: undefined, received: undefined })
      }
    } else {
      // 未取得准备回执时必须重用原键、文件、批次和重试来源。
      row.state = 'QUEUED'
      row.interrupted = false
      row.error = ''
    }
  } catch (cause) {
    if (live) row.error = messageOf(cause)
    return
  } finally { busy.value = false }
  queuePaused.value = false
  await processQueue()
}

/** 加载当前工作空间的上传批次，用于 CSV 导入选择目标批次；忽略过期响应。 */
async function loadBatches(page = 0) {
  const requestId = ++batchesRequestSequence
  const workspaceId = props.workspaceId
  loadingBatches.value = true
  try {
    const result = await props.api.listUploadBatches(workspaceId, page, queuePageSize)
    if (!live || requestId !== batchesRequestSequence || props.workspaceId !== workspaceId) return
    const rows = page ? [...batches.value, ...result.items] : result.items
    batches.value = Array.from(new Map(rows.map(batch => [batch.id, batch])).values())
    nextBatchPage.value = result.hasMore && result.items.length ? page + 1 : 0
    if (!csvBatchId.value || !batches.value.some((batch) => batch.id === csvBatchId.value)) {
      csvBatchId.value = result.items[0]?.id ?? ''
    }
  } catch (cause) {
    if (!live || requestId !== batchesRequestSequence || props.workspaceId !== workspaceId) return
    importError.value = messageOf(cause)
  } finally {
    if (requestId === batchesRequestSequence) loadingBatches.value = false
  }
}

/** CSV 输入改变时由原有监听器作废已解析的旧任务。 */
function selectCsv(files: File[]) {
  if (!importBusy.value) csvFile.value = files[0] ?? null
}

async function confirmAction(job: UploadJob, payload: Parameters<PlatformApi['confirmUploadJob']>[2], successText: string) {
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const updated = await props.api.confirmUploadJob(props.workspaceId, job.id, payload)
    if (!live) return
    replaceJob(updated)
    notice.value = `${job.originalName} ${successText}`
    emit('changed')
  } catch (cause) {
    if (!live) return
    error.value = messageOf(cause)
  } finally {
    if (live) busy.value = false
  }
}

/** 以当前文件新建草稿资产并关联文件。 */
function confirmCreate(job: UploadJob) {
  const title = (titleDrafts[job.id] ?? '').trim() || defaultTitle(job.originalName)
  return confirmAction(job, { action: 'CREATE_ASSET', title }, '已新建草稿资产')
}

/** 刷新任务或撤权后，不允许提交已从选项中消失的目标。 */
function selectedDraft(job: UploadJob) {
  const assetId = linkAssetDrafts[job.id]
  return assetId && linkOptions(job).some(asset => asset.id === assetId) ? assetId : ''
}

/** 将文件关联到选中的草稿资产。 */
function confirmLink(job: UploadJob) {
  const assetId = selectedDraft(job)
  if (!assetId) {
    error.value = '请先选择要关联的草稿资产'
    return
  }
  return confirmAction(job, { action: 'LINK_EXISTING', assetId }, '已关联到所选资产')
}

/** 使用当前上传文件创建独立草稿版本，未知许可保留待补并继续阻断发布。 */
async function confirmAppend(job: UploadJob) {
  const assetId = selectedDraft(job)
  if (!assetId || !job.fileId || !versionTypes[job.id]?.trim()) { error.value = '请选择资产并填写资料类型'; return }
  const workspace = props.workspaceId
  let target = pickedDrafts[job.id]?.id === assetId ? pickedDrafts[job.id] : props.assets.find(asset => asset.id === assetId)
  // 重复候选只含摘要。追加之前补读当前正式版本，拒绝迟到的跨任务结果。
  if (!target) {
    busy.value = true
    try {
      target = await props.api.getAsset(workspace, assetId)
    } catch (cause) {
      if (live && props.workspaceId === workspace) error.value = messageOf(cause)
      return
    } finally {
      if (live) busy.value = false
    }
  }
  if (!live || workspace !== props.workspaceId || selectedDraft(job) !== assetId || !canWrite.value || !canCreateAsset.value) return
  if (target.workspaceId !== workspace || target.id !== assetId || target.status !== 'DRAFT') {
    error.value = '该草稿已不可用，请重新选择'
    return
  }
  let businessFields: Record<string,string>
  const rule = typeCatalog?.rules.value.find(row => row.code === versionTypes[job.id]?.trim())
  try {
    businessFields = fieldSnapshot(versionFields[job.id] ?? [], rule)
  }
  catch (cause) { error.value = messageOf(cause); return }
  return confirmAction(job, {
    action: 'APPEND_VERSION', assetId,
    previousVersionId: target.currentVersionId ?? undefined,
    content: {
      ...(rule?.industry ? { bindingEpoch: rule.industry.epoch } : {}),
      title: titleDrafts[job.id]?.trim() || job.originalName, typeCode: versionTypes[job.id]!.trim(), businessFields, tags: [], fileIds: [job.fileId],
      sourceLicense: { sourceType: '', sourceName: '', author: '', acquisitionMethod: '', acquiredAt: null, reference: '', evidence: '', purposes: [], audiences: [], channels: [], regions: [], validFrom: null, validUntil: null },
    },
  }, '已追加独立草稿版本，请到资产详情补全来源许可后送审')
}

/** 跳过当前文件，不创建资产或版本。 */
function confirmSkip(job: UploadJob) {
  return confirmAction(job, { action: 'SKIP' }, '已跳过')
}

/** 取消传输中或尚未确认的任务，当前本地传输同时中止网络。 */
async function cancelJob(job: UploadJob) {
  const pending = localQueue.value.find(item => item.jobId === job.id && ['UPLOADING', 'QUEUED'].includes(item.state))
  if (pending) { await cancelLocal(pending); return }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const updated = await props.api.cancelUploadJob(props.workspaceId, job.id)
    if (!live) return
    replaceJob(updated)
    notice.value = `${job.originalName} 已取消`
  } catch (cause) {
    if (!live) return
    error.value = messageOf(cause)
  } finally {
    if (live) busy.value = false
  }
}

/** 重新读取单个任务，获取异步安全扫描后的最新文件安全状态。 */
async function refreshJob(job: UploadJob) {
  busy.value = true
  error.value = ''
  try {
    const updated = await props.api.getUploadJob(props.workspaceId, job.id)
    if (!live) return
    replaceJob(updated)
  } catch (cause) {
    if (!live) return
    error.value = messageOf(cause)
  } finally {
    if (live) busy.value = false
  }
}

/** 展示服务器实际限制，读取失败时暂停开始操作。 */
async function loadUploadPolicy() {
  try {
    const value = await props.api.uploadPolicy(props.workspaceId)
    if (live) uploadPolicy.value = value
  } catch (cause) { if (live) error.value = messageOf(cause) }
}

/** 新任务登记后立即显示，并轮询服务端的已接收、预检与终态。 */
function transferOptions(row: LocalUpload): UploadTransferOptions {
  const controller = new AbortController()
  currentController = controller
  currentRow = row
  const workspaceId = props.workspaceId
  return {
    prepareKey: row.prepareKey,
    signal: controller.signal,
    resumeJob: row.resumeJob,
    onPartStage: (stage, received) => {
      if (!live || controller.signal.aborted) return
      row.partStage = stage
      row.received = received
    },
    onStatus: updated => {
      if (live && workspaceId === props.workspaceId) replaceJob(updated)
    },
    onProgress: (loaded, total) => {
      if (!live || controller.signal.aborted || row.state === 'CANCELLED') return
      row.loaded = loaded
      row.total = total
    },
    onPrepared: job => {
      row.jobId = job.id
      if (!live && row.partStage) return
      if (!live || row.state === 'CANCELLED') { void props.api.cancelUploadJob(workspaceId, job.id).catch(() => {}); return }
      replaceJob(job)
      if (pollTimer) clearInterval(pollTimer)
      pollTimer = setInterval(async () => {
        try {
          const updated = await props.api.getUploadJob(workspaceId, job.id)
          if (live && currentController === controller && workspaceId === props.workspaceId) replaceJob(updated)
        } catch { /* 原请求结果继续负责显示错误。 */ }
      }, 1000)
    },
  }
}

/** 取消排队项或当前传输，已成功的其他文件保留。 */
async function cancelLocal(row: LocalUpload) {
  row.state = 'CANCELLED'
  if (row === currentRow) currentController?.abort()
  if (!hasQueuedFiles.value) queuePaused.value = false
  if (row.jobId) {
    try { const cancelled = await props.api.cancelUploadJob(props.workspaceId, row.jobId); if (live) replaceJob(cancelled) }
    catch (cause) { if (live) error.value = messageOf(cause) }
  }
}

/** 立即中止在途分片，服务器保留已核验的分片，继续时再次读取真实进度。 */
function pauseFile(row: LocalUpload) {
  if (row !== currentRow || row.state !== 'UPLOADING' || row.partStage !== 'SENDING') return
  queuePaused.value = true
  row.state = 'QUEUED'
  row.loaded = row.received ?? 0
  currentController?.abort()
}

/** 暂停在当前文件结束后生效，取消当前项可立即终止网络传输。 */
function toggleQueue() {
  queuePaused.value = !queuePaused.value
  if (!queuePaused.value && !busy.value) void processQueue()
}

/** 每个文件的网络请求独立结算，迟到的异常不能让已取消项复活。 */
async function transfer(row: LocalUpload, workspaceId: string) {
  row.state = 'UPLOADING'
  try {
    const options = transferOptions(row)
    const batchId = queueBatchId.value
    const response = row.retryOf
      ? await props.api.retryUploadJob(workspaceId, row.retryOf, row.file, { ...options, batchId })
      : await props.api.uploadJob(workspaceId, row.file, batchId, options)
    if (!live || props.workspaceId !== workspaceId) return
    const job = replaceJob(response)
    row.jobId = job.id
    if ((row as LocalUpload).state !== 'CANCELLED') {
      row.state = localOutcome(job)
      row.error = job.failureReason || job.failureCode || ''
      await registerDraft(row, job, workspaceId)
    }
  } catch (cause) {
    if (!live || props.workspaceId !== workspaceId || (row as LocalUpload).state === 'CANCELLED') return
    if ((row as LocalUpload).state === 'QUEUED') return
    if (row.partStage) row.loaded = row.received ?? 0
    row.state = 'FAILED'
    row.interrupted = true
    row.error = messageOf(cause)
  } finally {
    if (pollTimer) clearInterval(pollTimer)
    pollTimer = null
    currentController = null
    currentRow = null
  }
}

/** 顺序传输只消费排队项，暂停和单项重试均不重发其他文件。 */
async function processQueue() {
  if (busy.value || !canWrite.value) return
  const workspaceId = props.workspaceId
  transferBusy.value = true
  error.value = ''
  notice.value = ''
  try {
    for (const row of localQueue.value) {
      if (!live || queuePaused.value || !canWrite.value || props.workspaceId !== workspaceId) break
      if (row.state === 'QUEUED') await transfer(row, workspaceId)
    }
    if (!live || props.workspaceId !== workspaceId) return
    if (!hasQueuedFiles.value) queuePaused.value = false
    const done = localQueue.value.filter(row => row.state === 'COMPLETED')
    const imported = done.filter(row => jobs.value.some(job => job.id === row.jobId && job.status === 'IMPORTED'))
    if (quickBatch.value && imported.length) emit('changed')
    if (queuePaused.value) return
    const failed = localQueue.value.filter(row => row.state === 'FAILED').length
    const cancelled = localQueue.value.filter(row => row.state === 'CANCELLED').length
    const last = localQueue.value.at(-1)
    const summary = quickBatch.value && imported.length === localQueue.value.length
      ? `已将 ${imported.length} 份草稿保存到内容库。`
      : `${done.length - imported.length} 个待确认，${imported.length} 个已登记，${failed} 个失败或隔离，${cancelled} 个已取消`
    if (last?.retryOf && last.state === 'COMPLETED') notice.value = '重试预检通过，原任务仍保留在上传队列。'
    else if (failed) error.value = summary
    else if (done.length) notice.value = summary
    if (batchFilter.value === queueBatchId.value) await loadBatchDetail()
  } finally { transferBusy.value = false }
}

/** 开始前展示实际限制，创建批次后每个文件独立传输和预检。 */
async function startUpload(quick = false) {
  if (quick && !canQuick.value) return
  if (!canWrite.value || busy.value || hasQueuedFiles.value || !uploadPolicy.value?.allowedExtensions.length || !selectedFiles.value.length) return
  const files = [...selectedFiles.value]
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    if (!pendingBatchCreate || files.length !== pendingBatchCreate.files.length || files.some((file, index) => file !== pendingBatchCreate!.files[index]))
      pendingBatchCreate = { files, key: crypto.randomUUID() }
    const workspace = props.workspaceId
    const batch = await props.api.createUploadBatch(workspace, pendingBatchCreate.key)
    pendingBatchCreate = null
    if (!live || props.workspaceId !== workspace || !canWrite.value) return
    batches.value = [batch, ...batches.value.filter(item => item.id !== batch.id)]
    quickBatch.value = quick
    queueBatchId.value = batch.id
    if (!csvFile.value && !importBusy.value) csvBatchId.value = batch.id
    queuePaused.value = false
    localQueue.value = files.map(file => queuedUpload(file))
    selectedFiles.value = []
  } catch (cause) { if (live) error.value = messageOf(cause); return }
  finally { if (live) busy.value = false }
  if (live) await processQueue()
}

/** 汇总用户填写的字段映射，空白项交给服务端自动识别。 */
function buildMapping() {
  const mapping: Record<string, string> = {}
  for (const field of mappingFields) {
    const value = (importMapping[field.key] ?? '').trim()
    if (value) mapping[field.key] = value
  }
  return mapping
}

/** 应用导入任务详情并重置逐行动作与目标资产草稿，避免旧行残留。 */
function applyImportDetail(detail: ImportJobDetail) {
  problemsOnly.value = false
  currentImport.value = detail
  importHistory.value = null
  for (const key of Object.keys(importActionDrafts)) delete importActionDrafts[Number(key)]
  for (const key of Object.keys(importAssetDrafts)) delete importAssetDrafts[Number(key)]
  for (const row of detail.rows) {
    importActionDrafts[row.rowNo] = row.suggestedAction ?? ''
    importAssetDrafts[row.rowNo] = row.suggestedAssetId ?? ''
  }
}

/** 读取选中的 CSV 文件与目标批次，生成逐行预览。 */
async function previewImport() {
  if (importBusy.value || !canWrite.value) return
  if (!csvBatchId.value) {
    importError.value = '请先选择目标上传批次'
    return
  }
  if (!csvFile.value) {
    importError.value = '请选择要导入的 CSV 文件'
    return
  }
  const workspaceId = props.workspaceId
  const file = csvFile.value
  const batchId = csvBatchId.value
  const requestId = ++importRequestSequence
  importBusy.value = true
  importPhase.value = 'preview'
  importError.value = ''
  importNotice.value = ''
  try {
    const mapping = buildMapping()
    const mappingIdentity = JSON.stringify(mapping)
    if (!pendingImportCreate || pendingImportCreate.file !== file || pendingImportCreate.batchId !== batchId || pendingImportCreate.mapping !== mappingIdentity)
      pendingImportCreate = { file, batchId, mapping: mappingIdentity, key: crypto.randomUUID() }
    const detail = await props.api.createImportJob(workspaceId, batchId, file, mapping, pendingImportCreate.key)
    if (!live || requestId !== importRequestSequence || props.workspaceId !== workspaceId || !canWrite.value) return
    pendingImportCreate = null
    applyImportDetail(detail)
    importNotice.value = detail.status === 'CONFIRMED'
      ? `已取回原任务的确认结果：共 ${detail.totalRows} 行，无需再次确认导入`
      : `已生成预览：共 ${detail.totalRows} 行，请核对逐行建议后确认导入`
  } catch (cause) {
    if (!live || requestId !== importRequestSequence || props.workspaceId !== workspaceId) return
    importError.value = messageOf(cause)
  } finally {
    if (live) { importBusy.value = false; importPhase.value = '' }
  }
}

/** 列出某行可选的草稿资产：优先展示重复候选，再补充当前可写的草稿资产。 */
function importTargetOptions(row: ImportRow) {
  const options = new Map<string, string>()
  for (const candidate of row.duplicateCandidates) {
    if (candidate.status !== 'DRAFT') continue
    options.set(candidate.assetId, `${candidate.title}（${candidateReasonLabels[candidate.reason] ?? candidate.reason} · ${candidate.status}）`)
  }
  for (const asset of draftAssets.value) {
    if (!options.has(asset.id)) options.set(asset.id, `${asset.title}（草稿）`)
  }
  if (row.suggestedAssetId && !options.has(row.suggestedAssetId)) {
    options.set(row.suggestedAssetId, '预览建议目标资产')
  }
  return Array.from(options, ([id, label]) => ({ id, label }))
}

/** 按需查看当前账号有权读取的历史任务，不重新上传文件或确认导入。 */
async function loadImportHistory(page = 0) {
  if (!canWrite.value || historyBusy.value) return
  const workspace = props.workspaceId
  const sequence = importRequestSequence
  const current = () => live && sequence === importRequestSequence && props.workspaceId === workspace && canWrite.value
  historyBusy.value = true
  importError.value = ''
  try {
    const result = await props.api.listImportJobs(workspace, { page, size: 10 })
    if (current()) importHistory.value = result
  } catch (cause) {
    if (current()) {
      importHistory.value = null
      importError.value = messageOf(cause)
    }
  } finally {
    if (live) historyBusy.value = false
  }
}

/** 仅在当前作用域有效时保存附件，切换批次或空间即丢弃迟到响应。 */
async function downloadErrors(job: ImportJobSummary) {
  if (downloadingErrors.value || importBusy.value || !canWrite.value) return
  const workspaceId = props.workspaceId
  const sequence = ++importRequestSequence
  const current = () => live && sequence === importRequestSequence && props.workspaceId === workspaceId && canWrite.value
  downloadingErrors.value = true
  importError.value = ''
  try {
    const blob = await props.api.downloadImportErrors(workspaceId, job.id)
    if (current()) saveBlob(blob, `import-errors-${job.id}.csv`)
  } catch (cause) {
    if (current()) importError.value = messageOf(cause)
  } finally {
    if (live) downloadingErrors.value = false
  }
}

/** 确认导入任务：按逐行选择或预览建议写入草稿资产/版本或关联文件，并展示对账汇总。 */
async function confirmImport() {
  if (importBusy.value || !canWrite.value || !currentImport.value || currentImport.value.status !== 'PREVIEW') return
  const job = currentImport.value
  const decisions: ImportRowDecisionPayload[] = []
  for (const row of job.rows) {
    if (row.suggestedResult === 'FAILED') continue
    const action = (importActionDrafts[row.rowNo] || row.suggestedAction) as ImportAction | null
    if (!action) continue
    if (action === 'LINK_EXISTING' || action === 'APPEND_VERSION') {
      const assetId = importAssetDrafts[row.rowNo]
      if (!assetId) {
        importError.value = `第 ${row.rowNo} 行需要选择目标草稿资产`
        return
      }
      decisions.push({ rowNo: row.rowNo, action, assetId })
    } else {
      decisions.push({ rowNo: row.rowNo, action })
    }
  }
  const workspaceId = props.workspaceId
  const requestId = ++importRequestSequence
  importBusy.value = true
  importPhase.value = 'confirm'
  importError.value = ''
  importNotice.value = ''
  try {
    const detail = await props.api.confirmImportJob(workspaceId, job.id, { decisions })
    if (!live || props.workspaceId !== workspaceId) return
    emit('changed')
    if (requestId !== importRequestSequence || !canWrite.value) return
    applyImportDetail(detail)
    importNotice.value = `导入完成：共 ${detail.totalRows} 行，新建 ${detail.createdCount}、追加 ${detail.appendedCount}、关联 ${detail.linkedCount}、跳过 ${detail.skippedCount}、待补证据 ${detail.pendingEvidenceCount}、失败 ${detail.failedCount}`
    await Promise.all([loadJobs(), loadBatches()])
  } catch (cause) {
    if (!live || requestId !== importRequestSequence || props.workspaceId !== workspaceId) return
    importError.value = messageOf(cause)
  } finally {
    if (live) { importBusy.value = false; importPhase.value = '' }
  }
}

/** 历史任务不随空间或授权切换保留。 */
watch([() => props.workspaceId, canWrite], () => { importHistory.value = null }, { flush: 'sync' })

/** 新输入须重新预览，不允许旧文件、旧批次或旧映射的结果继续提供确认入口。 */
watch([() => props.workspaceId, canWrite, csvFile, csvBatchId, () => JSON.stringify(buildMapping())], () => {
  importRequestSequence += 1
  currentImport.value = null
  importError.value = ''
  importNotice.value = ''
  for (const key of Object.keys(importActionDrafts)) delete importActionDrafts[Number(key)]
  for (const key of Object.keys(importAssetDrafts)) delete importAssetDrafts[Number(key)]
}, { flush: 'sync' })

/** 仅刷新队列、批次及上传限制，不重发上传、导入确认或其他写入。 */
async function reloadState() {
  if (busy.value || loading.value) return
  if (props.quick) {
    error.value = ''
    await loadUploadPolicy()
    return
  }
  await Promise.all([loadJobs(), loadBatches(), loadUploadPolicy()])
}

onMounted(() => { void reloadState() })
</script>

<template>
  <section :aria-busy="loading || busy" class="page-section">
    <div v-if="!quick" class="page-heading">
      <div>
        <h1>上传文件与记录</h1>
        <p class="muted">上传并保存到内容库，或仅预检文件，稍后手动关联或批量导入。</p>
      </div>
      <a v-if="canWrite" class="secondary" href="#csv-import">批量导入 CSV <UiIcon name="arrow" /></a>
    </div>

    <RequestFeedback :error="error" :notice="notice" :pending="busy || loading" reload-label="重新读取当前状态" @reload="reloadState()" />

    <section v-if="canWrite" class="upload-start" aria-label="添加文件">
      <p class="muted">{{ scanDescription }}</p>
      <UploadIntake :disabled="busy || hasQueuedFiles" :files="selectedFiles" :policy="uploadPolicy" @change="selectedFiles = $event" />
      <p v-if="!uploadPolicy" class="notice">上传限制尚未加载。<button class="secondary" type="button" :disabled="busy || loading" @click="loadUploadPolicy()">重新读取上传限制</button></p>
      <div v-if="selectedFiles.length || transferBusy || hasQueuedFiles" class="start-actions">
        <span class="muted">{{ quick && queuePaused ? '关闭窗口会移除尚未上传的文件，已上传的记录会保留。' : transferBusy || hasQueuedFiles ? '离开此页会中止未完成的传输。' : canQuick ? '新建草稿将使用文件名作为标题，重复文件留在队列中。' : '请核对所选文件。预检失败的文件会单独列出。' }}</span>
        <button v-if="canQuick && !hasQueuedFiles && !transferBusy" class="primary" type="button"
          :disabled="busy || !uploadPolicy?.allowedExtensions.length || !selectedFiles.length"
          @click="startUpload(true)">
          <UiIcon name="uploads" />上传并新建草稿
        </button>
        <button v-if="!quick" :class="canQuick ? 'secondary' : 'primary'" type="button"
          :disabled="busy || !uploadPolicy?.allowedExtensions.length || !selectedFiles.length || hasQueuedFiles"
          @click="startUpload()">
          <UiIcon name="uploads" />{{ transferBusy ? '传输处理中…' : hasQueuedFiles ? '等待继续' : '开始上传并预检' }}
        </button>
      </div>
    </section>
    <UploadProgress v-if="localQueue.length" :rows="localQueue" :jobs="jobs" :paused="queuePaused" :busy="busy"
      :workspace-id="quickBatch && props.permissions.includes('ASSET_READ') ? workspaceId : undefined"
      @open-asset="emit('openAsset', $event)" @toggle="toggleQueue" @pause="pauseFile" @cancel="cancelLocal" @retry="recoverTransfer" @dismiss="localQueue = []" />

    <button v-if="quick" class="quiet" type="button" :disabled="busy || hasQueuedFiles" @click="emit('showQueue')">打开上传队列与批量导入 <UiIcon name="arrow" /></button>
    <div v-else class="panel table-panel job-panel" tabindex="0" role="region" aria-label="上传队列">
      <div class="queue-heading">
        <h2>上传队列</h2><small v-if="jobs.length" class="muted">当前 {{ jobs.length }} 项</small>
        <button class="quiet" type="button" :disabled="loading" @click="loadJobs()"><UiIcon name="refresh" />刷新队列</button>
      </div>
      <details class="queue-filters">
        <summary><UiIcon name="filter" />筛选任务{{ statusFilter || batchFilter || uploaderFilter || extensionFilter || failureCodeFilter || createdFromFilter || createdToFilter ? '（已设置条件）' : '' }}</summary>
        <div class="inline-form">
          <select v-model="statusFilter" aria-label="按状态筛选上传任务" @change="applyFilters">
            <option v-for="option in statusFilterOptions" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
          <select v-model="batchFilter" aria-label="按批次筛选上传任务" @change="applyFilters">
            <option value="">全部批次</option>
            <option v-for="batch in batches" :key="batch.id" :value="batch.id">
              批次 {{ batch.id.slice(0, 8) }} · {{ workspaceTime(batch.createdAt, timezone) }} · {{ timezone ?? 'UTC' }}
            </option>
          </select>
          <input v-model="uploaderFilter" placeholder="上传人用户 ID" aria-label="按上传人筛选任务" />
          <input v-model="extensionFilter" placeholder="扩展名 如 pdf" aria-label="按文件类型筛选上传任务" />
          <input v-model="failureCodeFilter" placeholder="失败代码 如 EMPTY_FILE" aria-label="按失败原因筛选上传任务" />
          <label>
            开始时间（{{ timezone ?? 'UTC' }}）
            <input v-model="createdFromFilter" type="datetime-local" aria-label="按创建时间开始筛选" />
          </label>
          <label>
            结束时间（含此刻，{{ timezone ?? 'UTC' }}）
            <input v-model="createdToFilter" type="datetime-local" aria-label="按创建时间结束筛选" />
          </label>
          <button class="secondary" type="button" :disabled="loading" @click="applyFilters">应用筛选</button>
          <button class="secondary" type="button" :disabled="loading || loadingBatches" @click="loadBatches()">刷新批次</button>
          <button v-if="nextBatchPage" class="secondary" type="button" :disabled="loadingBatches" @click="loadBatches(nextBatchPage)">加载更早批次</button>
        </div>
      </details>
      <div v-if="batchDetail" class="inline-form">
        <span class="muted">
          批次 {{ batchDetail.id.slice(0, 8) }}：共 {{ batchDetail.totalJobs }} 个任务（待确认 {{ batchDetail.readyCount }}、已登记 {{ batchDetail.importedCount }}、失败 {{ batchDetail.failedCount }}、隔离 {{ batchDetail.quarantinedCount }}、已取消 {{ batchDetail.cancelledCount }}）
        </span>
        <button
          class="secondary"
          type="button"
          :disabled="(busy && queueBatchId !== batchDetail.id) || batchDetail.readyCount + batchDetail.failedCount + batchDetail.quarantinedCount + (batchDetail.inFlightCount ?? 0) === 0"
          @click="cancelCurrentBatch"
        >
          取消批次
        </button>
      </div>
      <p v-if="loading" role="status">正在加载上传任务…</p>
      <table v-else class="job-table">
        <thead>
          <tr>
            <th>文件</th><th>处理状态</th><th>登记与操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="job in jobs" :key="job.id">
            <td class="job-file">
              <strong>{{ job.originalName }}</strong>
              <small>{{ formatBytes(job.declaredSizeBytes ?? job.sizeBytes) }} · {{ job.mimeType || job.detectedMimeType || job.declaredMimeType || '未知类型' }}</small>
              <small v-if="job.retryOfJobId">重试自 {{ job.retryOfJobId.slice(0, 8) }}</small>
            </td>
            <td class="job-state">
              <span class="status-tag" :class="statusClass(job)">{{ statusLabels[job.status] }}</span>
              <small v-if="job.fileSecurityStatus" :class="{ risk: ['INFECTED', 'SCAN_FAILED'].includes(job.fileSecurityStatus) }">
                {{ job.fileSecurityStatus === 'CLEAN' ? cleanLabel : securityLabels[job.fileSecurityStatus] }} · {{ job.fileSecurityStatus }}
              </small>
              <small v-if="job.failureReason" class="risk">{{ job.failureReason }}</small>
              <small v-else-if="job.duplicateAssets.length">
                重复候选：{{ job.duplicateAssets.map((asset) => asset.title).join('、') }}
              </small>
            </td>
            <td class="job-actions">
              <span v-if="job.resultAssetId">资产 {{ job.resultAssetId.slice(0, 8) }} <button v-if="props.permissions.includes('ASSET_READ')" class="secondary" type="button" @click="emit('openAsset', job.resultAssetId)">打开资产与版本</button></span>
              <span v-if="job.resultVersionId">版本 {{ job.resultVersionId.slice(0, 8) }}</span>

              <div v-if="job.status === 'READY_FOR_CONFIRM'" class="inline-form">
                <div v-if="canCreateAsset" class="action-group">
                  <input v-model="titleDrafts[job.id]" placeholder="资产标题" aria-label="新建资产标题" />
                  <button class="primary" type="button" :disabled="busy" @click="confirmCreate(job)">新建资产</button>
                </div>
                <details v-if="canWrite && (props.permissions.includes('ASSET_READ') || linkOptions(job).length)" class="existing-asset" :open="!canCreateAsset">
                  <summary>{{ canCreateAsset ? '关联资产或追加版本' : '关联已有资产' }}</summary>
                  <div class="action-group">
                    <select v-model="linkAssetDrafts[job.id]" :disabled="busy" aria-label="选择要关联的草稿资产">
                      <option value="" disabled>选择草稿资产</option>
                      <option v-for="asset in linkOptions(job)" :key="asset.id" :value="asset.id">{{ asset.title }} · {{ asset.id.slice(0, 8) }}</option>
                    </select>
                    <button v-if="props.permissions.includes('ASSET_READ')" class="quiet" type="button" :disabled="busy"
                      @click="searchingJob = searchingJob === job.id ? '' : job.id">{{ searchingJob === job.id ? '收起搜索' : '搜索全部草稿' }}</button>
                    <button class="secondary" type="button" :disabled="busy || !linkAssetDrafts[job.id]" @click="confirmLink(job)">关联资产</button>
                  </div>
                  <RevisionAssetPicker v-if="searchingJob === job.id && props.permissions.includes('ASSET_READ')" drafts-only
                    :api="api" :workspace-id="workspaceId" :disabled="busy" :model-value="linkAssetDrafts[job.id] ?? ''" @picked="pickDraft(job, $event)" />
                  <div v-if="canCreateAsset" class="action-group">
                    <ContentCodeInput v-model="versionTypes[job.id]" kind="type" label="追加版本资料类型" />
                    <BusinessFieldsEditor v-if="versionTypes[job.id]" :code="versionTypes[job.id]!" :model-value="versionFields[job.id] ?? []" :disabled="busy" @update:model-value="versionFields[job.id] = $event" />
                    <button class="secondary" type="button" :disabled="busy || !linkAssetDrafts[job.id] || !versionTypes[job.id]?.trim()" @click="confirmAppend(job)">追加新版本</button>
                    <small class="muted">新版本来源许可待补，不能直接发布。</small>
                  </div>
                </details>
                <button class="quiet" type="button" :disabled="busy" @click="confirmSkip(job)">跳过</button>
                <button v-if="job.fileId" class="quiet" type="button" :disabled="busy" @click="refreshJob(job)">刷新安全状态</button>
              </div>
              <div v-else-if="['FAILED', 'QUARANTINED', 'CANCELLED'].includes(job.status)" class="inline-form">
                <template v-if="(job.status === 'FAILED' || job.status === 'QUARANTINED') && !hasActiveRetry(job.id)">
                  <input
                    class="retry-file-input"
                    :disabled="busy || hasQueuedFiles"
                    type="file"
                    :aria-label="`选择 ${job.originalName} 的重试文件`"
                    @change="onRetryFileChange(job.id, $event)"
                  />
                  <LocalFilePreview v-if="retryFiles[job.id]" :file="retryFiles[job.id]!" />
                  <button
                    class="secondary"
                    type="button"
                    :disabled="busy || hasQueuedFiles || !retryFiles[job.id]"
                    @click="retryJob(job)"
                  >
                    重试失败项
                  </button>
                </template>
                <span
                  v-else-if="(job.status === 'FAILED' || job.status === 'QUARANTINED') && hasActiveRetry(job.id)"
                  class="muted"
                >
                  已有重试任务
                </span>
                <button v-if="job.fileId" class="secondary" type="button" :disabled="busy" @click="refreshJob(job)">刷新安全状态</button>
                <button v-if="job.status !== 'CANCELLED'" class="secondary" type="button" :disabled="busy" @click="cancelJob(job)">取消</button>
              </div>
              <div v-else-if="['QUEUED', 'RETRYING', 'UPLOADING', 'UPLOADED', 'CHECKING'].includes(job.status)" class="inline-form">
                <template v-if="canWrite && job.status === 'UPLOADING' && job.receivedPartBytes != null && job.declaredSizeBytes != null && !busy && !hasQueuedFiles">
                  <small>已保存 {{ formatBytes(job.receivedPartBytes) }} / {{ formatBytes(job.declaredSizeBytes) }}。请选择原文件续传，预检后手动确认。</small>
                  <input class="retry-file-input" type="file" :aria-label="'重新选择原文件 ' + job.originalName" @change="onRetryFileChange(job.id, $event)" />
                  <button class="primary" type="button" :disabled="!retryFiles[job.id]" @click="resumeJob(job)">继续上传</button>
                </template>
                <button class="secondary" type="button" @click="cancelJob(job)">取消上传</button>
                <button class="secondary" type="button" :disabled="busy" @click="refreshJob(job)">刷新阶段</button>
              </div>
              <span v-else-if="!job.resultAssetId && !job.resultVersionId" class="muted">无需操作</span>
            </td>
          </tr>
          <tr v-if="jobs.length === 0">
            <td colspan="3" class="empty">
              <div class="empty-state">
                <UiIcon name="uploads" /><strong>暂无上传任务</strong>
                <span>上传后可在这里查看预检结果、处理重复文件或重新提交。</span>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
      <div v-if="jobPage || hasMore" class="file-more">
        <button class="secondary" type="button" :disabled="loading || busy || !jobPage" @click="loadJobs(jobPage - 1)">上一页任务</button>
        <span>第 {{ jobPage + 1 }} 页</span>
        <button class="secondary" type="button" :disabled="loading || busy || !hasMore" @click="loadJobs(jobPage + 1)">下一页任务</button>
      </div>
    </div>

    <div v-if="!quick && canWrite" id="csv-import" class="panel" tabindex="-1">
      <h2>CSV 批量导入</h2>
      <p class="muted">用 file_key 匹配同批次的文件名，不支持路径或链接。列名可用模板字段或中文别名。以 field. 开头的列（例如 field.SKU）会在新建或追加版本时保存为业务字段，空单元格忽略。</p>
      <div class="csv-layout">
        <UploadIntake csv :files="csvFile ? [csvFile] : []" :disabled="importBusy" @change="selectCsv" />
        <div class="csv-target">
          <label>目标上传批次
            <select v-model="csvBatchId" aria-label="选择目标上传批次" :disabled="importBusy">
              <option value="" disabled>选择上传批次</option>
              <option v-for="batch in batches" :key="batch.id" :value="batch.id">
                批次 {{ batch.id.slice(0, 8) }} · {{ workspaceTime(batch.createdAt, timezone) }} · {{ timezone ?? 'UTC' }}
              </option>
            </select>
          </label>
          <button v-if="nextBatchPage" type="button" class="secondary" :disabled="importBusy || loadingBatches" @click="loadBatches(nextBatchPage)">加载更早批次</button>
          <button class="primary" type="button" :disabled="importBusy || !csvFile || !csvBatchId || downloadingErrors" @click="previewImport">
            {{ importPhase === 'preview' ? '解析中…' : '解析 CSV 预览' }}
          </button>
        </div>
      </div>
      <p v-if="!batches.length && !loading && !importError" class="muted">还没有可选批次，请先上传素材。</p>
      <div v-if="importBusy" role="status" class="import-progress">
        <progress aria-label="CSV 处理进度" />
        {{ importPhase === 'preview' ? '正在上传 CSV 并匹配文件…' : '正在写入已确认的行，请勿重复提交…' }}
      </div>
      <details class="mapping-details">
        <summary>字段映射（可选，留空自动识别）</summary>
        <div class="mapping-grid">
          <label v-for="field in mappingFields" :key="field.key">
            <span>{{ field.label }}<template v-if="field.required"> *</template></span>
            <input v-model="importMapping[field.key]" :placeholder="field.key" :aria-label="`映射字段 ${field.key}`" :disabled="importBusy" />
          </label>
        </div>
      </details>
      <p v-if="importError" class="notice" role="alert">{{ importError }}</p>
      <p v-if="importNotice" class="success-notice" role="status">{{ importNotice }}</p>

      <div class="inline-form">
        <button type="button" class="secondary" :disabled="historyBusy || importBusy" @click="loadImportHistory()">{{ importHistory ? '刷新导入历史' : '查看导入历史' }}</button>
        <button v-if="importHistory" type="button" class="secondary" :disabled="historyBusy" @click="importHistory = null">收起历史</button>
      </div>
      <div v-if="importHistory" class="table-panel" role="region" tabindex="0" aria-label="导入历史">
        <table>
          <thead><tr><th>导入文件</th><th>创建时间</th><th>状态</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="job in importHistory.items" :key="job.id">
              <td>{{ job.originalName }} · {{ job.id.slice(0, 8) }}</td>
              <td>{{ workspaceTime(job.createdAt, timezone) }} · {{ timezone ?? 'UTC' }}</td>
              <td>{{ job.status === 'PREVIEW' ? '待确认' : '已确认' }}</td>
              <td><button class="secondary" type="button" :disabled="importBusy || downloadingErrors" @click="downloadErrors(job)">下载该任务错误 CSV</button></td>
            </tr>
            <tr v-if="!importHistory.items.length"><td colspan="4">暂无导入历史</td></tr>
          </tbody>
        </table>
        <div v-if="importHistory.page || importHistory.hasMore" class="inline-form">
          <button type="button" class="secondary" :disabled="historyBusy || !importHistory.page" @click="loadImportHistory(importHistory.page - 1)">上一页</button>
          <button type="button" class="secondary" :disabled="historyBusy || !importHistory.hasMore" @click="loadImportHistory(importHistory.page + 1)">下一页</button>
        </div>
      </div>
      <template v-if="currentImport">
        <div class="page-heading import-result">
          <div>
            <p class="muted">错误明细包含失败和待补证据行，无问题时仅保留表头。</p>
            <h3>导入任务 {{ currentImport.originalName }}（{{ currentImport.status === 'PREVIEW' ? '待确认' : '已确认' }}）</h3>
            <p class="muted">
              共 {{ currentImport.totalRows }} 行，{{ currentImport.status === 'PREVIEW' ? '预计' : '已' }}新建 {{ currentImport.createdCount }}、追加 {{ currentImport.appendedCount }}、关联 {{ currentImport.linkedCount }}、跳过 {{ currentImport.skippedCount }}、待补证据 {{ currentImport.pendingEvidenceCount }}、失败 {{ currentImport.failedCount }}。
            </p>
          </div>
          <button class="secondary" type="button" :disabled="importBusy || downloadingErrors || !canWrite" @click="downloadErrors(currentImport)">下载错误明细 CSV</button>
          <button
            v-if="currentImport.status === 'PREVIEW'"
            class="primary"
            type="button"
            :disabled="importBusy || downloadingErrors"
            @click="confirmImport"
          >
            {{ importPhase === 'confirm' ? '确认中…' : '确认导入' }}
          </button>
        </div>
        <label class="problem-toggle">
          <input v-model="problemsOnly" type="checkbox" />仅看失败和待补证据行
          <span v-if="problemsOnly" class="muted">显示 {{ importRows.length }} 行，确认范围仍为全部 {{ currentImport.totalRows }} 行</span>
        </label>
        <div class="table-panel" tabindex="0" role="region" aria-label="上传与导入明细，可横向滚动">
          <table>
            <thead>
              <tr>
                <th>行号</th><th>标题 / 外部键</th><th>类型 / 文件</th><th>建议 / 结果</th><th>缺失与说明</th><th>重复候选</th><th>写入动作</th><th>写入对象 / 结果</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!importRows.length"><td colspan="8" class="empty">没有需要处理的行</td></tr>
              <tr v-for="row in importRows" :key="row.id">
                <td>{{ row.rowNo }}</td>
                <td>
                  <div>{{ row.title || '—' }}</div>
                  <div class="muted">{{ row.externalKey || '—' }}</div>
                </td>
                <td>
                  <div class="mono">{{ row.typeCode || '—' }}</div>
                  <div v-if="row.rawData" class="muted">{{ fieldSummary(importedFields(row.rawData)) }}</div>
                  <div class="muted">{{ row.fileKey || '—' }}</div>
                  <div v-if="row.matchedFileName" class="muted">匹配：{{ row.matchedFileName }}</div>
                </td>
                <td>
                  <span
                    v-if="row.resultStatus === 'PENDING'"
                    class="status-tag"
                    :class="row.suggestedResult === 'FAILED' ? 'danger' : ''"
                  >
                    {{ importSuggestionLabels[row.suggestedResult] }}
                  </span>
                  <span v-else class="status-tag" :class="row.resultStatus === 'FAILED' ? 'danger' : ''">
                    {{ importResultLabels[row.resultStatus] }}
                  </span>
                </td>
                <td>
                  <div v-if="row.missingFields.length">缺少必填：{{ row.missingFields.join('、') }}</div>
                  <div v-if="row.missingEvidence.length">缺少证据：{{ row.missingEvidence.join('、') }}</div>
                  <div v-if="row.resultStatus === 'PENDING' && row.validationMessage">{{ row.validationMessage }}</div>
                  <div v-if="row.resultStatus !== 'PENDING' && row.resultMessage">{{ row.resultMessage }}</div>
                  <span
                    v-if="
                      !row.missingFields.length &&
                      !row.missingEvidence.length &&
                      (row.resultStatus === 'PENDING' ? !row.validationMessage : !row.resultMessage)
                    "
                    class="muted"
                  >
                    —
                  </span>
                </td>
                <td>
                  <template v-if="row.duplicateCandidates.length">
                    <div v-for="candidate in row.duplicateCandidates" :key="candidate.assetId + candidate.reason">
                      {{ candidate.title }}（{{ candidateReasonLabels[candidate.reason] ?? candidate.reason }} · {{ candidate.status }}）
                    </div>
                  </template>
                  <span v-else class="muted">—</span>
                </td>
                <td>
                  <template v-if="currentImport.status === 'PREVIEW'">
                    <template v-if="row.suggestedResult !== 'FAILED'">
                      <select v-model="importActionDrafts[row.rowNo]" :aria-label="`第 ${row.rowNo} 行导入动作`">
                        <option v-for="action in actionOptions" :key="action" :value="action">
                          {{ importActionLabels[action] }}
                        </option>
                      </select>
                      <select
                        v-if="importActionDrafts[row.rowNo] === 'LINK_EXISTING' || importActionDrafts[row.rowNo] === 'APPEND_VERSION'"
                        v-model="importAssetDrafts[row.rowNo]"
                        :aria-label="`第 ${row.rowNo} 行目标资产`"
                      >
                        <option value="" disabled>选择目标草稿资产</option>
                        <option v-for="option in importTargetOptions(row)" :key="option.id" :value="option.id">
                          {{ option.label }}
                        </option>
                      </select>
                    </template>
                    <span v-else class="muted">失败行不写入</span>
                  </template>
                  <span v-else>{{ row.chosenAction ? importActionLabels[row.chosenAction] : '—' }}</span>
                </td>
                <td>
                  <div v-if="row.plannedWrites.length">
                    {{ row.plannedWrites.map((write) => writeLabels[write] ?? write).join('、') }}
                  </div>
                  <div v-if="row.resultAssetId" class="muted">资产 {{ row.resultAssetId.slice(0, 8) }}</div>
                  <div v-if="row.resultVersionId" class="muted">版本 {{ row.resultVersionId.slice(0, 8) }}</div>
                  <span
                    v-if="!row.plannedWrites.length && !row.resultAssetId && !row.resultVersionId"
                    class="muted"
                  >
                    —
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.page-heading a { text-decoration: none; color: var(--accent); }
.start-actions, .queue-heading, .problem-toggle, .import-progress { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; }
.start-actions { justify-content: space-between; margin-top: 14px; font-size: 13px; }
.job-panel { margin-top: 26px; }
.queue-heading { padding: 13px 18px 0; }
.queue-heading button { margin-left: auto; }
.queue-filters { padding: 6px 18px 14px; }
.queue-filters summary { color: var(--muted); font-size: 13px; width: fit-content; }
.queue-filters .ui-icon { margin-right: 5px; width: 15px; }
.queue-filters .inline-form { margin-top: 12px; align-items: end; }
.job-table { table-layout: fixed; }
.job-table th:first-child { width: 26%; }
.job-table th:nth-child(2) { width: 22%; }
.job-table td { white-space: normal; overflow-wrap: anywhere; vertical-align: top; padding: 18px; }
.job-table small { display: block; color: var(--muted); font-size: 12px; margin-top: 5px; }
.job-table .risk { color: #ac3328; }
.job-table tr:last-child td { border: 0; }
.job-table .empty { padding: 0; }
.job-actions .inline-form { max-width: 520px; }
.existing-asset { flex: 1 1 150px; min-width: 0; font-size: 13px; color: var(--accent); }
.existing-asset[open] { flex-basis: 100%; }
.existing-asset summary { padding-block: 7px; }
.existing-asset .action-group + .action-group { margin-top: 8px; }
.action-group { display: flex; width: 100%; gap: 6px 9px; flex-wrap: wrap; align-items: center; }
.action-group :is(input, select) { flex: 1; font-size: 13px; padding: 8px; }
.action-group button { min-width: 96px; padding: 8px 10px; font-size: 13px; }
.action-group small { width: 100%; margin: 0; }
#csv-import { scroll-margin: 16px; }
.csv-layout { display: grid; grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr); align-items: start; gap: 18px; margin-block: 20px; }
.csv-target { display: flex; align-items: flex-end; gap: 12px; flex-wrap: wrap; }
.csv-target label { flex: 1 1 170px; }
.csv-target button { flex: auto; }
.import-result { border-top: 1px solid var(--line); margin-top: 16px; padding-top: 16px; }
.import-result h3 { margin-block: 8px; }
.problem-toggle { margin-bottom: 15px; font-size: 13px; }
#csv-import td { white-space: normal; overflow-wrap: anywhere; min-width: 110px; }
#csv-import td:first-child { min-width: 64px; }
#csv-import select { min-width: 0; }
#csv-import td select { min-width: 155px; }
.mapping-details { padding: 12px 0; margin-bottom: 10px; border-block: 1px solid var(--line); }
.mapping-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 180px), 1fr)); gap: 12px; margin-top: 12px; }
.mapping-grid label { font-size: 13px; }
@media (max-width: 1050px) {
  .csv-layout { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 880px) {
  .job-table thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  .job-table, .job-table tbody { display: block; }
  .job-table tr { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, .8fr); gap: 12px; border-top: 1px solid var(--line); padding: 16px; }
  .job-table td { padding: 0; border: 0; }
  .job-table .job-state { text-align: right; }
  .job-table .job-actions, .job-table .empty { grid-column: 1/-1; }
  .queue-heading { gap: 8px; }
  .queue-heading small { display: none; }
  .job-table td.job-file { min-width: 0; }
}
@media (max-width: 560px) {
  .start-actions button { width: 100%; }
  .queue-filters .inline-form > * { width: 100%; }
  .job-table .job-actions .inline-form > button { width: auto; }
}
</style>
