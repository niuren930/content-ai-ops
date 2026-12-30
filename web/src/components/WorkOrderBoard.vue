<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { workOrderLabels } from '../constants/workOrderLabels'
import { localInWorkspace } from '../api/time'
import type { WorkOrder, WorkspacePermission, WorkOrderStatus } from '../types/api'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 由服务端按授权范围返回的制作单。 */
  orders: WorkOrder[]
  /** 工作空间内的当前用户，用于判断分派关系。 */
  userId: string
  /** 待办提示不授予任何额外操作权限。 */
  permissions: WorkspacePermission[]
  /** 交付时间使用工作空间时区。 */
  timezone: string
}>()
const emit = defineEmits<{ (event: 'open', id: string): void }>()
/** 当前视图随看板保留，返回时无需重新选择。 */
const list = ref(false)
const query = ref('')
/** 快捷范围独立于具体状态，可以继续缩小搜索范围。 */
const filter = ref<'all' | 'mine' | 'review' | 'soon' | 'late'>('all')
const status = ref<WorkOrderStatus | ''>('')
const now = ref(Date.now())
/** 临期按未来 48 个自然小时计算，不按设备所在时区截断。 */
const dueSoonMs = 48 * 60 * 60 * 1000
let timer: ReturnType<typeof setInterval>
onMounted(() => { timer = setInterval(() => { now.value = Date.now() }, 60_000) })
onBeforeUnmount(() => clearInterval(timer))

/** 只标记当前角色可以推进的任务，查看权限本身不产生待办。 */
function actionable(order: WorkOrder) {
  if (order.status === 'UNASSIGNED') return props.permissions.includes('WORK_ORDER_MANAGE')
  if (order.status === 'IN_REVIEW') return order.reviewerId === props.userId && props.permissions.includes('WORK_ORDER_REVIEW')
  if (order.status === 'APPROVED') return props.permissions.includes('ASSET_PUBLISH')
  return order.assigneeId === props.userId && props.permissions.includes('WORK_ORDER_EXECUTE')
    && ['ASSIGNED', 'IN_PROGRESS', 'CHANGES_REQUESTED'].includes(order.status)
}

/** 已发布与已取消任务不再标红，时间无效时也不误报。 */
function deadline(order: WorkOrder) {
  if (['PUBLISHED', 'CANCELLED'].includes(order.status)) return ''
  const remaining = Date.parse(order.dueAt) - now.value
  return remaining < 0 ? 'late' : remaining <= dueSoonMs ? 'soon' : ''
}

/** 工作空间时区或任务变化时才格式化日期，避免每分钟重算所有卡片的日期。 */
const dated = computed(() => props.orders.map(order => ({
  order, date: Number.isFinite(Date.parse(order.dueAt))
    ? localInWorkspace(order.dueAt, props.timezone || 'UTC').slice(0, 16).replace('T', ' ') : '时间待确认',
})))
/** 两种视图共用同一组待办与时间标签。 */
const rows = computed(() => dated.value.map(({ order, date }) => ({
  order, date, mine: actionable(order), due: deadline(order),
})))
const filters = computed(() => [
  { key: 'all', text: '全部任务', count: rows.value.length },
  { key: 'mine', text: '我的待办', count: rows.value.filter(row => row.mine).length },
  { key: 'review', text: '待审核', count: rows.value.filter(row => row.order.status === 'IN_REVIEW').length },
  { key: 'soon', text: '即将到期', count: rows.value.filter(row => row.due === 'soon').length },
  { key: 'late', text: '已逾期', count: rows.value.filter(row => row.due === 'late').length },
] as const)
const matches = computed(() => {
  const keyword = query.value.trim().toLocaleLowerCase()
  return rows.value.filter(({ order, mine, due }) => {
    if (status.value && order.status !== status.value) return false
    if (filter.value === 'mine' && !mine) return false
    if (filter.value === 'review' && order.status !== 'IN_REVIEW') return false
    if ((filter.value === 'soon' || filter.value === 'late') && due !== filter.value) return false
    return !keyword || [order.title, order.assigneeDisplayName, order.reviewerDisplayName, order.typeCode]
      .some(value => value?.toLocaleLowerCase().includes(keyword))
  })
})
/** 各列按制作流程排序，空列自动隐藏。 */
const statuses: WorkOrderStatus[] = ['UNASSIGNED', 'ASSIGNED', 'IN_PROGRESS', 'IN_REVIEW', 'CHANGES_REQUESTED', 'APPROVED', 'PUBLISHED', 'CANCELLED']
const groups = computed(() => statuses.map(key => ({
  key, items: matches.value.filter(row => row.order.status === key),
})).filter(group => group.items.length))

/** 清空条件时保留视图偏好。 */
function reset() {
  filter.value = 'all'
  status.value = ''
  query.value = ''
}
</script>

<template>
  <div class="board-tools">
    <div role="group" aria-label="制作单快捷筛选" class="scopes">
      <button v-for="scope in filters" :key="scope.key" type="button" :aria-pressed="filter === scope.key"
        @click="filter = scope.key; status = ''">
        {{ scope.text }} <span>{{ scope.count }}</span>
      </button>
    </div>
    <div class="toolbar">
      <div class="search"><UiIcon name="search" />
        <input v-model="query" type="search" placeholder="搜索标题、制作人或审核人" aria-label="搜索制作单" />
      </div>
      <select v-model="status" aria-label="制作单状态">
        <option value="">全部状态</option>
        <option v-for="key in statuses" :key="key" :value="key">{{ workOrderLabels[key] }}</option>
      </select>
      <div class="switch" role="group" aria-label="制作单视图">
        <button type="button" aria-label="看板视图" title="看板视图" :aria-pressed="!list" @click="list = false"><UiIcon name="work-orders" /></button>
        <button type="button" aria-label="列表视图" title="列表视图" :aria-pressed="list" @click="list = true"><UiIcon name="list" /></button>
      </div>
    </div>
    <p v-if="filter === 'soon'" class="muted">显示未来 48 小时内到期的未关闭任务。</p>
  </div>
  <div v-if="!matches.length" class="empty-state panel" role="status">
    <UiIcon name="search" /><strong>没有匹配的制作单</strong>
    <button class="quiet" type="button" @click="reset">清除筛选</button>
  </div>
  <div v-else-if="list" class="table-panel panel order-list">
    <table>
      <thead><tr><th>制作单</th><th>状态</th><th>制作人</th><th>审核人</th><th>交付截止</th></tr></thead>
      <tbody>
        <tr v-for="{ order, date, due } in matches" :key="order.id">
          <td><button type="button" class="quiet" @click="emit('open', order.id)">{{ order.title }}</button></td>
          <td><span class="phase" :data-status="order.status">{{ workOrderLabels[order.status] }}</span></td>
          <td data-label="制作">{{ order.assigneeDisplayName || '待分派' }}</td>
          <td data-label="审核">{{ order.reviewerDisplayName || '未命名' }}</td>
          <td :class="due"><time :datetime="order.dueAt">{{ date }}</time> {{ due === 'late' ? '已逾期' : due === 'soon' ? '即将到期' : '' }}</td>
        </tr>
      </tbody>
    </table>
  </div>
  <div v-else class="work-board" role="region" aria-label="制作单看板">
    <section v-for="group in groups" :key="group.key" class="board-column">
      <header>
        <span class="phase" :data-status="group.key">{{ workOrderLabels[group.key] }}</span>
        <strong>{{ group.items.length }}</strong>
      </header>
      <div class="cards">
        <button v-for="{ order, date, due, mine } in group.items" :key="order.id" type="button" class="board-card"
          @click="emit('open', order.id)">
          <span class="kind">{{ order.typeCode }} · {{ order.quantity }} 份 <b v-if="mine">我的待办</b></span>
          <strong>{{ order.title }}</strong>
          <span>制作&emsp;{{ order.assigneeDisplayName || '待分派' }}</span>
          <span>审核&emsp;{{ order.reviewerDisplayName || '未命名' }}</span>
          <time :datetime="order.dueAt" :class="due"><UiIcon name="audit" />{{ date }}
            <b>{{ due === 'late' ? '已逾期' : due === 'soon' ? '即将到期' : '截止' }}</b>
          </time>
        </button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.scopes, .toolbar, .switch, .kind, time, .phase { display: flex; align-items: center; }
.scopes { gap: 8px 24px; flex-wrap: wrap; border-bottom: 1px solid var(--line); }
.scopes button { display: flex; align-items: center; gap: 7px; margin-bottom: -1px; padding: 9px 0 11px; border: 0; border-bottom: 2px solid transparent; background: transparent; color: var(--muted); }
.scopes button span { padding: 0 6px; font-size: 12px; background: var(--soft); border-radius: 6px; }
.scopes [aria-pressed=true] { border-color: currentColor; color: var(--accent); font-weight: 600; }
.scopes [aria-pressed=true] span { background: var(--tint); }
.toolbar { gap: 10px; margin: 18px 0; flex-wrap: wrap; }
.search { flex: 1; position: relative; margin-right: auto; max-width: 370px; }
.search input { height: 39px; padding-left: 36px; }
.search .ui-icon { position: absolute; left: 11px; top: 11px; color: var(--muted); }
select { width: auto; font-size: 13px; height: 39px; }
.switch { background: var(--soft); padding: 3px; border: 1px solid var(--line); border-radius: 9px; gap: 2px; }
.switch button { border: 0; border-radius: 6px; background: transparent; color: var(--muted); width: 35px; height: 31px; }
.switch [aria-pressed=true] { color: var(--accent); background: white; box-shadow: 0 1px 4px #20212b24; }
.work-board { grid-auto-flow: row; grid-auto-columns: auto; grid-template-columns: repeat(auto-fit, minmax(min(100%, 232px), 1fr)); gap: 16px; overflow: visible; }
.board-column { min-width: 0; border: 0; padding: 13px; border-radius: 12px; }
.board-column > header { margin: 0 3px 12px; font-size: 14px; color: var(--ink); font-weight: 600; }
.board-column > header strong { background: transparent; color: var(--muted); }
.phase { gap: 8px; }
.phase::before { content: ''; width: 8px; height: 8px; border-radius: 50%; background: #9296a6; flex: none; }
[data-status=IN_PROGRESS]::before { background: #5282d2; }
[data-status=IN_REVIEW]::before { background: #7765db; }
[data-status=ASSIGNED]::before { background: #d39a35; }
[data-status=CHANGES_REQUESTED]::before { background: #d75b48; }
:is([data-status=APPROVED],[data-status=PUBLISHED])::before { background: #349579; }
.cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 206px), 1fr)); gap: 10px; align-items: start; }
.board-card { min-width: 0; padding: 14px; border-color: var(--line); margin: 0; box-shadow: 0 2px 4px #20212b05; }
.board-card:hover { border-color: #b5b0f1; box-shadow: 0 3px 10px #5046d610; }
.board-card strong { margin: 1px 0 6px; font-size: 15px; }
.kind, .board-card time { gap: 6px; font-size: 12px; color: var(--muted); flex-wrap: wrap; }
b { margin-left: auto; font-weight: 550; }
.kind b { color: var(--accent); }
.board-card time { padding-top: 11px; margin-top: 7px; border-top: 1px solid var(--line); font-variant-numeric: tabular-nums; }
time .ui-icon { width: 14px; height: 14px; }
.board-card time.late, .late { color: #ad3729; }
.board-card time.soon, .soon { color: #92540b; }
.order-list .phase { white-space: nowrap; }
.order-list td { white-space: normal; overflow-wrap: anywhere; }
.order-list button { text-align: left; font-size: 14px; padding: 0; }
@media (max-width: 900px) {
  .order-list thead { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden; }
  table, tbody { display: block; }
  tr { display: grid; grid-template-columns: minmax(0, 1fr) minmax(76px, 32%); padding: 12px 15px; gap: 5px 14px; border-bottom: 1px solid var(--line); }
  td { min-width: 0; border: 0; padding: 0; font-size: 13px; }
  td:nth-child(2) { align-self: center; }
  td button { max-width: 100%; }
  td[data-label]::before { content: attr(data-label); margin-right: 6px; color: var(--muted); }
  td:last-child { grid-column: 1 / -1; display: flex; gap: 8px; }
}
@media (max-width: 620px) {
  .scopes { gap: 4px 14px; }
  .scopes button { font-size: 13px; }
  .search { flex-basis: 100%; max-width: none; }
  select { flex: 1; }
}
</style>
