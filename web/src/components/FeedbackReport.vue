<script setup lang="ts">
import { computed, ref } from 'vue'
import { feedbackStatuses, inScope, shiftDate, trendBuckets, type datedFeedback, type FeedbackScope } from './feedbackReport'

const props = defineProps<{
  /** 当前成员可以读取的全部反馈及其本地登记日期。 */
  records: ReturnType<typeof datedFeedback>
  /** 读取完成时的空间本地时间。 */
  observed: string
  /** 统计区间使用的时区。 */
  timezone: string
  /** 按导出权限显示打印入口。 */
  printable: boolean
}>()
const emit = defineEmits<{ inspect: [scope: FeedbackScope] }>()
/** 保留上次所选区间和来源，便于从明细返回报表。 */
const period = defineModel<number>('period', { required: true })
const source = defineModel<FeedbackScope['source']>('source', { required: true })
const active = ref<number>()
const scope = computed<FeedbackScope>(() => {
  const today = props.observed.slice(0, 10)
  if (period.value) return { start: shiftDate(today, 1 - period.value), end: today, source: source.value }
  // 全部区间不依赖本机时间，避免时钟偏差漏掉最新的服务端记录。
  let start = props.records[0]?.date ?? today
  let end = start
  for (const { date } of props.records) {
    if (date < start) start = date
    if (date > end) end = date
  }
  return { start, end, source: source.value }
})
const records = computed(() => props.records.filter(item => inScope(item, scope.value)))
const trend = computed(() => trendBuckets(records.value, scope.value))
const hovered = computed(() => active.value === undefined ? undefined : trend.value.buckets[active.value])
/** 状态使用当前快照，按场景原文聚合，不合并相似名称。 */
const stats = computed(() => {
  const counts = { OPEN: 0, TRIAGED: 0, ACTIONED: 0, CLOSED: 0, REJECTED: 0 }
  const scenarios = new Map<string, number>()
  for (const { row } of records.value) {
    counts[row.status]++
    scenarios.set(row.scenario, (scenarios.get(row.scenario) ?? 0) + 1)
  }
  const ranked = [...scenarios].sort((a, b) => b[1] - a[1]).slice(0, 5)
  return { counts, ranked, pending: counts.OPEN + counts.TRIAGED + counts.ACTIONED }
})
/** 分母为所选区间登记的全部反馈，空集没有占比。 */
function ratio(count: number) {
  return records.value.length ? (count * 100 / records.value.length).toFixed(1) + '%' : '—'
}
/** 打开与当前图表口径一致的反馈记录。 */
function inspect(filter: Partial<FeedbackScope>) {
  emit('inspect', { ...scope.value, ...filter })
}
/** 打印样式只保留空间、统计口径与图表。 */
function printReport() {
  if (props.printable) window.print()
}
</script>

<template>
  <section class="report form-stack" aria-label="反馈统计报表">
    <div class="fb-row">
      <div class="period" role="group" aria-label="统计周期">
        <button v-for="n in [7, 30, 90, 0]" :key="n" :aria-pressed="period === n" @click="period = n">{{ n ? '近' + n + '天' : '全部' }}</button>
      </div>
      <div class="fb-row">
        <select v-model="source" aria-label="反馈来源">
          <option value="">全部来源</option><option value="linked">关联领取</option><option value="direct">未关联领取</option>
        </select>
        <button v-if="printable" class="secondary" :disabled="!records.length" @click="printReport">打印报表</button>
      </div>
    </div>
    <div class="fb-row muted">
      <span>{{ scope.start }} 至 {{ scope.end }} · {{ timezone }}<span class="print-source"> · {{ source === 'linked' ? '关联领取' : source ? '未关联领取' : '全部来源' }}</span></span>
      <span>更新于 {{ observed }}</span>
    </div>
    <template v-if="records.length">
      <div class="figures">
        <button @click="inspect({})">登记反馈<strong>{{ records.length }}</strong></button>
        <button @click="inspect({ status: 'pending' })">待跟进<strong>{{ stats.pending }}</strong></button>
        <button @click="inspect({ status: 'CLOSED' })">已关闭<strong>{{ stats.counts.CLOSED }}</strong></button>
        <div>关闭率<strong>{{ ratio(stats.counts.CLOSED) }}</strong></div>
      </div>
      <div class="graphs">
        <section class="panel trend">
          <div class="fb-row"><h2>新增反馈趋势</h2><span class="muted">{{ trend.step === 1 ? '按天' : '每 ' + trend.step + ' 天一组' }} · 单位为条</span></div>
          <div class="plot" @mouseleave="active = undefined">
            <button v-for="(bucket, i) in trend.buckets" :key="bucket.start"
              :aria-label="bucket.start + ' 至 ' + bucket.end + ' 新增 ' + bucket.count + ' 条'"
              :disabled="!bucket.count" @focus="active = i" @blur="active = undefined" @mouseenter="active = i"
              @click="inspect({ start: bucket.start, end: bucket.end })">
              <span>{{ bucket.count }}</span>
              <i :style="{ height: bucket.count / trend.peak * 78 + '%' }" />
              <small>{{ bucket.start.slice(5).replace('-', '/') }}</small>
            </button>
          </div>
          <p class="muted">{{ hovered ? hovered.start + ' 至 ' + hovered.end + ' · 新增 ' + hovered.count + ' 条' : '横轴为起始日，点击柱形查看对应反馈。' }}</p>
        </section>
        <section class="panel distribution">
          <h2>当前状态分布</h2>
          <button v-for="(label, status) in feedbackStatuses" :key="status" class="bar" :disabled="!stats.counts[status]" @click="inspect({ status })">
            <span>{{ label }}</span><i><b :style="{ width: ratio(stats.counts[status]) }" /></i>
            <strong>{{ stats.counts[status] }}</strong><small>{{ ratio(stats.counts[status]) }}</small>
          </button>
        </section>
      </div>
      <section class="panel scenarios">
        <div class="fb-row"><h2>高频使用场景</h2><span class="muted">按登记量排序 · 前 5 项</span></div>
        <button v-for="([scenario, count], index) in stats.ranked" :key="scenario" class="bar" @click="inspect({ scenario })">
          <small>{{ index + 1 }}</small><span :title="scenario">{{ scenario }}</span>
          <i><b :style="{ width: ratio(count) }" /></i><strong>{{ count }}</strong><small>{{ ratio(count) }}</small>
        </button>
      </section>
      <p class="muted">按当前可见反馈的登记日期统计。待跟进包括待处理、已分流和已转行动。关闭率为当前已关闭数除以登记总数，不采纳单独列示。</p>
    </template>
    <div v-else class="panel empty-state">
      <strong>{{ records.length === props.records.length ? '暂无可统计的反馈' : '所选范围没有反馈' }}</strong>
      <button v-if="props.records.length" class="quiet" @click="period = 0; source = ''">查看全部来源与日期</button>
      <p v-else>登记使用反馈后，这里将展示趋势和处理进度。</p>
    </div>
  </section>
</template>

<style scoped>
.report { font-variant-numeric: tabular-nums; grid-template-columns: minmax(0,1fr); }
.report select { width: auto; font-size: 14px; padding-block: 7px; }
.period { display: flex; background: var(--soft); padding: 4px; border-radius: 9px; }
.period button, .figures button, .plot button, .bar { border: 0; background: none; color: inherit; }
.period button { padding: 6px 13px; border-radius: 6px; font-size: 13px; color: var(--muted); }
.period [aria-pressed=true] { color: var(--accent); background: var(--paper); box-shadow: 0 1px 4px #20212b15; font-weight: 650; }
.figures { display: grid; grid-template-columns: repeat(4,1fr); border-block: 1px solid var(--line); padding: 14px 0; }
.figures > * { padding: 4px 0 4px 12%; text-align: left; color: var(--muted); font-size: 13px; }
.figures > * + * { border-left: 1px solid var(--line); }
.figures strong { display: block; color: var(--ink); font-size: clamp(22px, 2.2vw, 32px); font-weight: 600; }
.figures button:hover strong, .bar:hover:enabled { color: var(--accent); }
.graphs { display: grid; grid-template-columns: minmax(0, 1.55fr) minmax(300px, 1fr); gap: 16px; }
.plot { margin: 16px 0 32px; display: flex; height: 164px; background: repeating-linear-gradient(to top, var(--line) 0 1px, transparent 1px 25%); }
.plot button { position: relative; display: flex; align-items: center; justify-content: end; flex-direction: column; padding: 0; flex: 1; min-width: 0; font-size: 12px; }
.plot i { width: min(55%, 38px); border-radius: 4px 4px 0 0; background: #7971e6; }
.plot button:is(:hover,:focus-visible) i { background: var(--accent); }
.plot span { margin-bottom: 5px; white-space: nowrap; }
.plot small { white-space: nowrap; position: absolute; top: 103%; color: var(--muted); font-size: 11px; }
.distribution { display: grid; align-content: space-between; gap: 6px; }
.bar { display: grid; grid-template-columns: 4.2em 1fr 3em 4em; width: 100%; gap: 10px; text-align: left; align-items: center; padding: 10px 0; font-size: 13px; }
.bar strong { text-align: right; }
.bar small { font-size: 12px; color: var(--muted); text-align: right; }
.bar i, .bar b { display: block; height: 8px; border-radius: 3px; background: var(--soft); }
.bar b { background: #7770d9; }
.distribution button:first-of-type b { background: #db9439; }
.distribution button:nth-of-type(4) b { background: #258777; }
.distribution button:last-of-type b { background: #9499ac; }
.scenarios .bar { grid-template-columns: 14px minmax(0, 1fr) minmax(40px,1.5fr) auto 4em; }
.scenarios span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
@media(max-width:1080px) {
  .graphs { grid-template-columns: minmax(0,1fr); }
}
@media(max-width:560px) {
  .figures { grid-template-columns: repeat(2,1fr); row-gap: 14px; }
  .figures > :nth-child(3) { border-left: none; }
  .period { width: 100%; }
  .period button { flex: 1; padding-inline: 2px; }
  .plot button:nth-child(even) small { display: none; }
  .plot button:first-child small { left: 0; }
  .plot button:last-child small { right: 0; }
  .scenarios .bar { grid-template-columns: 12px minmax(0, 2fr) 1fr auto 3.8em; gap: 6px; }
}
@media screen { .print-source { display: none; } }
@media print {
  .report { print-color-adjust: exact; gap: 8px; }
  .panel { padding: 12px; }
  .graphs { grid-template-columns: minmax(0,1fr) 270px; }
  .report > .fb-row:first-child, .trend p { display: none; }
  .panel { break-inside: avoid; }
}
</style>
