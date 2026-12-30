<script setup lang="ts">
import { saveBlob } from '../api/download'
import UiIcon from './UiIcon.vue'
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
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

const props = defineProps<{
  api: PlatformApi
  workspaceId: string
  assets: Asset[]
  permissions: WorkspacePermission[]
}>()

const emit = defineEmits<{
  (event: 'changed'): void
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
const hasMore = ref(false)
const error = ref('')
const notice = ref('')
const progress = ref('')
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
const queuePaused = ref(false)
const queueBatchId = ref('')
interface LocalUpload { file: File; jobId: string; state: 'QUEUED' | 'UPLOADING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'; loaded: number; total: number; error: string }
const localQueue = ref<LocalUpload[]>([])
/** 暂停后的待传文件必须继续或取消，不能被单项重试替换。 */
const hasQueuedFiles = computed(() => localQueue.value.some(row => row.state === 'QUEUED'))
let currentController: AbortController | null = null
let currentRow: LocalUpload | null = null
let pollTimer: ReturnType<typeof setInterval> | null = null
const versionTypes = reactive<Record<string, string>>({})
const titleDrafts = reactive<Record<string, string>>({})
const linkAssetDrafts = reactive<Record<string, string>>({})
const fileInput = ref<HTMLInputElement | null>(null)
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
  if (currentRow?.jobId) void props.api.cancelUploadJob(props.workspaceId, currentRow.jobId).catch(() => {})
  if (pollTimer) clearInterval(pollTimer)
  jobsRequestSequence += 1
  batchesRequestSequence += 1
  batchDetailRequestSequence += 1
  importRequestSequence += 1
})

const canWrite = computed(() => props.permissions.includes('FILE_WRITE'))
const canCreateAsset = computed(() => props.permissions.includes('ASSET_WRITE'))
const draftAssets = computed(() => props.assets.filter((asset) => asset.status === 'DRAFT'))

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


/** 将字节数格式化为便于阅读的容量。 */
function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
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

function replaceJob(updated: UploadJob) {
  const current = jobs.value.find(job => job.id === updated.id)
  const merged = current ? preferJob(current, updated) : updated
  jobs.value = current ? jobs.value.map(job => job.id === updated.id ? merged : job) : [merged, ...jobs.value]
  ensureDrafts(merged)
}

/** 传输完成与业务登记分开，已经登记的结果同样属于成功传输。 */
function localOutcome(job: UploadJob): LocalUpload['state'] {
  if (job.status === 'CANCELLED') return 'CANCELLED'
  return ['READY_FOR_CONFIRM', 'IMPORTED'].includes(job.status) ? 'COMPLETED' : 'FAILED'
}

/** 将浏览器本地日期时间输入转换为 UTC ISO 字符串，空值或非法值返回 undefined。 */
function toIsoDateTime(value: string) {
  if (!value) return undefined
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? undefined : date.toISOString()
}

/** 加载当前工作空间的上传任务列表；支持组合筛选并忽略过期响应。 */
async function loadJobs() {
  const requestId = ++jobsRequestSequence
  const workspaceId = props.workspaceId
  loading.value = true
  error.value = ''
  try {
    const result = await props.api.listUploadJobs(workspaceId, {
      status: statusFilter.value,
      batchId: batchFilter.value || undefined,
      createdBy: uploaderFilter.value || undefined,
      extension: extensionFilter.value || undefined,
      failureCode: failureCodeFilter.value || undefined,
      createdFrom: toIsoDateTime(createdFromFilter.value),
      createdTo: toIsoDateTime(createdToFilter.value),
      page: 0,
      size: 50,
    })
    if (!live || requestId !== jobsRequestSequence || props.workspaceId !== workspaceId) return
    jobs.value = result.items.map(item => { const current = jobs.value.find(job => job.id === item.id); return current ? preferJob(current, item) : item })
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
  await Promise.all([loadJobs(), loadBatchDetail()])
}

/** 取消当前选中批次中尚未入库的任务，保留已确认登记的资产与任务。 */
async function cancelCurrentBatch() {
  const detail = batchDetail.value
  if (!detail || (busy.value && queueBatchId.value !== detail.id)) return
  const workspaceId = props.workspaceId
  const batchId = detail.id
  const interrupting = busy.value && queueBatchId.value === batchId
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
    notice.value = `批次 ${batchId.slice(0, 8)} 已取消 ${result.cancelledCount} 个任务，保留 ${result.importedKeptCount} 个已入库任务${result.alreadyCancelledCount ? `，${result.alreadyCancelledCount} 个原本已取消` : ''}`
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

/** 对失败或隔离任务提交替换文件，由服务端使用替换文件自身文件名重新预检并生成带来源的新任务。 */
async function retryJob(job: UploadJob) {
  if (busy.value || hasQueuedFiles.value) return
  const file = retryFiles[job.id]
  if (!file) {
    error.value = '请选择用于重试的文件'
    return
  }
  const workspaceId = props.workspaceId
  transferBusy.value = true
  queueBatchId.value = job.batchId
  busy.value = true
  error.value = ''
  notice.value = ''
  const row = reactive<LocalUpload>({ file, jobId: '', state: 'UPLOADING', loaded: 0, total: 0, error: '' })
  localQueue.value = [row]
  try {
    const retried = await props.api.retryUploadJob(workspaceId, job.id, file, { ...transferOptions(row), batchId: job.batchId })
    if (row.state !== 'CANCELLED') row.state = localOutcome(retried)
    if (!live || props.workspaceId !== workspaceId) return
    replaceJob(retried)
    delete retryFiles[job.id]
    notice.value =
      retried.status === 'READY_FOR_CONFIRM'
        ? `${retried.originalName} 重试预检通过，已进入待确认`
        : `${retried.originalName} 重试后仍需处理：${retried.failureReason || retried.failureCode}`
    await Promise.all([loadJobs(), batchFilter.value ? loadBatchDetail(batchFilter.value) : Promise.resolve()])
  } catch (cause) {
    if (!live || props.workspaceId !== workspaceId) return
    if (row.state !== 'CANCELLED') { row.state = 'FAILED'; row.error = messageOf(cause) }
    error.value = messageOf(cause)
  } finally {
    transferBusy.value = false
    if (pollTimer) clearInterval(pollTimer)
    pollTimer = null
    currentController = null
    currentRow = null
    if (live && props.workspaceId === workspaceId) busy.value = false
  }
}

/** 加载当前工作空间的上传批次，用于 CSV 导入选择目标批次；忽略过期响应。 */
async function loadBatches() {
  const requestId = ++batchesRequestSequence
  const workspaceId = props.workspaceId
  try {
    const result = await props.api.listUploadBatches(workspaceId, 0, 50)
    if (!live || requestId !== batchesRequestSequence || props.workspaceId !== workspaceId) return
    batches.value = result.items
    if (!csvBatchId.value || !result.items.some((batch) => batch.id === csvBatchId.value)) {
      csvBatchId.value = result.items[0]?.id ?? ''
    }
  } catch (cause) {
    if (!live || requestId !== batchesRequestSequence || props.workspaceId !== workspaceId) return
    importError.value = messageOf(cause)
  }
}

/** 记录文件选择器中的待上传文件。 */
function onFileChange(event: Event) {
  selectedFiles.value = Array.from((event.target as HTMLInputElement).files ?? [])
}

/** 记录要解析的 CSV 导入文件。 */
function onCsvFileChange(event: Event) {
  const files = Array.from((event.target as HTMLInputElement).files ?? [])
  csvFile.value = files.length ? files[0] : null
}

/** 接收拖拽到上传区域的文件。 */
function onDrop(event: DragEvent) {
  selectedFiles.value = Array.from(event.dataTransfer?.files ?? [])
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

/** 将文件关联到选中的草稿资产。 */
function confirmLink(job: UploadJob) {
  const assetId = linkAssetDrafts[job.id]
  if (!assetId) {
    error.value = '请先选择要关联的草稿资产'
    return
  }
  return confirmAction(job, { action: 'LINK_EXISTING', assetId }, '已关联到所选资产')
}

/** 使用当前上传文件创建独立草稿版本，未知许可保留待补并继续阻断发布。 */
function confirmAppend(job: UploadJob) {
  const assetId = linkAssetDrafts[job.id]
  if (!assetId || !job.fileId || !versionTypes[job.id]?.trim()) { error.value = '请选择资产并填写资料类型'; return }
  return confirmAction(job, {
    action: 'APPEND_VERSION', assetId,
    previousVersionId: props.assets.find(asset => asset.id === assetId)?.currentVersionId ?? undefined,
    content: {
      title: titleDrafts[job.id]?.trim() || job.originalName, typeCode: versionTypes[job.id]!.trim(), tags: [], fileIds: [job.fileId],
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
  if (currentRow?.jobId === job.id) { await cancelLocal(currentRow); return }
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
  currentController = new AbortController()
  currentRow = row
  const workspaceId = props.workspaceId
  return {
    signal: currentController.signal,
    onStatus: updated => {
      if (live) replaceJob(updated)
    },
    onProgress: (loaded, total) => {
      if (!live || row.state === 'CANCELLED') return
      row.loaded = loaded
      row.total = total
    },
    onPrepared: job => {
      row.jobId = job.id
      if (!live || row.state === 'CANCELLED') { void props.api.cancelUploadJob(workspaceId, job.id).catch(() => {}); return }
      replaceJob(job)
      if (pollTimer) clearInterval(pollTimer)
      pollTimer = setInterval(async () => {
        try {
          const updated = await props.api.getUploadJob(workspaceId, job.id)
          if (live) replaceJob(updated)
        } catch { /* 原请求结果继续负责显示错误。 */ }
      }, 1000)
    },
  }
}

/** 取消排队项或当前传输，已成功的其他文件保留。 */
async function cancelLocal(row: LocalUpload) {
  row.state = 'CANCELLED'
  if (row === currentRow) currentController?.abort()
  if (row.jobId) {
    try { const cancelled = await props.api.cancelUploadJob(props.workspaceId, row.jobId); if (live) replaceJob(cancelled) }
    catch (cause) { if (live) error.value = messageOf(cause) }
  }
}

/** 暂停在当前文件结束后生效，取消当前项可立即终止网络传输。 */
function toggleQueue() {
  queuePaused.value = !queuePaused.value
  if (!queuePaused.value && !busy.value) void processQueue()
}

/** 顺序传输保留逐项错误，暂停或取消不重新上传已经完成的文件。 */
async function processQueue() {
  if (busy.value) return
  transferBusy.value = true
  busy.value = true
  const workspaceId = props.workspaceId
  try {
    for (const row of localQueue.value) {
      if (!live || queuePaused.value) break
      if (row.state !== 'QUEUED') continue
      row.state = 'UPLOADING'
      progress.value = `正在上传：${row.file.name}`
      try {
        const job = await props.api.uploadJob(workspaceId, row.file, queueBatchId.value, transferOptions(row))
        if (!live) return
        row.jobId = job.id
        replaceJob(job)
        ensureDrafts(job)
        if ((row as LocalUpload).state !== 'CANCELLED') row.state = localOutcome(job)
        row.error = job.failureReason
      } catch (cause) {
        if (!live) return
        // 取消优先于网络异常的显示，防止迟到异常复活已取消项。
        if ((row as LocalUpload).state !== 'CANCELLED') { row.state = 'FAILED'; row.error = messageOf(cause); error.value = row.error }
      } finally {
        if (pollTimer) clearInterval(pollTimer)
        pollTimer = null
        currentController = null
        currentRow = null
      }
    }
    if (live) {
      notice.value = queuePaused.value ? '队列已暂停，当前文件结束后可继续剩余项。' :
        `本批上传完成：${localQueue.value.filter(row => row.state === 'COMPLETED' && jobs.value.find(job => job.id === row.jobId)?.status !== 'IMPORTED').length} 个待确认，${localQueue.value.filter(row => row.state === 'COMPLETED' && jobs.value.find(job => job.id === row.jobId)?.status === 'IMPORTED').length} 个已登记，${localQueue.value.filter(row => row.state === 'FAILED').length} 个失败或隔离`
      if (!queuePaused.value) { selectedFiles.value = []; if (fileInput.value) fileInput.value.value = '' }
    }
  } finally { transferBusy.value = false; if (live) busy.value = false }
}

/** 开始前展示实际限制，创建批次后每个文件独立传输和预检。 */
async function startUpload() {
  if (busy.value || hasQueuedFiles.value || !uploadPolicy.value || selectedFiles.value.length === 0) return
  const files = [...selectedFiles.value]
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    if (!pendingBatchCreate || files.length !== pendingBatchCreate.files.length || files.some((file, index) => file !== pendingBatchCreate!.files[index]))
      pendingBatchCreate = { files, key: crypto.randomUUID() }
    const batch = await props.api.createUploadBatch(props.workspaceId, pendingBatchCreate.key)
    pendingBatchCreate = null
    if (!live) return
    batches.value = [batch, ...batches.value.filter(item => item.id !== batch.id)]
    queueBatchId.value = batch.id
    csvBatchId.value = batch.id
    queuePaused.value = false
    localQueue.value = files.map(file => ({ file, jobId: '', state: 'QUEUED', loaded: 0, total: 0, error: '' }))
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
    if (live) importBusy.value = false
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
    if (live) importBusy.value = false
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
  await Promise.all([loadJobs(), loadBatches(), loadUploadPolicy()])
}

onMounted(() => { void reloadState() })
</script>

<template>
  <section :aria-busy="loading || busy" class="page-section">
    <div class="page-heading">
      <div>
        <h1>上传与导入</h1>
        <p class="muted">上传后先预检，再确认新建或关联资产。发布前仍需单独审核。</p>
      </div>
      <a v-if="canWrite" class="quiet" href="#csv-import">批量导入 CSV <UiIcon name="arrow" /></a>
    </div>

    <RequestFeedback :error="error" :notice="notice" :pending="busy || loading" reload-label="重新读取当前状态" @reload="reloadState()" />

    <div v-if="canWrite" class="upload-start">
      <label class="upload-drop" @dragover.prevent @drop.prevent="onDrop">
        <UiIcon name="uploads" />
        <strong>拖放文件到这里，或<span>选择文件</span></strong>
        <small v-if="uploadPolicy">支持多选 · 单文件不超过 {{ formatBytes(uploadPolicy.maxFileSizeBytes) }} · 空间配额 {{ formatBytes(uploadPolicy.workspaceQuotaBytes) }}</small>
        <small v-if="uploadPolicy">{{ uploadPolicy.allowedExtensions.join(' · ') }}</small>
        <input
          ref="fileInput"
          class="file-picker"
          type="file"
          multiple
          :accept="uploadPolicy?.allowedExtensions.map(ext => '.' + ext).join(',')"
          aria-label="选择待上传文件"
          @change="onFileChange"
        />
      </label>
      <p v-if="!uploadPolicy" class="notice">上传限制尚未加载。<button class="secondary" type="button" :disabled="busy || loading" @click="loadUploadPolicy()">重新读取上传限制</button></p>
      <p v-if="selectedFiles.length" class="muted">
        已选择 {{ selectedFiles.length }} 个文件：{{ selectedFiles.map((file) => file.name).join('、') }}
      </p>
      <button
        class="primary"
        type="button"
        :disabled="busy || !uploadPolicy || uploadPolicy.allowedExtensions.length === 0 || selectedFiles.length === 0 || hasQueuedFiles"
        @click="startUpload"
      >
        {{ busy ? progress || '处理中…' : '开始上传并预检' }}
      </button>
    </div>

    <div v-if="localQueue.length" class="panel table-panel" tabindex="0" role="region" aria-label="上传与导入明细，可横向滚动">
      <h2>本次传输进度</h2>
      <button class="secondary" type="button" @click="toggleQueue">{{ queuePaused ? '继续队列' : '暂停队列' }}</button>
      <p class="muted">暂停队列在当前文件完成后生效，可取消当前文件立即中止。传输达到 100% 后仍需等待服务端预检。</p>
      <table><thead><tr><th>文件</th><th>大小</th><th>传输进度</th><th>结果</th><th>操作</th></tr></thead>
        <tbody><tr v-for="(row, index) in localQueue" :key="index">
          <td>{{ row.file.name }}</td><td>{{ formatBytes(row.file.size) }}</td>
          <td><progress :value="row.total ? row.loaded : 0" :max="row.total || 1" :aria-label="row.file.name + ' 上传进度'" /> {{ row.total ? Math.min(100, Math.round(row.loaded / row.total * 100)) + '%' : '等待传输' }}</td>
          <td>{{ row.error || ({ QUEUED: '排队中', UPLOADING: '传输或预检中', COMPLETED: '传输完成', FAILED: '失败或隔离', CANCELLED: '已取消' })[row.state] }}</td>
          <td><button v-if="row.state === 'QUEUED' || row.state === 'UPLOADING'" type="button" class="secondary" @click="cancelLocal(row)">取消该文件</button></td>
        </tr></tbody>
      </table>
    </div>
    <div class="panel table-panel" tabindex="0" role="region" aria-label="上传与导入明细，可横向滚动">
      <div class="queue-heading">
        <h2>上传队列</h2>
        <button class="quiet" type="button" :disabled="loading" @click="loadJobs"><UiIcon name="refresh" />刷新队列</button>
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
              批次 {{ batch.id.slice(0, 8) }}
            </option>
          </select>
          <input v-model="uploaderFilter" placeholder="上传人用户 ID" aria-label="按上传人筛选任务" />
          <input v-model="extensionFilter" placeholder="扩展名 如 pdf" aria-label="按文件类型筛选上传任务" />
          <input v-model="failureCodeFilter" placeholder="失败代码 如 EMPTY_FILE" aria-label="按失败原因筛选上传任务" />
          <label>
            开始时间
            <input v-model="createdFromFilter" type="datetime-local" aria-label="按创建时间开始筛选" />
          </label>
          <label>
            结束时间
            <input v-model="createdToFilter" type="datetime-local" aria-label="按创建时间结束筛选" />
          </label>
          <button class="secondary" type="button" :disabled="loading" @click="applyFilters">应用筛选</button>
          <button class="secondary" type="button" :disabled="loading" @click="loadBatches">刷新批次</button>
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
      <table v-else>
        <thead>
          <tr>
            <th>文件名</th><th>状态</th><th>大小</th><th>类型</th><th>安全状态</th><th>预检说明</th><th>结果</th><th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="job in jobs" :key="job.id">
            <td>
              <div>{{ job.originalName }}</div>
              <div v-if="job.retryOfJobId" class="muted">重试自 {{ job.retryOfJobId.slice(0, 8) }}</div>
            </td>
            <td>
              <span class="status-tag" :class="statusClass(job)">{{ statusLabels[job.status] }}</span>
            </td>
            <td>{{ formatBytes(job.sizeBytes) }}</td>
            <td class="mono">{{ job.mimeType || job.detectedMimeType || job.declaredMimeType || '—' }}</td>
            <td>
              <span v-if="job.fileSecurityStatus" class="status-tag" :class="{ pending: ['NOT_SCANNED', 'SCANNING'].includes(job.fileSecurityStatus), danger: ['INFECTED', 'SCAN_FAILED'].includes(job.fileSecurityStatus) }">{{ job.fileSecurityStatus }}</span>
              <span v-else class="muted">—</span>
            </td>
            <td>
              <span v-if="job.failureReason">{{ job.failureReason }}</span>
              <span v-else-if="job.duplicateAssets.length">
                重复候选：{{ job.duplicateAssets.map((asset) => asset.title).join('、') }}
              </span>
              <span v-else class="muted">—</span>
            </td>
            <td>
              <span v-if="job.resultAssetId">资产 {{ job.resultAssetId.slice(0, 8) }} <button v-if="props.permissions.includes('ASSET_READ')" class="secondary" type="button" @click="emit('openAsset', job.resultAssetId)">打开资产与版本</button></span>
              <span v-if="job.resultVersionId">版本 {{ job.resultVersionId.slice(0, 8) }}</span>
              <span v-if="!job.resultAssetId && !job.resultVersionId" class="muted">—</span>
            </td>
            <td>
              <div v-if="job.status === 'READY_FOR_CONFIRM'" class="inline-form">
                <template v-if="canCreateAsset">
                  <input v-model="titleDrafts[job.id]" placeholder="资产标题" aria-label="新建资产标题" />
                  <button class="primary" type="button" :disabled="busy" @click="confirmCreate(job)">新建资产</button>
                </template>
                <select v-if="draftAssets.length" v-model="linkAssetDrafts[job.id]" aria-label="选择要关联的草稿资产">
                  <option value="" disabled>选择草稿资产</option>
                  <option v-for="asset in draftAssets" :key="asset.id" :value="asset.id">{{ asset.title }}</option>
                </select>
                <button
                  v-if="draftAssets.length"
                  class="secondary"
                  type="button"
                  :disabled="busy || !linkAssetDrafts[job.id]"
                  @click="confirmLink(job)"
                >
                  关联资产
                </button>
                <template v-if="canCreateAsset && draftAssets.length">
                  <input v-model="versionTypes[job.id]" placeholder="资料类型编码" aria-label="追加版本资料类型" />
                  <button class="secondary" type="button" :disabled="busy || !linkAssetDrafts[job.id] || !versionTypes[job.id]?.trim()" @click="confirmAppend(job)">追加新版本</button>
                  <small class="muted">新版本来源许可待补，不能直接发布。</small>
                </template>
                <button class="secondary" type="button" :disabled="busy" @click="confirmSkip(job)">跳过</button>
                <button v-if="job.fileId" class="secondary" type="button" :disabled="busy" @click="refreshJob(job)">刷新安全状态</button>
              </div>
              <div v-else-if="['FAILED', 'QUARANTINED', 'CANCELLED'].includes(job.status)" class="inline-form">
                <template v-if="(job.status === 'FAILED' || job.status === 'QUARANTINED') && !hasActiveRetry(job.id)">
                  <input
                    class="retry-file-input"
                    type="file"
                    :aria-label="`选择 ${job.originalName} 的重试文件`"
                    @change="onRetryFileChange(job.id, $event)"
                  />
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
                <button class="secondary" type="button" @click="cancelJob(job)">取消上传</button>
                <button class="secondary" type="button" :disabled="busy" @click="refreshJob(job)">刷新阶段</button>
              </div>
              <span v-else class="muted">—</span>
            </td>
          </tr>
          <tr v-if="jobs.length === 0">
            <td colspan="8" class="empty">暂无上传任务</td>
          </tr>
        </tbody>
      </table>
      <div v-if="hasMore" class="file-more">
        <span class="muted">仅显示最近 50 条，可使用状态筛选缩小范围。</span>
      </div>
    </div>

    <div v-if="canWrite" id="csv-import" class="panel" tabindex="-1">
      <h2>CSV 批量导入</h2>
      <p class="muted">
        上传 UTF-8 CSV 并选择目标上传批次；file_key 只匹配该批次内已上传的文件，不能传路径或外部地址。预览不会写入资产或版本，确认后才创建草稿资产、追加版本或关联文件。未填写字段映射时按模板列名或中文别名自动识别。
      </p>
      <div class="inline-form">
        <input
          class="csv-file-input"
          type="file"
          :disabled="importBusy"
          accept=".csv,text/csv"
          aria-label="选择 CSV 导入文件"
          @change="onCsvFileChange"
        />
        <select v-model="csvBatchId" aria-label="选择目标上传批次" :disabled="importBusy">
          <option value="" disabled>选择上传批次</option>
          <option v-for="batch in batches" :key="batch.id" :value="batch.id">
            批次 {{ batch.id.slice(0, 8) }} · {{ batch.createdAt.slice(0, 19).replace('T', ' ') }}
          </option>
        </select>
        <button class="primary" type="button" :disabled="importBusy || !csvFile || !csvBatchId" @click="previewImport">
          {{ importBusy ? '解析中…' : '解析 CSV 预览' }}
        </button>
      </div>
      <p v-if="csvFile" class="muted">已选择 CSV：{{ csvFile.name }}</p>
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
              <td>{{ new Date(job.createdAt).toLocaleString() }}</td>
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
        <div class="page-heading">
          <div>
            <p class="muted">错误明细包含失败和待补证据行，无问题时仅保留表头。</p>
            <h3>导入任务 {{ currentImport.originalName }}（{{ currentImport.status === 'PREVIEW' ? '待确认' : '已确认' }}）</h3>
            <p class="muted">
              共 {{ currentImport.totalRows }} 行：新建 {{ currentImport.createdCount }}、追加 {{ currentImport.appendedCount }}、关联 {{ currentImport.linkedCount }}、跳过 {{ currentImport.skippedCount }}、待补证据 {{ currentImport.pendingEvidenceCount }}、失败 {{ currentImport.failedCount }}；各项之和等于输入行数。
            </p>
          </div>
          <button class="secondary" type="button" :disabled="importBusy || downloadingErrors || !canWrite" @click="downloadErrors(currentImport)">下载错误明细 CSV</button>
          <button
            v-if="currentImport.status === 'PREVIEW'"
            class="primary"
            type="button"
            :disabled="importBusy"
            @click="confirmImport"
          >
            {{ importBusy ? '确认中…' : '确认导入' }}
          </button>
        </div>
        <div class="table-panel" tabindex="0" role="region" aria-label="上传与导入明细，可横向滚动">
          <table>
            <thead>
              <tr>
                <th>行号</th><th>标题 / 外部键</th><th>类型 / 文件</th><th>建议 / 结果</th><th>缺失与说明</th><th>重复候选</th><th>写入动作</th><th>写入对象 / 结果</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in currentImport.rows" :key="row.id">
                <td>{{ row.rowNo }}</td>
                <td>
                  <div>{{ row.title || '—' }}</div>
                  <div class="muted">{{ row.externalKey || '—' }}</div>
                </td>
                <td>
                  <div class="mono">{{ row.typeCode || '—' }}</div>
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
/* 保留原生文件选择器和键盘焦点，标签提供完整拖放区域。 */
.upload-drop {
  display: grid;
  justify-items: center;
  text-align: center;
  cursor: pointer;
  padding: 26px 12px;
  border: 1px dashed #b5b3dd;
  border-radius: 12px;
  background: #fafaff;
  overflow-wrap: anywhere;
}
.upload-drop:hover, .upload-drop:focus-within { border-color: var(--accent); background: var(--tint); }
.upload-drop .ui-icon { width: 26px; height: 26px; margin-bottom: 5px; }
.upload-drop .ui-icon, .upload-drop span { color: var(--accent); }
.upload-drop small { color: var(--muted); font-size: 12px; }
.upload-drop .file-picker { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; padding: 0; }
.upload-start > p { margin: 12px 0 0; overflow-wrap: anywhere; }
.upload-start > button { margin-top: 14px; }
.upload-start + .table-panel { margin-top: 22px; }
.queue-heading { display: flex; align-items: center; gap: 15px; padding: 12px 18px 0; }
.queue-filters { padding: 6px 18px 14px; }
.queue-filters summary { color: var(--muted); font-size: 13px; width: fit-content; }
.queue-filters .ui-icon { margin-right: 5px; width: 15px; }
.queue-filters .inline-form { margin-top: 12px; align-items: end; }
#csv-import { scroll-margin: 16px; }
.page-heading a { text-decoration: none; }
.page-heading a:hover { text-decoration: underline; }

.mapping-details {
  margin: 12px 0;
}

.mapping-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 8px;
  margin-top: 8px;
}

.mapping-grid label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 0.9rem;
}
</style>
