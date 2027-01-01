<script setup lang="ts">
import { browserTimezone, workspaceTime } from '../api/time'
import { computed, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import AssetActions from './AssetActions.vue'
import { useScanner } from '../composables/useScanner'
import AssetViewer from './AssetViewer.vue'
import UiIcon from './UiIcon.vue'
import AssetPublication from './AssetPublication.vue'
import type { Asset, AssetFile } from '../types/api'

const props = defineProps<{
  /** 来自当前工作空间的 IANA 时区。 */
  timezone?: string
  /** 通过访问校验的当前资产，组件随资产切换重新挂载。 */
  asset: Asset
  /** 当前成员的文件读取及标题更新接口。 */
  api?: PlatformApi
  /** 当前空间与资产、文件的空间必须一致。 */
  workspaceId?: string
  /** 具有草稿编辑权限。 */
  writable?: boolean
  /** 简洁空间优先展示日常取用需要的文件信息。 */
  simple?: boolean
  /** 仅展示当前资产的关联文件。 */
  assetFiles: AssetFile[]
  /** 读取失败与未上传文件分开呈现。 */
  assetFilesError?: string
  /** 由文件接口指示是否可继续加载。 */
  assetFilesHasMore: boolean
  /** 上传、下载和刷新时禁用重复操作。 */
  fileBusy: boolean
  /** 没有文件权限的成员只可浏览版本。 */
  canReadFiles: boolean
  /** 通过版本提醒进入时直接核对稿件。 */
  startVersions?: boolean
  /** 文件写入必须同时满足权限与资产状态要求。 */
  canUpload?: boolean
}>()

const emit = defineEmits<{
  (event: 'refreshAssetFiles'): void
  (event: 'renamed', asset: Asset): void
  (event: 'uploadAssetFile', assetId: string, file: File): void
  (event: 'loadMoreAssetFiles'): void
  (event: 'downloadAssetFile', file: AssetFile): void
}>()

/** 切换区域时保留已选文件和未提交的版本表单。 */
const versions = ref(!props.canReadFiles || !!props.startVersions)
/** 首次打开才创建版本面板，返回文件区后保留未提交的表单。 */
const versionsOpened = ref(versions.value)

/** 不具备文件权限时直接显示版本区，其他成员按需加载。 */
function openVersions() {
  versionsOpened.value = true
  versions.value = true
}
const { description, cleanLabel } = useScanner()
/** 技术信息按需展开，归档或风险提示始终可见。 */
const expanded = ref(!props.simple)
/** 跨时区时额外展示设备时间，主时间仍以空间为准。 */
const deviceZone = browserTimezone()
/** 安全扫描和内容处理各自独立，未开始处理不表示文件可以下载。 */
const securityLabels = { NOT_SCANNED: '待扫描', SCANNING: '扫描中', CLEAN: '扫描通过', INFECTED: '发现风险', SCAN_FAILED: '扫描失败' }
/** 内容提取进度不用于判断文件是否安全。 */
const processingLabels = { NOT_STARTED: '未开始', PROCESSING: '处理中', COMPLETED: '已完成', FAILED: '处理失败' }

const selectedFile = ref<File | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)

/** 记录文件选择器当前文件。 */
function onFileChange(event: Event) {
  selectedFile.value = (event.target as HTMLInputElement).files?.[0] ?? null
}

/** 提交当前资产与已选文件，并重置文件选择器。 */
function submitUpload() {
  if (!props.canUpload || props.fileBusy || props.asset.status !== 'DRAFT') return
  if (!selectedFile.value) return
  emit('uploadAssetFile', props.asset.id, selectedFile.value)
  selectedFile.value = null
  if (fileInput.value) {
    fileInput.value.value = ''
  }
}

/** 将字节数格式化为便于阅读的容量。 */
function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

/** 为安全状态选择区分风险、完成与处理中状态的标签样式。 */
function securityTagClass(status: AssetFile['securityStatus']) {
  if (status === 'INFECTED' || status === 'SCAN_FAILED') return 'danger'
  if (status === 'CLEAN') return ''
  return 'pending'
}

/** 已归档、风险文件与其他资产附件不能触发预览。 */
function readable(file: AssetFile) {
  return props.canReadFiles && props.asset.status !== 'WITHDRAWN' && props.asset.workspaceId === props.workspaceId && file.workspaceId === props.workspaceId
    && file.assetId === props.asset.id && file.securityStatus === 'CLEAN' && (file.lifecycleStatus ?? 'ACTIVE') === 'ACTIVE'
}

/** 仅在已加载、可访问的附件之间连续浏览。 */
const available = computed(() => props.assetFiles.filter(readable))
const viewer = ref<InstanceType<typeof AssetViewer>>()

/** 根据安全状态决定下载按钮文案。 */
function downloadLabel(status: AssetFile['securityStatus']) {
  if (status === 'CLEAN') return '下载'
  if (status === 'INFECTED' || status === 'SCAN_FAILED') return '不可下载'
  return '待扫描'
}
</script>

<template>
  <header class="detail-heading">
    <div class="detail-icon"><UiIcon name="assets" /></div>
    <div>
      <h1>{{ asset.title }}</h1>
      <div class="detail-meta"><AssetPublication :asset="asset" /><time :datetime="asset.createdAt">创建于 {{ workspaceTime(asset.createdAt, timezone) }} · {{ timezone ?? 'UTC' }}</time>
        <span v-if="(timezone ?? 'UTC') !== deviceZone">本机 {{ workspaceTime(asset.createdAt, deviceZone) }} · {{ deviceZone }}</span></div>
    </div>
    <AssetActions :asset="asset" :api="api" :workspace-id="workspaceId" :writable="writable" @renamed="emit('renamed', $event)" />
  </header>
  <div v-if="canReadFiles" role="group" aria-label="资产详情分区" class="detail-switch">
    <button type="button" :aria-pressed="!versions" @click="versions = false">{{ simple ? '文件' : '候选文件' }}</button>
    <button type="button" :aria-pressed="versions" @click="openVersions">版本、许可与审核</button>
  </div>
  <div v-if="canReadFiles" v-show="!versions" class="panel file-panel">
    <div class="file-panel__heading">
      <div>
        <h2>{{ simple ? '文件' : '候选文件' }}</h2>
        <p class="muted">{{ description }}</p>
        <p v-if="simple" class="muted">扫描通过后可以预览和下载。分享链接仅供已有权限的成员使用。</p>
        <p v-else class="muted">「{{ asset.title }}」的候选文件需登记为版本并通过审核后才能发布。</p>
      </div>
      <div class="file-upload">
        <button v-if="simple" type="button" class="quiet" :aria-expanded="expanded" @click="expanded = !expanded">{{ expanded ? '收起详情' : '更多信息' }}</button>
        <input
          v-if="props.canUpload && asset.status === 'DRAFT'"
          ref="fileInput"
          class="file-picker"
          type="file"
          aria-label="选择资产文件"
          @change="onFileChange"
        />
        <button
          v-if="props.canUpload && asset.status === 'DRAFT'"
          class="primary"
          type="button"
          :disabled="props.fileBusy || !selectedFile"
          @click="submitUpload"
        >
          {{ props.fileBusy ? '处理中…' : '上传文件' }}
        </button>
        <button
          class="secondary"
          type="button"
          :disabled="props.fileBusy"
          @click="emit('refreshAssetFiles')"
        >
          刷新状态
        </button>
      </div>
    </div>

    <p v-if="assetFilesError" role="alert" class="notice">文件读取失败，{{ assetFilesError }}。请点击“刷新状态”重试。</p>
    <AssetViewer v-if="api && workspaceId && available.length" ref="viewer" :api="api" :workspace-id="workspaceId"
      :files="available" :busy="fileBusy" @download="emit('downloadAssetFile', $event)" />
    <div v-if="!assetFilesError" class="file-table" tabindex="0" role="region" :aria-label="simple ? '文件，可横向滚动' : '候选文件，可横向滚动'">
      <table>
        <thead>
          <tr>
            <th>文件名</th><th>大小</th><th v-if="expanded">类型</th><th v-if="expanded">生命周期</th><th>安全状态</th><th v-if="expanded">处理状态</th><th v-if="expanded">关联时间</th><th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="file in props.assetFiles" :key="file.fileId">
            <td data-label="文件名">{{ file.originalName }} <small v-if="!expanded && file.lifecycleStatus && file.lifecycleStatus !== 'ACTIVE'">{{ file.lifecycleStatus === 'ARCHIVED' ? '已归档' : '已清理' }}</small></td>
            <td data-label="大小">{{ formatBytes(file.sizeBytes) }}</td>
            <td v-if="expanded" data-label="类型" class="mono">{{ file.mimeType }}</td>
            <td v-if="expanded" data-label="生命周期">{{ ({ ACTIVE: '可用', ARCHIVED: '已归档', DELETED: '已物理清理' })[file.lifecycleStatus ?? 'ACTIVE'] }}</td>
            <td data-label="安全状态">
              <span class="status-tag" :class="securityTagClass(file.securityStatus)">
                {{ file.securityStatus === 'CLEAN' ? cleanLabel : securityLabels[file.securityStatus] }}
              </span>
            </td>
            <td v-if="expanded" data-label="处理状态"><span class="status-tag" :class="{ danger: file.contentProcessingStatus === 'FAILED', neutral: file.contentProcessingStatus === 'NOT_STARTED', pending: file.contentProcessingStatus === 'PROCESSING' }">{{ processingLabels[file.contentProcessingStatus] }}</span></td>
            <td v-if="expanded" data-label="关联时间">{{ workspaceTime(file.createdAt, timezone) }}</td>
            <td data-label="操作">
              <button v-if="api && readable(file)" type="button" class="quiet preview-link" :aria-label="'预览 ' + file.originalName" @click="viewer?.open(file)"><UiIcon name="eye" />预览</button>
              <button
                class="secondary"
                type="button"
                :disabled="props.fileBusy || file.securityStatus !== 'CLEAN' || (file.lifecycleStatus ?? 'ACTIVE') !== 'ACTIVE'"
                :aria-label="downloadLabel(file.securityStatus) + ' ' + file.originalName"
                @click="emit('downloadAssetFile', file)"
              >
                {{ downloadLabel(file.securityStatus) }}
              </button>
            </td>
          </tr>
          <tr v-if="props.assetFiles.length === 0">
            <td :colspan="expanded ? 8 : 4" class="empty">{{ fileBusy ? '正在读取文件…' : '该资产尚未上传文件' }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="props.assetFiles.length > 0 && props.assetFilesHasMore" class="file-more">
      <button
        class="secondary"
        type="button"
        :disabled="props.fileBusy"
        @click="emit('loadMoreAssetFiles')"
      >
        {{ props.fileBusy ? '加载中…' : '加载更多' }}
      </button>
    </div>
  </div>
  <div v-if="versionsOpened" v-show="versions"><slot /></div>
</template>

<style scoped>
.detail-heading, .detail-meta, .detail-switch { display: flex; align-items: center; gap: 14px; }
.detail-heading { margin: 10px 0 24px; flex-wrap: wrap; }
.detail-heading > div:nth-child(2) { flex: 1 1 240px; min-width: 0; }
.file-table :deep(.preview-link) { margin-right: 6px; }
.detail-icon { display: grid; place-items: center; width: 56px; height: 56px; flex: none; border-radius: 14px; background: var(--tint); color: var(--accent); }
.detail-icon .ui-icon { width: 29px; height: 29px; }
.detail-meta { flex-wrap: wrap; gap: 8px 14px; color: var(--muted); font-size: 13px; }
.detail-switch { border-bottom: 1px solid var(--line); gap: 22px; }
.detail-switch button { padding: 10px 2px; margin-bottom: -1px; color: var(--muted); background: transparent; border: 0; border-bottom: 2px solid transparent; font-weight: 550; }
.detail-switch [aria-pressed=true] { color: var(--accent); border-color: currentColor; }
.status-tag.neutral { color: var(--muted); background: var(--soft); }
.file-panel__heading { flex-wrap: wrap; }
.file-panel__heading > div:first-child { flex: 1 1 220px; }
@media (max-width: 800px) {
  .file-panel__heading > div:first-child { flex: auto; }
  .file-picker { flex-basis: 100%; max-width: 100%; }
  .detail-icon { display: none; }
}
@media (max-width: 920px) {
  .file-table table, .file-table tbody { display: block; }
  .file-table thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  .file-table tr { display: grid; padding: 12px 14px; }
  .file-table tr + tr { border-top: 1px solid var(--line); }
  .file-table td { padding: 4px 0; white-space: normal; overflow-wrap: anywhere; border: 0; }
  .file-table td:first-child { font-weight: 600; margin-bottom: 4px; }
  .file-table td:not(:first-child, :last-child) { display: flex; justify-content: space-between; align-items: center; gap: 10px; font-size: 13px; }
  .file-table td:not(:first-child, :last-child)::before { content: attr(data-label); color: var(--muted); flex: none; }
  .file-table button { width: 100%; margin-top: 8px; }
}
</style>
