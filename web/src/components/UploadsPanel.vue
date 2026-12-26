<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { Asset, UploadJob, UploadJobStatus, WorkspacePermission } from '../types/api'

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
const loading = ref(false)
const busy = ref(false)
const hasMore = ref(false)
const error = ref('')
const notice = ref('')
const progress = ref('')
const statusFilter = ref<UploadJobStatus | ''>('')
const selectedFiles = ref<File[]>([])
const titleDrafts = reactive<Record<string, string>>({})
const linkAssetDrafts = reactive<Record<string, string>>({})
const fileInput = ref<HTMLInputElement | null>(null)
let jobsRequestSequence = 0
let live = true

onBeforeUnmount(() => {
  live = false
  jobsRequestSequence += 1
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

/** 加载当前工作空间的上传任务列表；忽略筛选切换后的过期响应。 */
async function loadJobs() {
  const requestId = ++jobsRequestSequence
  loading.value = true
  error.value = ''
  try {
    const result = await props.api.listUploadJobs(props.workspaceId, {
      status: statusFilter.value,
      page: 0,
      size: 50,
    })
    if (!live || requestId !== jobsRequestSequence) return
    jobs.value = result.items
    hasMore.value = result.hasMore
    jobs.value.forEach(ensureDrafts)
  } catch (cause) {
    if (!live || requestId !== jobsRequestSequence) return
    error.value = messageOf(cause)
  } finally {
    if (live && requestId === jobsRequestSequence) loading.value = false
  }
}

/** 记录文件选择器中的待上传文件。 */
function onFileChange(event: Event) {
  selectedFiles.value = Array.from((event.target as HTMLInputElement).files ?? [])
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

onMounted(loadJobs)
</script>

<template>
  <section class="page-section">
    <div class="page-heading">
      <div>
        <h1>上传与导入</h1>
        <p class="muted">文件先独立上传并执行服务端预检，再确认新建资产、关联资产或跳过；上传成功不代表已审核或可发布。</p>
      </div>
      <div class="inline-form">
        <select v-model="statusFilter" aria-label="按状态筛选上传任务" @change="loadJobs">
          <option v-for="option in statusFilterOptions" :key="option.value" :value="option.value">{{ option.label }}</option>
        </select>
        <button class="secondary" type="button" :disabled="loading" @click="loadJobs">刷新队列</button>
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
      <p v-if="loading" role="status">正在加载上传任务…</p>
      <table v-else>
        <thead>
          <tr>
            <th>文件名</th><th>状态</th><th>大小</th><th>类型</th><th>安全状态</th><th>预检说明</th><th>结果</th><th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="job in jobs" :key="job.id">
            <td>{{ job.originalName }}</td>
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
  </section>
</template>
