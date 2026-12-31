<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { distributionTime } from './distribution'
import { useScanner } from '../composables/useScanner'
import { formatBytes } from './uploadFiles'
import { errorMessageOf } from '../api/feedback'
import type { WorkspaceMetrics, TaskObservation } from '../types/api'

/** 由审计页按当前工作空间授权挂载。 */
const props = defineProps<{
  /** 当前授权会话。 */
  api: PlatformApi
  /** 限定监控空间。 */
  workspaceId: string
  /** 统一展示任务的空间时间。 */
  timezone?: string
  /** 来自审计详情中主动点击的追踪标识。 */
  initialTrace?: string
}>()
onMounted(() => { if (props.initialTrace) void load(props.initialTrace) })
/** 快照只在主动查询后展示，避免打开审计页就全量聚合。 */
const metrics = ref<WorkspaceMetrics | null>(null)
const { description } = useScanner()
/** 可选的精确请求标识或链路标识。 */
const query = ref('')
/** 已生效的标识独立于草稿输入。 */
const applied = ref('')
/** 同一空间只发送一次在途请求。 */
const busy = ref(false)
/** 查询失败清除旧结果，避免撤权后残留。 */
const error = ref('')
/** 离开或切换空间使旧响应失效。 */
let revision = 0
/** 容量从八成起提示核对，达到上限后单独提示。 */
const warningThreshold = 0.8
/** 超过一分钟未被领取时提示检查调度。 */
const backlogSeconds = 60
/** 当前配额使用比例保留实际超额，不把超额显示为零。 */
const ratio = computed(() => metrics.value ? metrics.value.usedBytes / metrics.value.quotaBytes : 0)
/** 固定中文状态，领取次数包含首次执行。 */
const labels: Record<TaskObservation['status'], string> = {
  PENDING: '待领取', PROCESSING: '执行中', PUBLISHED: '已中继', COMPLETED: '已完成', FAILED: '已失败',
}

/** 退出、切换空间或手动收起均清空敏感元数据。 */
function clear() {
  revision++
  busy.value = false
  metrics.value = null
  error.value = query.value = applied.value = ''
}
watch(() => props.workspaceId, clear, { flush: 'sync' })
onBeforeUnmount(clear)

/** 同步读取一份快照，标识只筛选任务明细。 */
async function load(filter: string) {
  if (busy.value) return
  const current = ++revision
  busy.value = true
  error.value = ''
  try {
    const result = await props.api.workspaceMetrics(props.workspaceId, filter)
    if (revision !== current) return
    metrics.value = result
    applied.value = query.value = filter
  } catch (cause) {
    if (revision !== current) return
    metrics.value = null
    error.value = errorMessageOf(cause)
  } finally {
    if (revision === current) busy.value = false
  }
}
</script>

<template>
  <section class="panel operations" aria-label="任务与容量监控" :aria-busy="busy">
    <div class="plan-summary__heading">
      <h2>任务与容量监控</h2>
      <div class="inline-form">
        <button type="button" class="secondary" :disabled="busy" @click="load(applied)">{{ metrics ? '刷新监控' : '查看监控' }}</button>
        <button v-if="metrics" type="button" class="secondary" @click="clear">收起监控</button>
      </div>
    </div>
    <p v-if="!metrics && !error && !busy" class="muted">查看存储用量、上传异常、近 24 小时的审计结果和后台队列。可按请求或链路 ID 定位任务。</p>
    <p v-if="busy" role="status">正在读取工作空间指标…</p>
    <p v-if="error" role="alert" class="notice">{{ error }}</p>
    <template v-if="metrics">
      <p>{{ description }} 本空间最近扫描结论（含风险）{{ metrics.activity.lastScanAt ? distributionTime(metrics.activity.lastScanAt, timezone || 'UTC') : '暂无记录' }}</p>
      <p class="muted">统计截至 {{ distributionTime(metrics.observedAt, timezone || 'UTC') }}，点击刷新获取最新数据。</p>
      <p>配额已用 {{ (ratio * 100).toFixed(1) }}% · {{ formatBytes(metrics.usedBytes) }} / {{ formatBytes(metrics.quotaBytes) }}（含归档）</p>
      <meter aria-label="工作空间配额使用率" :value="Math.min(1, ratio)" min="0" max="1" :high="warningThreshold" optimum="0" />
      <p v-if="ratio >= warningThreshold" class="notice" role="status">{{ ratio >= 1 ? '配额已用尽' : '配额使用达到八成' }}，请核对保留策略与可用容量。</p>
      <p>上传中 {{ metrics.activity.uploading }} · 历史失败 {{ metrics.activity.uploadFailed }} · 隔离 {{ metrics.activity.quarantined }} · 重试 {{ metrics.activity.uploadRetries }}</p>
      <p>近 24 小时审计 · 成功 {{ metrics.activity.auditSuccess }} · 拒绝 {{ metrics.activity.auditDenied }}</p>
      <div class="queues">
      <div v-for="queue in metrics.queues" :key="queue.kind">
        <h3>{{ queue.kind === 'SCAN' ? '文件安全扫描' : '事件中继' }}</h3>
        <p>待领取 {{ queue.pending }}（含等待重试 {{ queue.retrying }}） · 执行中 {{ queue.processing }} · 完成 {{ queue.completed }} · 失败 {{ queue.failed }}</p>
        <p class="muted">已重试 {{ queue.retries }} 次 · 租约过期 {{ queue.expired }} · 最久就绪等待 {{ queue.oldestReadySeconds }} 秒</p>
        <p v-if="queue.expired || queue.failed || queue.oldestReadySeconds >= backlogSeconds" class="notice" role="status">发现失败、租约过期或积压，请核对任务链路和后台调度。</p>
        <details v-if="queue.kind === 'SCAN' && queue.failed">
          <summary>如何处理扫描失败</summary>
          <p>请先核对下方任务明细并恢复扫描服务。对于已停止重试的失败任务，由有上传权限的成员重新上传同一份原件，随后刷新监控核对结果。发现风险的文件需单独处置。</p>
        </details>
      </div>
      </div>
      <form class="inline-form" @submit.prevent="load(query.trim())">
        <label>请求或链路 ID<input v-model="query" maxlength="128" :disabled="busy" placeholder="留空查看最近任务" /></label>
        <button type="submit" class="secondary" :disabled="busy">查询任务</button>
        <button v-if="applied" type="button" class="secondary" :disabled="busy" @click="load('')">清除筛选</button>
      </form>
      <p class="muted">筛选仅影响任务明细。{{ applied ? '当前标识为 ' + applied : '按创建时间倒序展示。' }}{{ metrics.truncated ? '仅显示最近 20 条，请按标识查询。' : '' }}</p>
      <div class="table-panel" role="region" aria-label="后台任务明细" tabindex="0">
        <table>
          <thead><tr><th>创建时间</th><th>任务</th><th>状态</th><th>已尝试</th><th>最早领取时间</th><th>请求 ID</th><th>链路 ID</th></tr></thead>
          <tbody>
            <tr v-for="task in metrics.tasks" :key="task.kind + task.id">
              <td>{{ distributionTime(task.createdAt, timezone || 'UTC') }}</td>
              <td>{{ task.kind === 'SCAN' ? '安全扫描' : '事件中继' }} · {{ task.id }}</td>
              <td>{{ labels[task.status] }}</td><td>{{ task.attempts }}</td>
              <td>{{ task.availableAt ? distributionTime(task.availableAt, timezone || 'UTC') : '—' }}</td>
              <td>{{ task.requestId || '—' }}</td><td>{{ task.traceId || '—' }}</td>
            </tr>
            <tr v-if="!metrics.tasks.length"><td colspan="7">没有匹配的后台任务</td></tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<style scoped>
.operations { min-width: 0; overflow-wrap: anywhere; }
.operations meter { width: 100%; }
.operations h3 { margin: 1rem 0 .4rem; }
.operations p { margin: .5rem 0; }
.operations .table-panel { max-width: 100%; overflow-x: auto; }
.operations td { white-space: normal; min-width: 110px; }
.operations td:is(:nth-child(2),:nth-child(6),:nth-child(7)) { min-width: 180px; }
.queues { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,315px),1fr)); gap: 14px; margin-block: 20px; }
.queues > div { padding: 14px; background: var(--soft); border-radius: 8px; font-size: 13px; }
.queues h3 { margin: 0; }
.operations form { align-items: end; flex-wrap: wrap; }
.operations form label { flex: 1 1 220px; }
.operations .muted { font-size: 13px; }
.operations meter { height: 16px; }
</style>
