<script setup lang="ts">
import { computed, ref, watch } from 'vue'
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
        <p class="muted">维护资产并为每个资产上传可追溯的源文件。</p>
      </div>
      <div v-if="props.canCreate" class="inline-form">
        <input v-model="title" placeholder="资产标题" aria-label="资产标题" :disabled="props.busy" @keyup.enter="submitAsset" />
        <button class="primary" type="button" :disabled="props.busy" @click="submitAsset">新增资产</button>
      </div>
    </div>

    <div class="panel table-panel" tabindex="0" role="region" aria-label="资产与候选文件，可横向滚动">
      <table>
        <thead>
          <tr><th>标题</th><th>状态</th><th>创建时间</th><th>文件</th></tr>
        </thead>
        <tbody>
          <tr v-for="asset in props.assets" :key="asset.id">
            <td>{{ asset.title }}</td>
            <td><span class="status-tag">{{ asset.status === 'WITHDRAWN' ? '资产已撤回' : asset.currentVersionId ? '已有正式版本' : '待版本发布' }}</span></td>
            <td>{{ new Date(asset.createdAt).toLocaleString() }}</td>
            <td>
              <button
                class="secondary selection-button"
                :class="{ selected: asset.id === props.selectedAssetId }"
                :aria-pressed="asset.id === props.selectedAssetId"
                type="button"
                :disabled="asset.status === 'WITHDRAWN'"
                @click="emit('selectAsset', asset.id)"
              >
                {{ asset.id === props.selectedAssetId ? '当前资产' : '管理文件' }}
              </button>
            </td>
          </tr>
          <tr v-if="props.assets.length === 0">
            <td colspan="4" class="empty">暂无资产</td>
          </tr>
        </tbody>
      </table>
    </div>

    <div class="panel file-panel">
      <div class="file-panel__heading">
        <div>
          <h2>候选文件</h2>
          <p v-if="selectedAsset" class="muted">
            当前资产：{{ selectedAsset.title }}。上传后在下方登记版本；新候选文件不会修改正式版。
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
                  {{ file.securityStatus }}
                </span>
              </td>
              <td><span class="status-tag">{{ file.contentProcessingStatus }}</span></td>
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
