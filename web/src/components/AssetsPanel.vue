<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import UiIcon from './UiIcon.vue'
import type { Asset, AssetFile } from '../types/api'

const props = defineProps<{
  assets: Asset[]
  selectedAssetId: string
  assetFiles: AssetFile[]
  assetFilesHasMore: boolean
  busy: boolean
  fileBusy: boolean
  canCreate?: boolean
  canUpload?: boolean
}>()

const emit = defineEmits<{
  (event: 'createAsset', title: string): void
  (event: 'selectAsset', assetId: string): void
  (event: 'refreshAssetFiles'): void
  (event: 'uploadAssetFile', assetId: string, file: File): void
  (event: 'loadMoreAssetFiles'): void
  (event: 'downloadAssetFile', file: AssetFile): void
}>()

/** 只筛选已加载的资产，避免误导用户以为已经全文检索。 */
const query = ref('')
/** 展示状态由撤回状态和正式版本指针共同决定。 */
const filter = ref('')
/** 与服务端状态分离，避免把已有正式版的修订草稿误判为未发布。 */
function publication(asset: Asset) {
  return asset.status === 'WITHDRAWN' ? '资产已撤回' : asset.currentVersionId ? '已有正式版本' : '待版本发布'
}
/** 筛选不改变当前文件上传目标。 */
const filteredAssets = computed(() => {
  const keyword = query.value.trim().toLocaleLowerCase()
  return props.assets.filter(asset => (!filter.value || publication(asset) === filter.value)
    && asset.title.toLocaleLowerCase().includes(keyword))
})

/** 安全扫描和内容处理各自独立，未开始处理不表示文件可以下载。 */
const securityLabels = { NOT_SCANNED: '待扫描', SCANNING: '扫描中', CLEAN: '扫描通过', INFECTED: '发现风险', SCAN_FAILED: '扫描失败' }
/** 内容提取进度不用于判断文件是否安全。 */
const processingLabels = { NOT_STARTED: '未开始', PROCESSING: '处理中', COMPLETED: '已完成', FAILED: '处理失败' }

/** 仅在主动选择时定位文件区，不干扰初始加载。 */
const fileRegion = ref<HTMLElement | null>(null)
/** 将焦点带到所选资产的详情入口，避免在窄屏重新查找。 */
async function openFiles(id: string) {
  emit('selectAsset', id)
  await nextTick()
  fileRegion.value?.focus()
}

const title = ref('')
const selectedFile = ref<File | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const selectedAsset = computed(
  () => props.assets.find((asset) => asset.id === props.selectedAssetId) ?? null,
)

watch(() => props.selectedAssetId, () => {
  selectedFile.value = null
  if (fileInput.value) fileInput.value.value = ''
})

/** 校验后提交标题，失败保留原输入供同键重试；成功后的工作空间重载会重建面板。 */
function submitAsset() {
  if (!props.canCreate || props.busy) return
  const value = title.value.trim()
  if (!value) return
  emit('createAsset', value)
}

/** 记录文件选择器当前文件。 */
function onFileChange(event: Event) {
  selectedFile.value = (event.target as HTMLInputElement).files?.[0] ?? null
}

/** 提交当前资产与已选文件，并重置文件选择器。 */
function submitUpload() {
  if (!props.canUpload || props.fileBusy || selectedAsset.value?.status !== 'DRAFT') return
  if (!props.selectedAssetId || !selectedFile.value) return
  emit('uploadAssetFile', props.selectedAssetId, selectedFile.value)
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

/** 根据安全状态决定下载按钮文案。 */
function downloadLabel(status: AssetFile['securityStatus']) {
  if (status === 'CLEAN') return '下载'
  if (status === 'INFECTED' || status === 'SCAN_FAILED') return '不可下载'
  return '待扫描'
}
</script>

<template>
  <section class="page-section">
    <div class="page-heading">
      <div>
        <h1>内容资产</h1>
        <p class="muted">选择资产，查看源文件、版本和审核记录。</p>
      </div>
      <div v-if="props.canCreate" class="inline-form">
        <input v-model="title" placeholder="资产标题" aria-label="资产标题" :disabled="props.busy" @keyup.enter="submitAsset" />
        <button class="primary" type="button" :disabled="props.busy || !title.trim()" @click="submitAsset"><UiIcon name="plus" />新增资产</button>
      </div>
    </div>

    <div v-if="props.assets.length" class="asset-filters">
      <div class="search-field">
        <UiIcon name="search" />
        <input v-model="query" type="search" aria-label="搜索已加载资产" placeholder="搜索已加载资产" />
      </div>
      <select v-model="filter" aria-label="筛选资产状态">
        <option value="">全部状态</option>
        <option>待版本发布</option>
        <option>已有正式版本</option>
        <option>资产已撤回</option>
      </select>
      <span class="muted">显示 {{ filteredAssets.length }} / {{ props.assets.length }} 项</span>
    </div>
    <div class="panel table-panel asset-list" tabindex="0" role="region" aria-label="资产与候选文件，可横向滚动">
      <table>
        <thead>
          <tr><th>标题</th><th>状态</th><th>创建时间</th><th>文件</th></tr>
        </thead>
        <tbody>
          <tr v-for="asset in filteredAssets" :key="asset.id" :class="{ chosen: asset.id === props.selectedAssetId }">
            <td><div class="asset-name"><UiIcon name="file" />{{ asset.title }}<time :datetime="asset.createdAt">{{ new Date(asset.createdAt).toLocaleDateString() }}</time></div></td>
            <td><span class="status-tag" :class="{ danger: asset.status === 'WITHDRAWN', pending: asset.status !== 'WITHDRAWN' && !asset.currentVersionId }">{{ publication(asset) }}</span></td>
            <td>{{ new Date(asset.createdAt).toLocaleString() }}</td>
            <td>
              <button
                class="secondary selection-button"
                :class="{ selected: asset.id === props.selectedAssetId }"
                :aria-pressed="asset.id === props.selectedAssetId"
                type="button"
                :disabled="asset.status === 'WITHDRAWN'"
                @click="openFiles(asset.id)"
              >
                {{ asset.id === props.selectedAssetId ? '当前资产' : '管理文件' }}
              </button>
            </td>
          </tr>
          <tr v-if="props.assets.length === 0">
            <td colspan="4" class="empty">
              <div class="empty-state">
                <UiIcon name="assets" /><strong>暂无资产</strong>
                <span v-if="props.canCreate">在上方填写标题，创建第一份资产。</span>
                <span v-else>团队登记的内容会显示在这里。</span>
              </div>
            </td>
          </tr>
          <tr v-else-if="!filteredAssets.length">
            <td colspan="4" class="empty">
              没有匹配的资产
              <button class="quiet" type="button" @click="query = ''; filter = ''">清除筛选</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <div v-if="props.assets.length" ref="fileRegion" tabindex="-1" class="panel file-panel">
      <p v-if="selectedAsset && !filteredAssets.includes(selectedAsset)" class="notice">正在管理的资产不在当前筛选结果中。</p>
      <div class="file-panel__heading">
        <div>
          <h2>候选文件</h2>
          <p v-if="selectedAsset" class="muted">
            当前资产为「{{ selectedAsset.title }}」。上传后请在下方登记版本，正式版保持不变。
          </p>
          <p v-else class="muted">先在上方列表中选择一个资产。</p>
        </div>
        <div v-if="selectedAsset" class="file-upload">
          <input
            v-if="props.canUpload && selectedAsset.status === 'DRAFT'"
            ref="fileInput"
            class="file-picker"
            type="file"
            aria-label="选择资产文件"
            @change="onFileChange"
          />
          <button
            v-if="props.canUpload && selectedAsset.status === 'DRAFT'"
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

      <div v-if="selectedAsset" class="file-table" tabindex="0" role="region" aria-label="资产与候选文件，可横向滚动">
        <table>
          <thead>
            <tr>
              <th>文件名</th><th>大小</th><th>类型</th><th>生命周期</th><th>安全状态</th><th>处理状态</th><th>关联时间</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="file in props.assetFiles" :key="file.fileId">
              <td>{{ file.originalName }}</td>
              <td>{{ formatBytes(file.sizeBytes) }}</td>
              <td class="mono">{{ file.mimeType }}</td>
              <td>{{ ({ ACTIVE: '可用', ARCHIVED: '已归档', DELETED: '已物理清理' })[file.lifecycleStatus ?? 'ACTIVE'] }}</td>
              <td>
                <span class="status-tag" :class="securityTagClass(file.securityStatus)">
                  {{ securityLabels[file.securityStatus] }}
                </span>
              </td>
              <td><span class="status-tag" :class="{ danger: file.contentProcessingStatus === 'FAILED', neutral: file.contentProcessingStatus === 'NOT_STARTED', pending: file.contentProcessingStatus === 'PROCESSING' }">{{ processingLabels[file.contentProcessingStatus] }}</span></td>
              <td>{{ new Date(file.createdAt).toLocaleString() }}</td>
              <td>
                <button
                  class="secondary"
                  type="button"
                  :disabled="props.fileBusy || file.securityStatus !== 'CLEAN' || (file.lifecycleStatus ?? 'ACTIVE') !== 'ACTIVE'"
                  @click="emit('downloadAssetFile', file)"
                >
                  {{ downloadLabel(file.securityStatus) }}
                </button>
              </td>
            </tr>
            <tr v-if="props.assetFiles.length === 0">
              <td colspan="8" class="empty">该资产尚未上传文件</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="selectedAsset && props.assetFiles.length > 0 && props.assetFilesHasMore" class="file-more">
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
  </section>
</template>

<style scoped>
.page-heading .inline-form { width: min(100%, 365px); flex-wrap: nowrap; }
.page-heading .inline-form button { flex: none; }
.asset-filters, .asset-name { display: flex; gap: 10px; align-items: center; }
.asset-filters { flex-wrap: wrap; margin-bottom: 13px; }
.asset-filters select { width: auto; }
.asset-filters .muted { font-size: 13px; }
.search-field { position: relative; width: min(100%, 300px); }
.search-field .ui-icon { position: absolute; top: 50%; left: 11px; transform: translateY(-50%); color: var(--muted); }
.search-field input { padding-left: 36px; }
.asset-name { font-weight: 550; min-width: 155px; white-space: normal; overflow-wrap: anywhere; }
.asset-name time { display: none; }
.asset-name .ui-icon { color: var(--accent); }
.asset-list { max-height: 390px; }
.asset-list th { position: sticky; top: 0; z-index: 1; }
.asset-list td { padding-block: 10px; }
.asset-list .empty { white-space: normal; }
.asset-list .chosen { background: #f7f7ff; }
.asset-list td:last-child:not(.empty), .asset-list th:last-child { text-align: right; }
.asset-list .selection-button:not(.selected) { border-color: transparent; color: var(--accent); }
.asset-list .selection-button:disabled { color: var(--muted); }
.status-tag.neutral { color: var(--muted); background: var(--soft); }
@media (max-width: 600px) {
  .search-field { width: 100%; }
  .asset-list :is(td, th):nth-child(3) { display: none; }
  .asset-name { display: block; }
  .asset-name time { display: block; color: var(--muted); font-size: 11px; font-weight: 400; }
  .asset-list :is(td, th) { padding-inline: 6px; }
  .asset-name { min-width: 74px; font-size: 13px; }
  .asset-name .ui-icon { display: none; }
  .asset-list .selection-button { padding-inline: 4px; }
}
</style>
