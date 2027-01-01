<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { FeedbackDetail, FeedbackSummary, FeedbackStatus, FeedbackView, WorkspacePermission } from '../types/api'
import { errorMessageOf } from '../api/feedback'
import { distributionTime, matchesText } from './distribution'
import { datedFeedback, feedbackStatuses, inScope, pending, type FeedbackScope } from './feedbackReport'
import BusinessExportPanel from './BusinessExportPanel.vue'
import FeedbackCreate from './FeedbackCreate.vue'
import FeedbackDetailPanel from './FeedbackDetailPanel.vue'
import FeedbackReport from './FeedbackReport.vue'
import RequestFeedback from './RequestFeedback.vue'
import UiIcon from './UiIcon.vue'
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
  /** 用于识别本人领取记录。 */
  userId?: string
  /** 由消息中心定位原始反馈，读取时继续校验当前授权。 */
  initialFeedbackId?: string
  /** 从问答带入已选登记周期，重新读取相同范围。 */
  initialReportPeriod?: number
}>()
const canRead = computed(() => props.permissions.includes('FEEDBACK_READ'))
const canExport = computed(() => props.permissions.includes('EXPORT_DATA'))
const canCreate = computed(() => props.permissions.includes('FEEDBACK_CREATE'))
/** 导出独立鉴权，不依赖反馈读取权限。 */
const tab = ref<'queue' | 'report' | 'export'>('queue')
const creating = ref(false)
const rows = ref<FeedbackView[]>([])
const detail = ref<FeedbackDetail>()
/** 首次定位不依赖该反馈是否在最近一页。 */
let requestedFeedback = props.initialFeedbackId
const selected = ref('')
const loading = ref(false)
const reading = ref(false)
const busy = ref(false)
const error = ref('')
const detailError = ref('')
const notice = ref('')
/** 报表独立读取，不能由当前页推算。 */
const report = ref<FeedbackSummary>()
const chart = ref<InstanceType<typeof FeedbackReport>>()
const queueHeading = ref<HTMLElement>()
/** 只在用户通过「返回报表」返回时恢复，不影响主动切换标签。 */
let chartPoint = ''
let restorePoint = ''
const period = ref(props.initialReportPeriod ?? 30)
const source = ref<FeedbackScope['source']>('')
const scope = ref<FeedbackScope>()
const status = ref<FeedbackStatus | 'pending' | ''>('')
const keyword = ref('')
/** 服务端按当前筛选条件分页，只保留正在查看的记录。 */
const page = ref(0)
const size = 12
const hasMore = ref(false)
const filtering = computed(() => Boolean(scope.value || status.value || keyword.value.trim()))
watch([scope, status, keyword], () => { page.value = 0 }, { flush: 'sync' })
const context = computed(() => [props.workspaceId, props.userId, props.timezone, ...props.permissions].join('/'))
let listSequence = 0
let detailSequence = 0
onBeforeUnmount(() => { listSequence++; detailSequence++ })

/** 重复点击已选反馈时保留未提交的说明，失败时允许重读。 */
function choose(id: string) {
  notice.value = ''
  if (id !== selected.value || detailError.value) void select(id)
}

/** 切换反馈时先清空旧表单，晚到的详情不能覆盖新选择。 */
async function select(id: string) {
  const request = ++detailSequence
  selected.value = id
  detail.value = undefined
  detailError.value = ''
  reading.value = !!id
  if (!id) return
  try {
    const result = await props.api.getFeedback(props.workspaceId, id)
    if (request !== detailSequence || !canRead.value) return
    if (result.feedback.workspaceId !== props.workspaceId || result.feedback.id !== id) throw new Error('反馈与当前选择不匹配，请刷新。')
    detail.value = result
    const index = rows.value.findIndex(row => row.id === id)
    if (index >= 0 && rows.value[index]?.lockVersion !== result.feedback.lockVersion) rows.value[index] = result.feedback
  } catch (cause) {
    if (request === detailSequence) detailError.value = errorMessageOf(cause)
  } finally {
    if (request === detailSequence) reading.value = false
  }
}

/** 每次只查询当前标签，撤权、切换空间和再次筛选都会使旧结果失效。 */
async function refresh() {
  if (!canRead.value || busy.value || tab.value === 'export') return
  const request = ++listSequence
  const workspace = props.workspaceId
  const current = () => request === listSequence && canRead.value && workspace === props.workspaceId
  loading.value = true
  error.value = notice.value = ''
  detailSequence++
  reading.value = false
  detail.value = undefined
  detailError.value = ''
  rows.value = []
  hasMore.value = false
  const point = restorePoint
  restorePoint = ''
  if (tab.value !== 'report') report.value = undefined
  try {
    if (tab.value === 'report') {
      const data = await props.api.feedbackReport(workspace, period.value, source.value)
      if (current()) {
        report.value = data
        // 刷新期间用户已转到别处时保留新的焦点。
        if (point) void nextTick(() => {
          if (current() && document.activeElement === document.body) chart.value?.restore(point)
        })
      }
      return
    }
    const pending = status.value === 'pending'
    const data = await props.api.listFeedback(workspace, status.value === 'pending' ? '' : status.value,
      page.value, size, { ...scope.value, keyword: keyword.value.trim(), pending })
    if (!current()) return
    rows.value = data.items.filter(row => row.workspaceId === workspace)
    hasMore.value = data.hasMore
    if (!data.items.length && page.value > 0) page.value = 0
  } catch (cause) {
    if (current()) {
      report.value = undefined
      error.value = errorMessageOf(cause)
    }
  } finally {
    if (current()) loading.value = false
  }
}

/** 从图表进入时将状态放进可编辑的筛选框，其余范围用可清除的标签显示。 */
function inspect(filter: FeedbackScope, point: string) {
  chartPoint = point
  const { status: group, ...range } = filter
  scope.value = range
  status.value = group ?? ''
  keyword.value = ''
  tab.value = 'queue'
  void nextTick(() => queueHeading.value?.focus())
}

/** 重新鉴权读完报表再定位原分组。 */
function returnToReport() {
  restorePoint = chartPoint
  tab.value = 'report'
}

/** 翻页后焦点离开即将暂时禁用的分页按钮，定位到队列标题。 */
function changePage(value: number) {
  page.value = value
  queueHeading.value?.focus()
}

/** 同时清掉图表来源与队列条件。 */
function clearFilters() {
  scope.value = undefined
  chartPoint = restorePoint = ''
  keyword.value = status.value = ''
}

/** 同页写入直接采用已确认的结果，跨页或不再匹配时按新条件重读首页。 */
function saved(value: FeedbackDetail) {
  const row = value.feedback
  if (row.workspaceId !== props.workspaceId || !canRead.value) return
  notice.value = creating.value ? '反馈已登记并绑定具体版本' : '反馈状态和历史已更新'
  creating.value = false
  error.value = detailError.value = ''
  detailSequence++
  reading.value = false
  page.value = 0
  const item = datedFeedback([row], props.timezone)[0]!
  if ((scope.value && !inScope(item, scope.value))
    || (status.value && (status.value === 'pending' ? !pending(row.status) : status.value !== row.status))
    || !matchesText(keyword.value, row.scenario, row.content, row.assetId, row.assetVersionId, row.releaseId ?? '', row.claimId ?? '')) {
    clearFilters()
  }
  const updated = [row, ...rows.value.filter(item => item.id !== row.id)]
  hasMore.value ||= updated.length > size
  rows.value = updated.slice(0, size)
  selected.value = row.id
  detail.value = value
}

watch(context, (_, previous) => {
  listSequence++
  detailSequence++
  creating.value = busy.value = loading.value = reading.value = false
  error.value = detailError.value = notice.value = selected.value = ''
  detail.value = undefined
  rows.value = []
  clearFilters()
  source.value = ''
  page.value = 0
  tab.value = !canRead.value ? 'export' : previous === undefined && props.initialReportPeriod != null ? 'report' : 'queue'
  report.value = undefined
}, { immediate: true })

/** 同一轮条件变更只发一次查询，例如从场景图切回第一页。 */
watch([context, tab, page, status, scope, keyword, period, source], () => {
  if (tab.value === 'export') {
    listSequence++
    loading.value = false
    return
  }
  void refresh()
}, { immediate: true })

/** 优先保留当前选择，列表过滤掉该条时才请求首个匹配项。 */
watch([rows, tab, loading, creating], () => {
  if (loading.value || creating.value || tab.value !== 'queue' || !canRead.value) return
  if (requestedFeedback && !error.value) {
    const id = requestedFeedback
    requestedFeedback = undefined
    void select(id)
    return
  }
  const id = rows.value.find(row => row.id === selected.value)?.id ?? rows.value[0]?.id ?? ''
  if (id !== selected.value || (id && !detail.value && !reading.value && !detailError.value)) void select(id)
})
</script>

<template>
  <section class="page-section feedback-page" :aria-busy="busy || loading || reading">
    <div class="page-heading">
      <div>
        <h1>{{ canRead ? '反馈与统计' : '业务导出' }}</h1>
        <p class="muted">{{ tab === 'report' ? '查看反馈趋势，选择图表中的数据可回到对应记录。' : tab === 'export' ? '生成当前权限范围内的业务摘要与明细。' : '按使用场景和内容版本跟进反馈，记录行动与处理结果。' }}</p>
      </div>
      <div v-if="canRead && tab !== 'export' && !creating" class="fb-row">
        <button class="secondary" :disabled="busy || loading" @click="refresh"><UiIcon name="refresh" />刷新数据</button>
        <button v-if="canCreate && tab === 'queue'" class="primary" :disabled="busy || loading || !!error" @click="creating = true; notice = ''"><UiIcon name="plus" />登记反馈</button>
      </div>
    </div>
    <FeedbackCreate v-if="creating && canRead && canCreate" :key="context" v-model:busy="busy" v-bind="{ api, workspaceId, timezone, permissions, userId }" @cancel="creating = false" @saved="saved" />
    <template v-else>
      <nav v-if="canRead" class="subnav-tabs" aria-label="反馈与统计">
        <button :class="{ active: tab === 'queue' }" :aria-pressed="tab === 'queue'" :disabled="busy" @click="tab = 'queue'">反馈记录</button>
        <button :class="{ active: tab === 'report' }" :aria-pressed="tab === 'report'" :disabled="busy" @click="tab = 'report'">统计分析</button>
        <button v-if="canExport" :class="{ active: tab === 'export' }" :aria-pressed="tab === 'export'" :disabled="busy" @click="tab = 'export'">业务导出</button>
      </nav>
      <BusinessExportPanel v-if="tab === 'export' && canExport" :key="context" v-model:busy="busy" v-bind="{ api, workspaceId, timezone, permissions }" />
      <template v-else-if="canRead">
        <RequestFeedback :error="error" :notice="tab === 'queue' ? notice : ''" :pending="loading || busy" reload-label="重新读取当前状态" @reload="refresh" />
        <p v-if="loading" role="status" class="muted">{{ tab === 'report' ? '正在汇总可见反馈…' : '正在读取反馈记录…' }}</p>
        <FeedbackReport v-if="report && tab === 'report'" ref="chart" :loading="loading" v-model:period="period" v-model:source="source" :report="report" :printable="canExport" @inspect="inspect" />
        <div v-else-if="tab === 'queue'" class="queue">
          <aside class="form-stack">
            <div class="fb-row">
              <h2 ref="queueHeading" tabindex="-1">反馈记录<span aria-live="polite">{{ !loading && !error ? ' · 本页 ' + rows.length + ' 条' : '' }}</span></h2>
              <button v-if="scope || keyword || status" class="quiet" :disabled="busy" @click="clearFilters">清空筛选</button>
            </div>
            <div v-if="scope" class="range">
              {{ scope.start }} 至 {{ scope.end }}{{ scope.source === 'linked' ? ' · 关联领取' : scope.source ? ' · 未关联领取' : '' }}
              <span v-if="scope.scenario"> · {{ scope.scenario }}</span>
              <button class="quiet" :disabled="busy" @click="returnToReport">返回报表</button>
            </div>
            <input v-model="keyword" type="search" :disabled="busy" aria-label="搜索反馈" placeholder="搜索场景、反馈内容或关联 ID" />
            <select v-model="status" :disabled="busy" aria-label="状态筛选">
              <option value="">全部状态</option><option value="pending">待跟进</option>
              <option v-for="(label,key) in feedbackStatuses" :key="key" :value="key">{{ label }}</option>
            </select>
            <div v-if="rows.length" :key="page" class="choices">
              <button v-for="row in rows" :key="row.id" class="choice" :aria-pressed="selected === row.id" :disabled="busy" @click="choose(row.id)">
                <span class="fb-row"><strong>{{ row.scenario }}</strong><span class="status-tag" :class="row.status">{{ feedbackStatuses[row.status] }}</span></span>
                <span class="excerpt">{{ row.content }}</span>
                <small>{{ distributionTime(row.updatedAt, timezone) }} · 版本 {{ row.assetVersionId.slice(0,8) }}</small>
              </button>
            </div>
            <UiPager v-if="page || hasMore" :model-value="page" @update:model-value="changePage" :count="rows.length" :size="size" :has-more="hasMore" :inert="busy || loading" />
          </aside>
          <div v-if="!loading && !error && !rows.length && !reading && !detailError && !detail" class="panel empty-state">
            <strong>{{ filtering ? '没有匹配的反馈' : '当前没有可见反馈' }}</strong>
            <p>{{ filtering ? '尝试清空筛选或更换关键词。' : canCreate ? '点击「登记反馈」，从领取记录带入内容版本。' : '收到反馈后，可在这里查看处理进度。' }}</p>
          </div>
          <p v-else-if="reading" role="status" class="empty-state">正在读取反馈详情…</p>
          <RequestFeedback v-else-if="detailError" :error="detailError" reload-label="重新读取详情" @reload="select(selected)" />
          <FeedbackDetailPanel v-else-if="detail" :key="detail.feedback.id + '/' + detail.feedback.lockVersion" v-model:busy="busy" v-bind="{ api, workspaceId, timezone, permissions, detail }" @saved="saved" @reload="select(selected)" />
        </div>
      </template>
    </template>
  </section>
</template>

<style>
.feedback-page { overflow-wrap: anywhere; }
.feedback-page .fb-row { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; justify-content: space-between; }
.feedback-page .muted, .feedback-page small { font-size: 13px; color: var(--muted); }
.feedback-page .panel p { margin: 0; }
.feedback-page .status-tag.OPEN { color: #895615; background: #fff4dd; }
.feedback-page .status-tag:is(.ACTIONED,.TRIAGED) { color: var(--accent); background: var(--tint); }
.feedback-page .status-tag.REJECTED { color: var(--muted); background: #eeeff3; }
.feedback-page .queue { display: grid; grid-template-columns: minmax(260px,.8fr) minmax(0,1.6fr); gap: 22px; align-items: start; }
.feedback-page aside { grid-template-columns: minmax(0,1fr); gap: 10px; }
.feedback-page .choices { overflow-y: auto; max-height: 52vh; }
.feedback-page .pager { padding: 0; gap: 6px; flex-wrap: wrap; }
.feedback-page .pager button { padding: 5px; }
.feedback-page .choice { display: grid; gap: 5px; width: 100%; text-align: left; padding: 13px; border: 1px solid transparent; border-bottom-color: var(--line); background: transparent; color: inherit; }
.feedback-page .choice .fb-row { flex-wrap: nowrap; }
.feedback-page .choice .status-tag { flex: none; }
.feedback-page .choice:hover { background: var(--soft); }
.feedback-page .choice[aria-pressed=true], .feedback-page .range { background: #f5f4ff; border-radius: 8px; border-color: #d4d1fa; }
.feedback-page .range { padding: 10px; font-size: 13px; }
.feedback-page .range button { display: block; padding: 0; min-height: 28px; }
.feedback-page .choice strong, .feedback-page .excerpt { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; min-width: 0; }
.feedback-page .choice > * { min-width: 0; }
.feedback-page .choice small { font-size: 12px; }
.feedback-page .excerpt { font-size: 13px; color: #555969; }
@media(max-width:960px) {
  .feedback-page .queue { grid-template-columns: minmax(0,1fr); }
  .feedback-page .page-heading p { display: none; }
  .feedback-page .page-heading > div:first-child { flex-basis: 150px; }
  .feedback-page .choices { max-height: 190px; }
  .feedback-page .subnav-tabs button { flex: 1; padding-inline: 4px; }
}
@media print {
  .app-shell:has(.feedback-page .report) { display: block; }
  .app-shell:has(.feedback-page .report) :is(.sidebar, .topbar button, .subnav-tabs, .page-heading .fb-row, .page-heading p) { display: none; }
}
</style>
