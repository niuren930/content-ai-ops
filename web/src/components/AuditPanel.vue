<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { auditActions } from '../constants/auditActions'
import type { AdminListState, AuditEvent } from '../types/api'
import { localInWorkspace } from '../api/time'
import { matchesText } from './distribution'
import RequestFeedback from './RequestFeedback.vue'
import OperationsPanel from './OperationsPanel.vue'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 审计列表仅接受当前空间的事件。 */
  events: AuditEvent[]
  /** 撤权时立即隐藏事件与监控。 */
  denied: boolean
  /** 复用原有任务观测接口。 */
  api?: PlatformApi
  /** 限定事件和任务查询范围。 */
  workspaceId: string
  /** 事件展示与日期筛选共用的时区。 */
  timezone: string
  /** 上一页读取状态和追加入口。 */
  state?: AdminListState
}>()
const emit = defineEmits<{ refresh: [append: boolean] }>()
const monitoring = ref(false)
const trace = ref('')
const keyword = ref('')
const action = ref('')
const outcome = ref<AuditEvent['outcome'] | ''>('')
const start = ref('')
const end = ref('')
const expanded = ref('')
const rangeError = computed(() => start.value && end.value && start.value > end.value)
const rows = computed(() => props.denied ? [] : props.events.filter(row => row.workspaceId === props.workspaceId)
  .map(row => ({ row, time: localInWorkspace(row.createdAt, props.timezone || 'UTC').replace('T', ' ') })))
const actions = computed(() => [...new Set(rows.value.map(item => item.row.action))].sort())
const matches = computed(() => rows.value.filter(({ row, time }) =>
  (!outcome.value || outcome.value === row.outcome) && (!action.value || action.value === row.action)
  && (!start.value || time.slice(0, 10) >= start.value) && (!end.value || time.slice(0, 10) <= end.value)
  && matchesText(keyword.value, row.action, auditActions[row.action] ?? '', row.actorUserId ?? '', row.subject ?? '',
    row.objectId ?? '', row.objectType ?? '', row.requestId ?? '', row.traceId ?? '', row.id)))
const restricted = computed(() => rows.value.filter(item => item.row.outcome === 'DENIED').length)
const filtered = computed(() => keyword.value || outcome.value || action.value || start.value || end.value)
watch([keyword, action, outcome, start, end], () => { expanded.value = '' })

/** 清除条件不触发审计写入。 */
function clear() {
  keyword.value = action.value = outcome.value = start.value = end.value = expanded.value = ''
}

/** 仅在主动点击时按同一链路查后台任务，返回列表保留查询条件。 */
function monitor(id = '') {
  trace.value = id
  monitoring.value = true
}
watch(() => [props.workspaceId, props.denied], () => {
  clear()
  monitoring.value = false
  trace.value = ''
})
</script>

<template>
  <section class="page-section audit-view" :aria-busy="!!state?.loading">
    <div class="page-heading">
      <div><h1>审计记录</h1><p class="muted">核对操作结果与链路 · {{ timezone }}</p></div>
      <button v-if="!denied && !monitoring" class="secondary" :disabled="state?.loading" @click="expanded = ''; emit('refresh', false)"><UiIcon name="refresh" />刷新记录</button>
    </div>
    <p v-if="denied" class="notice">当前角色无权查看审计记录</p>
    <template v-else>
      <nav class="subnav-tabs" aria-label="审计管理">
        <button :class="{ active: !monitoring }" :aria-pressed="!monitoring" @click="monitoring = false">操作日志</button>
        <button v-if="api" :class="{ active: monitoring }" :aria-pressed="monitoring" @click="monitor()">任务与容量</button>
      </nav>
      <OperationsPanel v-if="api && monitoring" v-bind="{ api, workspaceId, timezone }" :initial-trace="trace" />
      <div v-else class="form-stack">
        <div class="filters">
          <input v-model="keyword" type="search" aria-label="搜索审计" placeholder="搜索操作人、动作、对象或追踪 ID" />
          <select v-model="action" aria-label="筛选动作">
            <option value="">全部动作</option>
            <option v-for="code in actions" :key="code" :value="code">{{ auditActions[code] || code }}</option>
          </select>
          <select v-model="outcome" aria-label="筛选结果">
            <option value="">全部结果</option><option value="SUCCESS">成功</option><option value="DENIED">拒绝</option>
          </select>
        </div>
        <div class="tools">
          <div class="dates"><input v-model="start" type="date" aria-label="开始日期" /><span>至</span><input v-model="end" type="date" aria-label="结束日期" /></div>
          <button v-if="filtered" class="quiet" @click="clear">清空筛选</button>
          <span class="muted">已加载 {{ rows.length }} 条 · 匹配 {{ matches.length }} 条</span>
          <button class="denied" :aria-pressed="outcome === 'DENIED'" @click="outcome = outcome === 'DENIED' ? '' : 'DENIED'">拒绝 {{ restricted }}</button>
        </div>
        <RequestFeedback :error="state?.error" :pending="state?.loading" reload-label="重新读取记录" @reload="emit('refresh', false)" />
        <p v-if="rangeError" class="notice" role="alert">开始日期不能晚于结束日期。</p>
        <div v-else-if="matches.length" class="panel table-panel">
          <table aria-label="审计事件">
            <thead><tr><th>操作时间</th><th>动作</th><th>操作人</th><th>对象类型</th><th>结果</th><th>详情</th></tr></thead>
            <tbody>
              <template v-for="{ row, time } in matches" :key="row.id">
                <tr class="event" :class="{ selected: expanded === row.id }">
                  <td><time>{{ time }}</time></td>
                  <td><strong>{{ auditActions[row.action] ?? row.action }}</strong><small v-if="auditActions[row.action]">{{ row.action }}</small></td>
                  <td>{{ row.subject || row.actorUserId || '—' }}</td>
                  <td>{{ row.objectType || '—' }}</td>
                  <td><span class="status-tag" :class="{ danger: row.outcome === 'DENIED' }">{{ row.outcome === 'DENIED' ? '拒绝' : '成功' }}</span></td>
                  <td><button class="quiet" :aria-expanded="expanded === row.id" @click="expanded = expanded === row.id ? '' : row.id">{{ expanded === row.id ? '收起' : '查看' }}</button></td>
                </tr>
                <tr v-if="expanded === row.id" class="detail">
                  <td colspan="6">
                    <dl>
                      <dt>事件 ID</dt><dd>{{ row.id }}</dd>
                      <dt>操作人</dt><dd>{{ row.subject || '—' }}</dd>
                      <dt>操作人 ID</dt><dd>{{ row.actorUserId || '—' }}</dd>
                      <dt>对象类型</dt><dd>{{ row.objectType || '—' }}</dd>
                      <dt>对象 ID</dt><dd>{{ row.objectId || '—' }}</dd>
                      <dt>请求 ID</dt><dd>{{ row.requestId || '—' }}</dd>
                      <dt>链路 ID</dt><dd>{{ row.traceId || '—' }}</dd>
                    </dl>
                    <button v-if="api && (row.traceId || row.requestId)" class="quiet" @click="monitor(row.traceId || row.requestId || '')">查询关联任务 <UiIcon name="arrow" /></button>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>
        <div v-else-if="!state?.error && !state?.loading" class="panel empty-state"><strong>{{ filtered ? '已加载的记录中没有匹配项' : '暂无审计记录' }}</strong></div>
        <p v-if="state?.loading" role="status" class="muted">正在读取审计记录…</p>
        <div v-if="state?.more" class="more">
          <span class="muted">筛选仅覆盖已加载记录</span>
          <button class="secondary" :disabled="state.loading" @click="emit('refresh', true)">加载更早记录</button>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.audit-view { overflow-wrap: anywhere; }
.form-stack { grid-template-columns: minmax(0,1fr); gap: 12px; }
.filters, .tools, .dates, .more { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.filters input { flex: 3 1 295px; }
.filters select { flex: 1 1 140px; }
.dates { gap: 6px; font-size: 13px; color: var(--muted); }
.dates input { flex: 1; width: 148px; padding: 7px; font-size: 13px; }
.muted, table { font-size: 13px; }
.tools .muted { margin-left: auto; }
.denied { color: #a3321f; padding: 6px 10px; border: 1px solid #f0d8d4; background: white; border-radius: 7px; font-size: 13px; }
.denied[aria-pressed=true] { background: #fdeceb; border-color: #c56152; }
table { table-layout: fixed; }
th:first-child { width: 174px; }
th:nth-child(2) { width: 26%; }
th:nth-last-child(2) { width: 82px; }
th:last-child { width: 74px; }
td { white-space: normal; padding-block: 12px; }
.event td:nth-child(3), .event td:nth-child(4) { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
small { display: block; color: var(--muted); margin-top: 3px; font-size: 11px; }
.selected, .detail { background: #f8f8fd; }
dl { display: grid; grid-template-columns: 82px minmax(0,1fr); gap: 7px; margin: 4px 0; }
dt { color: var(--muted); }
dd { margin: 0; user-select: all; }
.more { justify-content: center; padding-top: 8px; }
@media(max-width:1060px) {
  table, tbody, .detail, .detail td { display: block; }
  thead { position: absolute; width: 1px; height: 1px; clip-path: inset(50%); overflow: hidden; }
  .event { display: grid; grid-template-columns: minmax(0,1fr) auto; padding: 14px; gap: 6px; border-bottom: 1px solid var(--line); align-items: center; }
  .event td { padding: 0; border: 0; }
  td:first-child { grid-area: 2/1; color: var(--muted); }
  td:nth-child(5) { grid-area: 1/2; }
  td:nth-child(6) { grid-area: 2/2/4/3; }
  td:nth-child(3), td:nth-child(4) { grid-column: 1; }
  td:nth-child(3)::before { content: "操作人 · "; }
  td:nth-child(4)::before { content: "对象 · "; }
}
@media(max-width:600px) {
  .dates { width: 100%; flex-wrap: nowrap; }
  .dates input { width: 0; padding: 6px 3px; }
}
</style>
