<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import type { ImportRowDecisionPayload, PlatformApi } from '../api/platform'
import type {
  Asset,
  ImportAction,
  ImportJobDetail,
  ImportRow,
  ImportRowResult,
  ImportSuggestion,
  UploadBatch,
  UploadBatchDetail,
  UploadJob,
  UploadJobStatus,
  WorkspacePermission,
} from '../types/api'

const props = defineProps<{
  api: PlatformApi
  workspaceId: string
  assets: Asset[]
  permissions: WorkspacePermission[]
}>()

const emit = defineEmits<{
  (event: 'changed'): void
}>()

const jobs = ref<UploadJob[]>([])
const batches = ref<UploadBatch[]>([])
const loading = ref(false)
const busy = ref(false)
const hasMore = ref(false)
const error = ref('')
const notice = ref('')
const progress = ref('')
const statusFilter = ref<UploadJobStatus | ''>('')
const batchFilter = ref('')
const extensionFilter = ref('')
const failureCodeFilter = ref('')
const createdFromFilter = ref('')
const createdToFilter = ref('')
const batchDetail = ref<UploadBatchDetail | null>(null)
const retryFiles = reactive<Record<string, File | null>>({})
const selectedFiles = ref<File[]>([])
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
const currentImport = ref<ImportJobDetail | null>(null)
const importActionDrafts = reactive<Record<number, ImportAction | ''>>({})
const importAssetDrafts = reactive<Record<number, string>>({})
const importBusy = ref(false)
const importError = ref('')
const importNotice = ref('')
let jobsRequestSequence = 0
let batchesRequestSequence = 0
let batchDetailRequestSequence = 0
let live = true

onBeforeUnmount(() => {
  live = false
  jobsRequestSequence += 1
  batchesRequestSequence += 1
  batchDetailRequestSequence += 1
})

const canWrite = computed(() => props.permissions.includes('FILE_WRITE'))
const canCreateAsset = computed(() => props.permissions.includes('ASSET_WRITE'))
const draftAssets = computed(() => props.assets.filter((asset) => asset.status === 'DRAFT'))

const statusLabels: Record<UploadJobStatus, string> = {
  READY_FOR_CONFIRM: '待确认',
  IMPORTED: '已确认登记',
  FAILED: '失败',
  QUARANTINED: '已隔离',
  CANCELLED: '已取消',
}

const statusFilterOptions: { value: UploadJobStatus | ''; label: string }[] = [
  { value: '', label: '全部状态' },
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

function messageOf(cause: unknown) {
  return cause instanceof Error ? cause.message : '操作失败，请稍后重试'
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

function replaceJob(updated: UploadJob) {
  jobs.value = jobs.value.map((job) => (job.id === updated.id ? updated : job))
  ensureDrafts(updated)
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
      extension: extensionFilter.value || undefined,
      failureCode: failureCodeFilter.value || undefined,
      createdFrom: toIsoDateTime(createdFromFilter.value),
      createdTo: toIsoDateTime(createdToFilter.value),
      page: 0,
      size: 50,
    })
    if (!live || requestId !== jobsRequestSequence || props.workspaceId !== workspaceId) return
    jobs.value = result.items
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
  if (!detail || busy.value) return
  const workspaceId = props.workspaceId
  const batchId = detail.id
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

/** 判断原任务是否已有待确认或已登记的重试子任务，避免页面上重复触发单项重试。 */
function hasActiveRetry(jobId: string) {
  return jobs.value.some(
    (item) =>
      item.retryOfJobId === jobId &&
      (item.status === 'READY_FOR_CONFIRM' || item.status === 'IMPORTED'),
  )
}

/** 对失败或隔离任务提交替换文件，由服务端使用替换文件自身文件名重新预检并生成带来源的新任务。 */
async function retryJob(job: UploadJob) {
  const file = retryFiles[job.id]
  if (!file) {
    error.value = '请选择用于重试的文件'
    return
  }
  const workspaceId = props.workspaceId
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const retried = await props.api.retryUploadJob(workspaceId, job.id, file)
    if (!live || props.workspaceId !== workspaceId) return
    delete retryFiles[job.id]
    notice.value =
      retried.status === 'READY_FOR_CONFIRM'
        ? `${retried.originalName} 重试预检通过，已进入待确认`
        : `${retried.originalName} 重试后仍需处理：${retried.failureReason || retried.failureCode}`
    await Promise.all([loadJobs(), batchFilter.value ? loadBatchDetail(batchFilter.value) : Promise.resolve()])
  } catch (cause) {
    if (!live || props.workspaceId !== workspaceId) return
    error.value = messageOf(cause)
  } finally {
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

/** 跳过当前文件，不创建资产或版本。 */
function confirmSkip(job: UploadJob) {
  return confirmAction(job, { action: 'SKIP' }, '已跳过')
}

/** 取消失败、隔离或待确认的上传任务。 */
async function cancelJob(job: UploadJob) {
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

/** 先创建批次再逐个上传文件，单项失败不阻断其余文件；切换空间或卸载后不再继续。 */
async function startUpload() {
  const files = [...selectedFiles.value]
  if (busy.value || files.length === 0) return
  const workspaceId = props.workspaceId
  busy.value = true
  error.value = ''
  notice.value = ''
  let readyCount = 0
  let blockedCount = 0
  const failures: string[] = []
  try {
    const batch = await props.api.createUploadBatch(workspaceId)
    if (!live || props.workspaceId !== workspaceId) return
    batches.value = [batch, ...batches.value.filter((item) => item.id !== batch.id)]
    csvBatchId.value = batch.id
    for (let index = 0; index < files.length; index++) {
      if (!live || props.workspaceId !== workspaceId) return
      const file = files[index]
      progress.value = `正在上传 ${index + 1}/${files.length}：${file.name}`
      try {
        const job = await props.api.uploadJob(workspaceId, file, batch.id)
        if (!live || props.workspaceId !== workspaceId) return
        jobs.value = [job, ...jobs.value]
        ensureDrafts(job)
        if (job.status === 'READY_FOR_CONFIRM') readyCount += 1
        else blockedCount += 1
      } catch (cause) {
        if (!live || props.workspaceId !== workspaceId) return
        failures.push(`${file.name}：${messageOf(cause)}`)
      }
    }
    notice.value = `本批上传完成：${readyCount} 个待确认，${blockedCount} 个失败或隔离${failures.length ? `，${failures.length} 个请求失败` : ''}`
    if (failures.length) error.value = failures.join('；')
    selectedFiles.value = []
    if (fileInput.value) fileInput.value.value = ''
  } catch (cause) {
    if (!live || props.workspaceId !== workspaceId) return
    error.value = messageOf(cause)
  } finally {
    if (live) {
      busy.value = false
      progress.value = ''
    }
  }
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
  for (const key of Object.keys(importActionDrafts)) delete importActionDrafts[Number(key)]
  for (const key of Object.keys(importAssetDrafts)) delete importAssetDrafts[Number(key)]
  for (const row of detail.rows) {
    importActionDrafts[row.rowNo] = row.suggestedAction ?? ''
    importAssetDrafts[row.rowNo] = row.suggestedAssetId ?? ''
  }
}

/** 读取选中的 CSV 文件与目标批次，生成逐行预览。 */
async function previewImport() {
  if (importBusy.value) return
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
  importBusy.value = true
  importError.value = ''
  importNotice.value = ''
  try {
    const detail = await props.api.createImportJob(workspaceId, csvBatchId.value, file, buildMapping())
    if (!live || props.workspaceId !== workspaceId) return
    applyImportDetail(detail)
    importNotice.value = `已生成预览：共 ${detail.totalRows} 行，请核对逐行建议后确认导入`
  } catch (cause) {
    if (!live || props.workspaceId !== workspaceId) return
    importError.value = messageOf(cause)
  } finally {
    if (live && props.workspaceId === workspaceId) importBusy.value = false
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

/** 确认导入任务：按逐行选择或预览建议写入草稿资产/版本或关联文件，并展示对账汇总。 */
async function confirmImport() {
  if (importBusy.value || !currentImport.value || currentImport.value.status !== 'PREVIEW') return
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
  importBusy.value = true
  importError.value = ''
  importNotice.value = ''
  try {
    const detail = await props.api.confirmImportJob(workspaceId, job.id, { decisions })
    if (!live || props.workspaceId !== workspaceId) return
    applyImportDetail(detail)
    importNotice.value = `导入完成：共 ${detail.totalRows} 行，新建 ${detail.createdCount}、追加 ${detail.appendedCount}、关联 ${detail.linkedCount}、跳过 ${detail.skippedCount}、待补证据 ${detail.pendingEvidenceCount}、失败 ${detail.failedCount}`
    emit('changed')
    await Promise.all([loadJobs(), loadBatches()])
  } catch (cause) {
    if (!live || props.workspaceId !== workspaceId) return
    importError.value = messageOf(cause)
  } finally {
    if (live && props.workspaceId === workspaceId) importBusy.value = false
  }
}

onMounted(() => {
  loadJobs()
  loadBatches()
})
</script>

<template>
  <section class="page-section">
    <div class="page-heading">
      <div>
        <h1>上传与导入</h1>
        <p class="muted">文件先独立上传并执行服务端预检，再确认新建资产、关联资产或跳过；CSV 批量导入先生成逐行预览再确认；上传成功不代表已审核或可发布。</p>
      </div>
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
        <button class="secondary" type="button" :disabled="loading" @click="loadJobs">刷新队列</button>
        <button class="secondary" type="button" :disabled="loading" @click="loadBatches">刷新批次</button>
      </div>
    </div>

    <p v-if="error" class="notice">{{ error }}</p>
    <p v-if="notice" class="notice">{{ notice }}</p>

    <div v-if="canWrite" class="panel">
      <h2>选择文件</h2>
      <div class="upload-drop" @dragover.prevent @drop.prevent="onDrop">
        <input
          ref="fileInput"
          class="file-picker"
          type="file"
          multiple
          aria-label="选择待上传文件"
          @change="onFileChange"
        />
        <span class="muted">可多选或拖拽文件到此处；支持常见文档、表格、演示、文本、图片和音视频。</span>
      </div>
      <p v-if="selectedFiles.length" class="muted">
        已选择 {{ selectedFiles.length }} 个文件：{{ selectedFiles.map((file) => file.name).join('、') }}
      </p>
      <button
        class="primary"
        type="button"
        :disabled="busy || selectedFiles.length === 0"
        @click="startUpload"
      >
        {{ busy ? progress || '处理中…' : '开始上传并预检' }}
      </button>
    </div>

    <div class="panel table-panel">
      <h2>上传队列</h2>
      <div v-if="batchDetail" class="inline-form">
        <span class="muted">
          批次 {{ batchDetail.id.slice(0, 8) }}：共 {{ batchDetail.totalJobs }} 个任务（待确认 {{ batchDetail.readyCount }}、已登记 {{ batchDetail.importedCount }}、失败 {{ batchDetail.failedCount }}、隔离 {{ batchDetail.quarantinedCount }}、已取消 {{ batchDetail.cancelledCount }}）
        </span>
        <button
          class="secondary"
          type="button"
          :disabled="busy || batchDetail.readyCount + batchDetail.failedCount + batchDetail.quarantinedCount === 0"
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
              <span v-if="job.fileSecurityStatus" class="status-tag">{{ job.fileSecurityStatus }}</span>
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
              <span v-if="job.resultAssetId">资产 {{ job.resultAssetId.slice(0, 8) }}</span>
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
                    :disabled="busy || !retryFiles[job.id]"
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

    <div v-if="canWrite" class="panel">
      <h2>CSV 批量导入</h2>
      <p class="muted">
        上传 UTF-8 CSV 并选择目标上传批次；file_key 只匹配该批次内已上传的文件，不能传路径或外部地址。预览不会写入资产或版本，确认后才创建草稿资产、追加版本或关联文件。未填写字段映射时按模板列名或中文别名自动识别。
      </p>
      <div class="inline-form">
        <input
          class="csv-file-input"
          type="file"
          accept=".csv,text/csv"
          aria-label="选择 CSV 导入文件"
          @change="onCsvFileChange"
        />
        <select v-model="csvBatchId" aria-label="选择目标上传批次">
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
            <input v-model="importMapping[field.key]" :placeholder="field.key" :aria-label="`映射字段 ${field.key}`" />
          </label>
        </div>
      </details>
      <p v-if="importError" class="notice">{{ importError }}</p>
      <p v-if="importNotice" class="notice">{{ importNotice }}</p>

      <template v-if="currentImport">
        <div class="page-heading">
          <div>
            <h3>导入任务 {{ currentImport.originalName }}（{{ currentImport.status === 'PREVIEW' ? '待确认' : '已确认' }}）</h3>
            <p class="muted">
              共 {{ currentImport.totalRows }} 行：新建 {{ currentImport.createdCount }}、追加 {{ currentImport.appendedCount }}、关联 {{ currentImport.linkedCount }}、跳过 {{ currentImport.skippedCount }}、待补证据 {{ currentImport.pendingEvidenceCount }}、失败 {{ currentImport.failedCount }}；各项之和等于输入行数。
            </p>
          </div>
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
        <div class="table-panel">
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
