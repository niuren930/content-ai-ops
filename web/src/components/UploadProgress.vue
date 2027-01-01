<script setup lang="ts">
import { computed } from 'vue'
import type { UploadJob } from '../types/api'
import { formatBytes, type LocalUpload } from './uploadFiles'
import AssetShare from './AssetShare.vue'
import LocalFilePreview from './LocalFilePreview.vue'

const props = defineProps<{
  /** 当前批次文件按选择顺序展示。 */
  rows: LocalUpload[]
  /** 最近的服务端结果用于细分预检和确认状态。 */
  jobs: UploadJob[]
  /** 仅快速上传且当前成员能读资产时传入。 */
  workspaceId?: string
  /** 暂停只阻止传输下一项。 */
  paused: boolean
  /** 暂停待传或存在其他写入时不允许重试。 */
  busy: boolean
}>()
const emit = defineEmits<{
  /** 控制剩余文件。 */
  (event: 'toggle'): void
  (event: 'openAsset', id: string): void
  /** 保留已收分片并暂停队列。 */
  (event: 'pause', row: LocalUpload): void
  /** 只取消选中行。 */
  (event: 'cancel', row: LocalUpload): void
  /** 查询并恢复传输异常的单项。 */
  (event: 'retry', row: LocalUpload): void
  /** 仅清除本地已结束的传输明细。 */
  (event: 'dismiss'): void
}>()
const byId = computed(() => new Map(props.jobs.map(job => [job.id, job])))
/** 仅接受服务端已确认登记的资产链接。 */
function resultId(row: LocalUpload) {
  const job = byId.value.get(row.jobId)
  return job?.status === 'IMPORTED' && row.state === 'COMPLETED' ? job.resultAssetId || '' : ''
}
const active = computed(() => props.rows.some(row => row.state === 'UPLOADING'))
const waiting = computed(() => props.rows.some(row => row.state === 'QUEUED'))
const settled = computed(() => props.rows.filter(row => !['UPLOADING', 'QUEUED'].includes(row.state)).length)

/** 无总长度时保持不确定进度，成功回执可补上浏览器未触发的最后一次进度事件。 */
function percent(row: LocalUpload) {
  if (row.state === 'COMPLETED') return 100
  if (!row.total) return undefined
  return Math.min(100, Math.floor(row.loaded / row.total * 100))
}

/** 传输结束后继续显示服务器阶段，预检未结束时不提前宣告成功。 */
function label(row: LocalUpload) {
  const job = byId.value.get(row.jobId)
  if (row.registering) return '正在新建草稿'
  if (row.state === 'QUEUED') return row.partStage === 'SENDING' ? '已暂停' : '排队中'
  if (row.state === 'CANCELLED' || job?.status === 'CANCELLED') return '已取消'
  if (job?.status === 'QUARANTINED') return '已隔离'
  if (row.state === 'FAILED') return row.interrupted ? '传输异常' : '预检失败'
  if (row.state === 'COMPLETED') return job?.status === 'IMPORTED' ? (job.resultAssetId ? '已保存到内容库' : '已确认登记') : '预检通过'
  if (row.partStage === 'HASHING') return '正在核对原文件'
  if (row.partStage === 'MERGING') return '正在合并与预检'
  if (job?.status === 'CHECKING' || job?.status === 'UPLOADED' || percent(row) === 100) return '等待预检结果'
  return row.jobId || row.loaded ? '传输中' : '准备中'
}
</script>

<template>
  <section class="transfer" aria-label="本次传输进度">
    <header>
      <h2>本次传输进度</h2>
      <span role="status">已处理 {{ settled }} / {{ rows.length }}</span>
      <button v-if="waiting" type="button" class="quiet" :disabled="paused && busy && !active" @click="emit('toggle')">{{ paused ? '继续队列' : '暂停队列' }}</button>
      <button v-else-if="!active" type="button" class="quiet" :disabled="busy" @click="emit('dismiss')">清除本次明细</button>
    </header>
    <p v-if="rows.some(row => row.partStage === 'SENDING' && row.state !== 'CANCELLED')" class="muted">暂停后可继续队列。刷新后，请在上传记录中重选原文件。连续 30 分钟未收到新分片，任务将超时。</p>
    <p v-else-if="active || waiting" class="muted">{{ paused ? '队列已暂停，当前文件结束后不再开始下一项。' : '文件依次传输，达到 100% 后仍需等待服务端预检。' }}</p>
    <table>
      <tbody>
        <tr v-for="(row, index) in rows" :key="row.prepareKey">
          <td>
            <strong>{{ row.file.name }}</strong>
            <small>{{ formatBytes(row.file.size) }}</small>
          </td>
          <td>
            <div class="measure" :class="{ failed: row.state === 'FAILED' }">
              <span>{{ label(row) }}</span>
              <span v-if="percent(row) !== undefined">{{ percent(row) }}%</span>
              <span v-else-if="row.loaded">{{ formatBytes(row.loaded) }}</span>
            </div>
            <progress v-if="row.state === 'UPLOADING' || row.state === 'COMPLETED'"
              :value="percent(row)" max="100" :aria-label="row.file.name + ' 上传进度'" />
            <small v-if="row.partStage === 'SENDING' && row.state !== 'CANCELLED'">已保存 {{ formatBytes(row.received ?? 0) }}</small>
            <small v-if="row.error" class="failed">{{ row.error }}</small>
          </td>
          <td>
            <button v-if="row.state === 'UPLOADING' && row.partStage === 'SENDING'" type="button" class="secondary" @click="emit('pause', row)">暂停上传</button>
            <button v-if="row.state === 'QUEUED' || row.state === 'UPLOADING'" type="button" class="quiet" :aria-label="'取消该文件，第 ' + (index + 1) + ' 项 ' + row.file.name" @click="emit('cancel', row)">取消该文件</button>
            <button v-if="row.state === 'FAILED' && row.interrupted" type="button" class="secondary" :disabled="busy || waiting" :aria-label="'核对并重试，第 ' + (index + 1) + ' 项 ' + row.file.name" @click="emit('retry', row)">核对并重试</button>
            <template v-if="workspaceId && resultId(row)">
              <button type="button" class="quiet" :disabled="busy || waiting" :aria-label="'查看内容，第 ' + (index + 1) + ' 项 ' + row.file.name" @click="emit('openAsset', resultId(row))">查看内容</button>
              <AssetShare :workspace-id="workspaceId" :asset-id="resultId(row)" :title="row.file.name" />
            </template>
            <LocalFilePreview v-else-if="row.state !== 'UPLOADING' && row.state !== 'QUEUED'" :file="row.file" />
          </td>
        </tr>
      </tbody>
    </table>
  </section>
</template>

<style scoped>
.transfer { margin: 20px 0; }
header, .measure { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
header span, p, small, .measure { font-size: 13px; color: var(--muted); }
header button { margin-left: auto; }
table { table-layout: fixed; }
td { white-space: normal; overflow-wrap: anywhere; padding: 12px 5px; }
td:first-child { width: 33%; }
td:last-child { width: 196px; text-align: right; }
td:last-child .secondary { margin-right: 10px; }
small { display: block; margin-top: 3px; }
.measure { justify-content: space-between; font-variant-numeric: tabular-nums; }
.failed { color: #ac3328; }
progress { display: block; height: 7px; width: 100%; margin-top: 4px; }
@media (max-width: 760px) {
  table, tbody { display: block; }
  tr { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 4px 12px; border-bottom: 1px solid var(--line); padding: 10px 0; }
  td, td:first-child, td:last-child { width: auto; padding: 0; border: 0; }
  td:nth-child(2) { grid-row: 2; grid-column: 1 / -1; }
  td:last-child { display: grid; justify-items: end; }
  td:last-child .secondary { margin-right: 0; }
}
@media (max-width: 400px) {
  tr { grid-template-columns: minmax(0, 1fr); }
  td:last-child { display: flex; flex-wrap: wrap; gap: 6px; }
}
</style>
