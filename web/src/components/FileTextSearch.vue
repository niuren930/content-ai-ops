<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { AssetFile, FileTextSearch } from '../types/api'
import { errorMessageOf } from '../api/feedback'
import AssetViewer from './AssetViewer.vue'
import UiPager from './UiPager.vue'
import UiIcon from './UiIcon.vue'
import { formatBytes } from './uploadFiles'

/** 独立的正文入口只在当前授权的工作空间内搜索，切换目录不改变上传目标。 */
const props = defineProps<{
  /** 当前登录会话。 */
  api: PlatformApi
  /** 已核实有效成员的空间。 */
  workspaceId: string
  /** 切换到内容详情时释放旧片段，返回时再获取。 */
  active: boolean
  /** 已有原件操作时不重复下载。 */
  fileBusy: boolean
  /** 从内容库带入尚未提交的检索词。 */
  initialQuery: string
}>()
/** 原件和详情沿用已经授权的业务入口。 */
const emit = defineEmits<{ detail: [assetId: string]; download: [file: AssetFile] }>()
/** 低分页面额外提示逐字核对，不用于判断能否发布或作为审核证据。 */
const reviewThreshold = 80
/** 只保存本次打开期间的输入，不写入历史、URL 或常用筛选。 */
const input = ref(props.initialQuery)
/** 输入和实际提交的关键词分开，编辑时不提前发送。 */
const submitted = ref('')
/** 明确按当前可读正式版缩小检索和处理进度范围。 */
const currentOnly = ref(false)
/** 每页最多请求的附件关联数量。 */
const size = 10
/** 与后端 Unicode 码点上限一致。 */
const limit = 128
/** 当前输入是否可提交。 */
const length = computed(() => [...input.value.trim()].length)
/** 首次进入聚焦输入，翻页聚焦结果。 */
const field = ref<HTMLInputElement>()
/** 结果区域焦点。 */
const results = ref<HTMLElement>()
/** 可见附件及派生文本状态。 */
const data = ref<FileTextSearch>()
/** 当前请求是否正在处理。 */
const loading = ref(false)
/** 区分空结果、索引等待和权限读取失败。 */
const error = ref('')
/** 阅读器只包含当前页命中的附件。 */
const viewer = ref<InstanceType<typeof AssetViewer>>()
/** 复核响应归属与可预览状态，避免显示异常跨空间片段。 */
const hits = computed(() => data.value?.hits.items.filter(item => item.file.workspaceId === props.workspaceId
  && item.file.securityStatus === 'CLEAN' && item.file.lifecycleStatus === 'ACTIVE') ?? [])
/** 一份附件可能关联多个资产，保持独立配对。 */
const files = computed(() => hits.value.map(row => row.file))
/** 新上传的附件放入后台队列后，最多自动复核六次，每次间隔五秒。 */
const pollingMs = 5000
/** 限制无人操作时的后台请求次数。 */
const maxPolls = 6
/** 只在尚无命中且有附件待处理时自动重查。 */
let timer: ReturnType<typeof setTimeout> | undefined
/** 等待状态与确定没有结果区分。 */
const waiting = ref(false)
/** 同一时间只有最近的搜索请求可以渲染。 */
let request: AbortController | undefined
/** 清理缓存和请求，关闭旧阅读器。 */
function clear() {
  clearTimeout(timer)
  waiting.value = false
  request?.abort()
  data.value = undefined
  loading.value = false
  error.value = ''
}
/** 只在主动提交、翻页、返回详情或恢复可见性时刷新。 */
async function search(page = 0, attempt = 0): Promise<void> {
  clear()
  const keyword = input.value.trim()
  if (!props.active || !keyword || length.value > limit) return
  const job = new AbortController()
  request = job
  submitted.value = keyword
  loading.value = true
  try {
    const result = await props.api.searchFileText(props.workspaceId, keyword, page, size, job.signal, currentOnly.value)
    if (job.signal.aborted) return
    if (page && !result.hits.items.length) return search()
    data.value = result
    if (!result.hits.items.length && result.coverage.pending && attempt < maxPolls && !document.hidden) {
      waiting.value = true
      timer = setTimeout(() => { if (!job.signal.aborted && !document.hidden) void search(0, attempt + 1) }, pollingMs)
    }
    if (page) await nextTick(() => results.value?.focus())
  } catch (cause) {
    if (!job.signal.aborted) error.value = errorMessageOf(cause, '正文检索失败')
  } finally { if (!job.signal.aborted) loading.value = false }
}
/** 从后台恢复或从详情返回时重新检查权限。 */
function visibility() {
  if (document.hidden || !props.active) clear()
  else if (submitted.value) void search()
}
watch(currentOnly, () => { if (submitted.value) void search() })
watch(input, () => { submitted.value = ''; clear() })
watch(() => props.active, visibility)
watch(() => props.workspaceId, () => { input.value = submitted.value = ''; clear() })
onMounted(() => {
  field.value?.focus()
  document.addEventListener('visibilitychange', visibility)
})
onBeforeUnmount(() => { clear(); document.removeEventListener('visibilitychange', visibility) })
</script>

<template>
  <section class="text-search" aria-label="附件正文检索">
    <form role="search" aria-label="检索附件正文" @submit.prevent="search()">
      <input ref="field" v-model="input" type="search" aria-label="正文关键词" autocomplete="off" placeholder="输入文件中记得的一句话" maxlength="256" />
      <button type="submit" class="primary" :disabled="loading || !length || length > limit"><UiIcon name="search" />搜索正文</button>
    </form>
    <label class="current"><input v-model="currentOnly" type="checkbox" />只看当前正式版附件</label>
    <p v-if="length > limit" role="alert">请将关键词缩短到 128 个字符以内。</p>
    <p class="muted">搜索整个工作空间中你能预览的附件，不受当前目录筛选限制。支持 TXT、Markdown、CSV、DOCX、XLSX、PPTX 和带文字层的 PDF。<template v-if="data?.ocrEnabled">已启用图片与无文字层 PDF 的本地文字识别。</template></p>
    <div ref="results" tabindex="-1" :aria-busy="loading" role="region" aria-label="正文检索结果">
      <p v-if="loading" role="status">正在查找正文…</p>
      <div v-else-if="error" class="notice" role="alert">{{ error }} <button type="button" class="quiet" @click="search()">重新检索</button></div>
      <template v-else-if="data">
        <div class="summary">
          <span role="status">本页匹配 {{ hits.length }} 份附件</span>
          <button type="button" class="quiet" @click="search(data.hits.page)"><UiIcon name="refresh" />刷新结果</button>
        </div>
        <p class="muted">可搜索 {{ data.coverage.searchable }} 份，其中部分提取 {{ data.coverage.partial }} 份 · 等待提取 {{ data.coverage.pending }} 份 · 无文字 {{ data.coverage.empty }} 份 · 超限或失败 {{ data.coverage.failed }} 份</p>
        <p v-if="waiting" class="hint" role="status">还有附件正在提取正文，每 5 秒自动检查一次，最多 6 次。</p>
        <p v-else-if="data.coverage.pending" class="hint">部分附件还在等待处理，稍后可手动刷新结果。</p>
        <p v-if="!hits.length && !waiting" class="empty">已提取的正文中暂无匹配。可以尝试更短的片段。{{ data.ocrEnabled ? '图片识别可能有误，扫描 PDF 最多识别前 10 页。' : '本站未启用图片文字识别。' }}</p>
        <article v-for="row in hits" :key="row.file.assetId + '/' + row.file.fileId">
          <div><button class="quiet title" type="button" @click="emit('detail', row.file.assetId)">{{ row.assetTitle }}</button>
            <small><span v-if="row.currentVersion" class="status-tag info">当前正式版 v{{ row.currentVersion }}</span><span v-else>其他可预览附件</span> · {{ row.file.originalName }} · {{ formatBytes(row.file.sizeBytes) }}{{ row.partial ? ' · 部分提取' : '' }}</small>
            <small v-if="row.ocrPage && row.ocrConfidence != null" :class="{ hint: row.ocrConfidence < reviewThreshold }">
              图片识别 · 第 {{ row.ocrPage }} 页 · 页内平均置信度 {{ row.ocrConfidence }}/100 · {{ row.ocrConfidence < reviewThreshold ? '置信度偏低，请逐字核对原件' : '请以原件为准' }}
            </small>
            <p class="snippet">{{ row.before }}<mark>{{ row.matched }}</mark>{{ row.after }}</p>
          </div>
          <button type="button" class="secondary" :aria-label="'预览命中附件 ' + row.file.originalName" @click="viewer?.open(row.file, row.ocrPage)"><UiIcon name="eye" />预览</button>
        </article>
        <UiPager v-if="data.hits.page || data.hits.hasMore" :model-value="data.hits.page" :count="hits.length" :size="size" :has-more="data.hits.hasMore" @update:model-value="search($event)" />
        <p v-if="hits.length" class="muted">每项显示首处命中。文档预览可能只展示开头部分，核对完整信息请查看原件。</p>
      </template>
    </div>
    <AssetViewer v-if="active && files.length" ref="viewer" :api="api" :workspace-id="workspaceId" :files="files" :busy="fileBusy" catalog @detail="emit('detail', $event)" @download="emit('download', $event)" />
  </section>
</template>

<style scoped>
.text-search, [role=region] { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; min-width: 0; overflow-wrap: anywhere; }
form, .summary { display: flex; gap: 8px; justify-content: space-between; align-items: center; }
form input { min-width: 0; flex: 1; }
.current { display: flex; align-items: center; gap: 8px; font-size: 13px; }
.current input { width: auto; }
p, small { margin: 0; }
.muted, small, .hint { font-size: 13px; color: var(--muted); }
.hint { color: #815108; }
article { display: grid; grid-template-columns: minmax(0,1fr) auto; gap: 14px; align-items: center; border-top: 1px solid var(--line); padding: 14px 0; }
.title { font-size: 16px; padding: 0; text-align: left; max-width: 100%; white-space: normal; }
small { display: block; }
.snippet { margin-top: 10px; line-height: 1.8; }
mark { background: #ffeb9d; color: var(--ink); }
@media(max-width: 540px) { article { grid-template-columns: minmax(0,1fr); justify-items: start; } form button { padding-inline: 9px; } }
</style>
