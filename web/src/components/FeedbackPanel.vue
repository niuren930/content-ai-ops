<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { FeedbackDetail, FeedbackStatus, FeedbackView, WorkspacePermission } from '../types/api'
import { collectPages } from '../api/pagination'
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
}>()
const canRead = computed(() => props.permissions.includes('FEEDBACK_READ'))
const canExport = computed(() => props.permissions.includes('EXPORT_DATA'))
const canCreate = computed(() => props.permissions.includes('FEEDBACK_CREATE'))
/** 导出独立鉴权，不依赖反馈读取权限。 */
const tab = ref<'queue' | 'report' | 'export'>('queue')
const creating = ref(false)
const rows = ref<FeedbackView[]>([])
const detail = ref<FeedbackDetail>()
const selected = ref('')
const loading = ref(false)
const reading = ref(false)
const busy = ref(false)
const error = ref('')
const detailError = ref('')
const notice = ref('')
const observed = ref('')
const period = ref(30)
const source = ref<FeedbackScope['source']>('')
const scope = ref<FeedbackScope>()
const status = ref<FeedbackStatus | 'pending' | ''>('')
const keyword = ref('')
const records = computed(() => datedFeedback(rows.value, props.timezone))
const filtered = computed(() => records.value.filter(item => {
  const row = item.row
  return (!scope.value || inScope(item, scope.value))
    && (!status.value || (status.value === 'pending' ? pending(row.status) : status.value === row.status))
    && matchesText(keyword.value, row.scenario, row.content, row.assetId, row.assetVersionId, row.releaseId ?? '', row.claimId ?? '')
}).map(item => item.row))
/** 列表分页只限制渲染量，统计和筛选始终基于完整记录。 */
const page = ref(0)
const size = 12
const visible = computed(() => filtered.value.slice(page.value * size, (page.value + 1) * size))
watch([scope, status, keyword], () => { page.value = 0 })
const context = computed(() => [props.workspaceId, props.userId, ...props.permissions].join('/'))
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

/** 避免以首屏或部分成功的分页结果代替完整报表。 */
async function refresh() {
  if (!canRead.value || busy.value) return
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
  try {
    const data = await collectPages((page, size) => props.api.listFeedback(workspace, '', page, size), row => row.id, current)
    if (!current()) return
    rows.value = data.filter(row => row.workspaceId === workspace)
    if (page.value * size >= filtered.value.length) page.value = 0
    observed.value = distributionTime(new Date().toISOString(), props.timezone)
  } catch (cause) {
    if (current()) error.value = errorMessageOf(cause)
  } finally {
    if (current()) loading.value = false
  }
}

/** 从图表进入时将状态放进可编辑的筛选框，其余范围用可清除的标签显示。 */
function inspect(filter: FeedbackScope) {
  const { status: group, ...range } = filter
  scope.value = range
  status.value = group ?? ''
  keyword.value = ''
  tab.value = 'queue'
}

/** 同时清掉图表来源与队列条件。 */
function clearFilters() {
  scope.value = undefined
  keyword.value = status.value = ''
}

/** 以写入响应更新明细与统计，不为已确认的写入重复发起请求。 */
function saved(value: FeedbackDetail) {
  const row = value.feedback
  if (row.workspaceId !== props.workspaceId || !canRead.value) return
  notice.value = creating.value ? '反馈已登记并绑定具体版本' : '反馈状态和历史已更新'
  creating.value = false
  error.value = detailError.value = ''
  detailSequence++
  reading.value = false
  page.value = 0
  observed.value = distributionTime(new Date().toISOString(), props.timezone)
  rows.value = [row, ...rows.value.filter(item => item.id !== row.id)]
  if (!filtered.value.some(item => item.id === row.id)) clearFilters()
  selected.value = row.id
  detail.value = value
}

watch(context, () => {
  listSequence++
  detailSequence++
  creating.value = busy.value = loading.value = reading.value = false
  error.value = detailError.value = notice.value = selected.value = ''
  detail.value = undefined
  rows.value = []
  clearFilters()
  source.value = ''
  page.value = 0
  tab.value = canRead.value ? 'queue' : 'export'
  if (canRead.value) void refresh()
}, { immediate: true })

/** 优先保留当前选择，列表过滤掉该条时才请求首个匹配项。 */
watch([visible, tab, loading, creating], () => {
  if (loading.value || creating.value || tab.value !== 'queue' || !canRead.value) return
  const id = visible.value.find(row => row.id === selected.value)?.id ?? visible.value[0]?.id ?? ''
  if (id !== selected.value || (id && !detail.value && !reading.value && !detailError.value)) void select(id)
})
</script>

<template>
  <section class="page-section feedback-page" :aria-busy="busy || loading || reading">
    <div class="page-heading">
      <div>
        <h1>{{ canRead ? '反馈与报表' : '业务导出' }}</h1>
        <p class="muted">{{ tab === 'report' ? '查看反馈趋势，选择图表中的数据可回到对应记录。' : tab === 'export' ? '生成当前权限范围内的业务摘要与明细。' : '按使用场景和内容版本跟进反馈，记录行动与处理结果。' }}</p>
      </div>
      <div v-if="canRead && tab !== 'export' && !creating" class="fb-row">
        <button class="secondary" :disabled="busy || loading" @click="refresh"><UiIcon name="refresh" />刷新数据</button>
        <button v-if="canCreate && tab === 'queue'" class="primary" :disabled="busy || loading || !!error" @click="creating = true; notice = ''"><UiIcon name="plus" />登记反馈</button>
      </div>
    </div>
    <FeedbackCreate v-if="creating && canRead && canCreate" :key="context" v-model:busy="busy" v-bind="{ api, workspaceId, timezone, permissions, userId }" @cancel="creating = false" @saved="saved" />
    <template v-else>
      <nav v-if="canRead" class="subnav-tabs" aria-label="反馈与报表">
        <button :class="{ active: tab === 'queue' }" :aria-pressed="tab === 'queue'" :disabled="busy" @click="tab = 'queue'">反馈记录</button>
        <button :class="{ active: tab === 'report' }" :aria-pressed="tab === 'report'" :disabled="busy" @click="tab = 'report'">统计分析</button>
        <button v-if="canExport" :class="{ active: tab === 'export' }" :aria-pressed="tab === 'export'" :disabled="busy" @click="tab = 'export'">业务导出</button>
      </nav>
      <BusinessExportPanel v-if="tab === 'export' && canExport" :key="context" v-model:busy="busy" v-bind="{ api, workspaceId, timezone, permissions }" />
      <template v-else-if="canRead">
        <RequestFeedback :error="error" :notice="tab === 'queue' ? notice : ''" :pending="loading || busy" reload-label="重新读取当前状态" @reload="refresh" />
        <p v-if="loading" role="status" class="muted">正在汇总可见反馈…</p>
        <FeedbackReport v-else-if="!error && tab === 'report'" v-model:period="period" v-model:source="source" v-bind="{ records, observed, timezone }" :printable="canExport" @inspect="inspect" />
        <div v-else-if="!error" class="queue">
          <aside class="form-stack">
            <div class="fb-row">
              <h2>反馈记录 · {{ filtered.length }}</h2>
              <button v-if="scope || keyword || status" class="quiet" :disabled="busy" @click="clearFilters">清空筛选</button>
            </div>
            <div v-if="scope" class="range">
              {{ scope.start }} 至 {{ scope.end }}{{ scope.source === 'linked' ? ' · 关联领取' : scope.source ? ' · 未关联领取' : '' }}
              <span v-if="scope.scenario"> · {{ scope.scenario }}</span>
              <button class="quiet" :disabled="busy" @click="tab = 'report'">返回报表</button>
            </div>
            <input v-model="keyword" type="search" :disabled="busy" aria-label="搜索反馈" placeholder="搜索场景、反馈内容或关联 ID" />
            <select v-model="status" :disabled="busy" aria-label="状态筛选">
              <option value="">全部状态</option><option value="pending">待跟进</option>
              <option v-for="(label,key) in feedbackStatuses" :key="key" :value="key">{{ label }}</option>
            </select>
            <div v-if="visible.length" :key="page" class="choices">
              <button v-for="row in visible" :key="row.id" class="choice" :aria-pressed="selected === row.id" :disabled="busy" @click="choose(row.id)">
                <span class="fb-row"><strong>{{ row.scenario }}</strong><span class="status-tag" :class="row.status">{{ feedbackStatuses[row.status] }}</span></span>
                <span class="excerpt">{{ row.content }}</span>
                <small>{{ distributionTime(row.updatedAt, timezone) }} · 版本 {{ row.assetVersionId.slice(0,8) }}</small>
              </button>
            </div>
            <UiPager v-if="filtered.length > size" v-model="page" :count="visible.length" :size="size" :has-more="(page + 1) * size < filtered.length" :inert="busy" />
          </aside>
          <div v-if="!filtered.length" class="panel empty-state">
            <strong>{{ rows.length ? '没有匹配的反馈' : '当前没有可见反馈' }}</strong>
            <p>{{ rows.length ? '尝试清空筛选或更换关键词。' : canCreate ? '点击「登记反馈」，从领取记录带入内容版本。' : '收到反馈后，可在这里查看处理进度。' }}</p>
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
