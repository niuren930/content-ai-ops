<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { BusinessExport, WorkspacePermission } from '../types/api'
import { saveBlob } from '../api/download'
import { errorMessageOf } from '../api/feedback'
import { distributionTime, matchesText } from './distribution'
import { formatBytes } from './uploadFiles'
import RequestFeedback from './RequestFeedback.vue'
import UiPager from './UiPager.vue'

const props = defineProps<{
  /** 已登录会话的接口。 */
  api: PlatformApi
  /** 数据和操作仅限当前工作空间。 */
  workspaceId: string
  /** 按工作空间时区显示时间。 */
  timezone: string
  /** 仅展示已授权的功能，写入仍由服务端校验。 */
  permissions: WorkspacePermission[]
}>()
const busy = defineModel<boolean>('busy', { required: true })
const result = ref<BusinessExport>()
const error = ref('')
const query = ref('')
const page = ref(0)
const size = 10
/** 只展示服务端返回的计数，缺失字段不补零。 */
const labels: Record<string, string> = {
  members: '空间成员', assets: '内容资产', assetVersions: '资产版本', contentFiles: '内容文件',
  plans: '内容计划', releases: '发布清单', claims: '领取记录', feedbacks: '使用反馈', auditEvents: '审计事件',
}
const files = computed(() => result.value?.fileManifest.filter(file => matchesText(query.value, file.originalName, file.fileId, file.sha256)) ?? [])
const visible = computed(() => files.value.slice(page.value * size, (page.value + 1) * size))
let live = true
onBeforeUnmount(() => { live = false })

/** 切空间、离开页面或失去权限后丢弃迟到的文件和摘要。 */
function current(id: string) {
  return live && props.workspaceId === id && props.permissions.includes('EXPORT_DATA')
}

/** 明细单独鉴权下载，不从可见摘要推断。 */
async function request(details: boolean) {
  const id = props.workspaceId
  if (busy.value || !current(id)) return
  busy.value = true
  error.value = ''
  try {
    if (details) {
      const blob = await props.api.downloadBusinessDetails(id)
      if (current(id)) saveBlob(blob, 'business-' + id + '.json')
    } else {
      result.value = undefined
      const data = await props.api.businessExport(id)
      if (!current(id) || data.workspaceId !== id) return
      result.value = data
      query.value = ''
      page.value = 0
    }
  } catch (cause) {
    if (current(id)) {
      result.value = undefined
      error.value = errorMessageOf(cause)
    }
  } finally {
    if (live) busy.value = false
  }
}

/** 限定本次已授权的摘要和所属空间。 */
function downloadSummary() {
  if (!result.value || !current(result.value.workspaceId)) return
  const blob = new Blob([JSON.stringify(result.value, null, 2)], { type: 'application/json;charset=utf-8' })
  saveBlob(blob, 'content-ai-ops-export-' + props.workspaceId + '.json')
}
</script>

<template>
  <section class="form-stack">
    <RequestFeedback :error="error" />
    <div class="panel form-stack">
      <h2>工作空间数据</h2>
      <p class="muted">按当前权限导出整个空间的业务记录，不受反馈筛选条件影响。明细包含有效文件摘要，不含正文、内部存储路径或登录凭证。</p>
      <div class="actions">
        <button class="primary" :disabled="busy" @click="request(false)">生成导出摘要</button>
        <button class="secondary" :disabled="busy" @click="request(true)">下载业务明细 JSON</button>
        <span v-if="busy" role="status">正在请求数据…</span>
      </div>
    </div>
    <template v-if="result">
      <section class="panel form-stack">
        <div class="fb-row">
          <div><h2>业务数量摘要</h2><span class="muted">{{ distributionTime(result.generatedAt, timezone) }} · {{ timezone }}</span></div>
          <button class="secondary" :disabled="busy" @click="downloadSummary">下载 JSON 摘要</button>
        </div>
        <dl class="counts">
          <div v-for="(value, key) in result.counts" :key="key">
            <dt>{{ labels[key] || key }}<small v-if="labels[key]">{{ key }}</small></dt><dd>{{ value }}</dd>
          </div>
        </dl>
        <p v-if="!Object.keys(result.counts).length" class="muted">当前权限下没有可见的统计项。</p>
      </section>
      <section v-if="permissions.includes('FILE_READ')" class="panel">
        <div class="fb-row">
          <h2>文件清单 · {{ files.length }}</h2>
          <input v-model="query" type="search" aria-label="搜索文件清单" placeholder="搜索文件名、ID 或 SHA-256" @input="page = 0" />
        </div>
        <p v-if="!result.fileManifestComplete" class="notice">摘要最多展示 1000 项。请下载业务明细查看全部可见的有效文件。</p>
        <div v-for="file in visible" :key="file.fileId" class="file">
          <strong>{{ file.originalName }}</strong> · {{ formatBytes(file.sizeBytes) }} · {{ file.securityStatus }}
          <p class="mono">{{ file.fileId }}<br />SHA-256&emsp;{{ file.sha256 }}</p>
        </div>
        <p v-if="!files.length" class="empty">暂无匹配文件</p>
        <UiPager v-if="files.length > size" v-model="page" :count="visible.length" :size="size" :has-more="(page + 1) * size < files.length" />
      </section>
    </template>
  </section>
</template>

<style scoped>
.actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.counts { display: grid; margin: 0; grid-template-columns: repeat(auto-fit,minmax(min(100%,210px),1fr)); column-gap: 32px; }
.counts div, .file { border-top: 1px solid var(--line); padding: 14px 0; }
.counts div { display: flex; align-items: center; justify-content: space-between; }
.counts small { display: block; color: var(--muted); }
dd { font-size: 21px; margin: 0; font-weight: 600; }
.file { margin-top: 12px; }
input { max-width: 290px; }
</style>
