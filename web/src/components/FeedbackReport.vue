<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { feedbackStatuses, trendBuckets, type FeedbackScope } from './feedbackReport'
import type { FeedbackSummary } from '../types/api'
import { distributionTime } from './distribution'

const props = defineProps<{
  /** 服务端按当前成员权限和空间时区生成的汇总。 */
  report: FeedbackSummary
  /** 请求期间保留控件，暂时隐藏与新条件不符的数据。 */
  loading: boolean
  /** 按导出权限显示打印入口。 */
  printable: boolean
}>()
const emit = defineEmits<{ inspect: [scope: FeedbackScope, point: string] }>()
/** 保留上次所选区间和来源，便于从明细返回报表。 */
const period = defineModel<number>('period', { required: true })
const source = defineModel<FeedbackScope['source']>('source', { required: true })
const active = ref<number>()
const panel = ref<HTMLElement>()
watch(() => props.loading, () => { active.value = undefined })

/** 按原图表按钮的业务值定位，排名改变不影响定位，原分组消失时回到所选周期。 */
function restore(point: string) {
  const target = Array.from(panel.value?.querySelectorAll<HTMLButtonElement>('[data-point]') ?? [])
    .find(button => button.dataset.point === point && !button.disabled)
  const fallback = panel.value?.querySelector<HTMLButtonElement>('.period [aria-pressed=true]')
  const button = target ?? fallback
  button?.focus()
}
defineExpose({ restore })
const scope = computed<FeedbackScope>(() => ({
  start: props.report.start, end: props.report.end, source: source.value,
}))
const trend = computed(() => trendBuckets(
  Object.entries(props.report.days).map(([date, count]) => ({ date, count })), scope.value,
))
const hovered = computed(() => active.value === undefined ? undefined : trend.value.buckets[active.value])
const total = computed(() => Object.values(props.report.counts).reduce((sum, count) => sum + count, 0))
const stats = computed(() => {
  const { counts, scenarios } = props.report
  return { counts, ranked: scenarios, pending: counts.OPEN + counts.TRIAGED + counts.ACTIONED }
})
/** 分母为所选区间登记的全部反馈，空集没有占比。 */
function ratio(count: number) {
  return total.value ? (count * 100 / total.value).toFixed(1) + '%' : '—'
}
/** 打开与当前图表口径一致的反馈记录。 */
function inspect(event: MouseEvent, filter: Partial<FeedbackScope>) {
  emit('inspect', { ...scope.value, ...filter }, (event.currentTarget as HTMLButtonElement).dataset.point ?? '')
}
/** 打印样式只保留空间、统计口径与图表。 */
function printReport() {
  if (props.printable) window.print()
}
</script>

<template>
  <section ref="panel" class="report form-stack" :aria-busy="loading" aria-label="反馈统计报表">
    <div class="fb-row">
      <div class="period" role="group" aria-label="统计周期">
        <button v-for="n in [7, 30, 90, 0]" :key="n" :aria-pressed="period === n" @click="period = n">{{ n ? '近' + n + '天' : '全部' }}</button>
      </div>
      <div class="fb-row">
        <select v-model="source" aria-label="反馈来源">
          <option value="">全部来源</option><option value="linked">关联领取</option><option value="direct">未关联领取</option>
        </select>
        <button v-if="printable && !loading" class="secondary" :disabled="!total" @click="printReport">打印报表</button>
      </div>
    </div>
    <template v-if="!loading">
    <div class="fb-row muted">
      <span>{{ scope.start }} 至 {{ scope.end }} · {{ report.timezone }}<span class="print-source"> · {{ source === 'linked' ? '关联领取' : source ? '未关联领取' : '全部来源' }}</span></span>
      <span>更新于 {{ distributionTime(report.observedAt, report.timezone) }}</span>
    </div>
    <template v-if="total">
      <div class="figures">
        <button data-point="total" @click="inspect($event, {})">登记反馈<strong>{{ total }}</strong></button>
        <button data-point="pending" @click="inspect($event, { status: 'pending' })">待跟进<strong>{{ stats.pending }}</strong></button>
        <button data-point="closed" @click="inspect($event, { status: 'CLOSED' })">已关闭<strong>{{ stats.counts.CLOSED }}</strong></button>
        <div>关闭率<strong>{{ report.closedRate?.value != null ? report.closedRate.value.toFixed(1) + '%' : ratio(stats.counts.CLOSED) }}</strong><small v-if="report.closedRate">{{ report.closedRate.numerator }} / {{ report.closedRate.denominator }} 条 · 口径 v{{ report.closedRate.version }}</small></div>
      </div>
      <p v-if="report.closedRate" class="muted">{{ report.personal ? '本人登记' : '全空间可见反馈' }} · 按登记日期统计，重开后移出关闭分子，不采纳仍计入分母。</p>
      <div class="graphs">
        <section class="panel trend">
          <div class="fb-row"><h2>新增反馈趋势</h2><span class="muted">{{ trend.step === 1 ? '按天' : '每 ' + trend.step + ' 天一组' }} · 单位为条</span></div>
          <div class="plot" @mouseleave="active = undefined">
            <button v-for="(bucket, i) in trend.buckets" :key="bucket.start" :data-point="'day:' + bucket.start + '/' + bucket.end"
              :aria-label="bucket.start + ' 至 ' + bucket.end + ' 新增 ' + bucket.count + ' 条'"
              :disabled="!bucket.count" @focus="active = i" @blur="active = undefined" @mouseenter="active = i"
              @click="inspect($event, { start: bucket.start, end: bucket.end })">
              <span>{{ bucket.count }}</span>
              <i :style="{ height: bucket.count / trend.peak * 78 + '%' }" />
              <small>{{ bucket.start.slice(5).replace('-', '/') }}</small>
            </button>
          </div>
          <p class="muted">{{ hovered ? hovered.start + ' 至 ' + hovered.end + ' · 新增 ' + hovered.count + ' 条' : '横轴为起始日，点击柱形查看对应反馈。' }}</p>
        </section>
        <section class="panel distribution">
          <h2>当前状态分布</h2>
          <button v-for="(label, status) in feedbackStatuses" :key="status" :data-point="'status:' + status" class="bar" :disabled="!stats.counts[status]" @click="inspect($event, { status })">
            <span>{{ label }}</span><i><b :style="{ width: ratio(stats.counts[status]) }" /></i>
            <strong>{{ stats.counts[status] }}</strong><small>{{ ratio(stats.counts[status]) }}</small>
          </button>
        </section>
      </div>
      <section class="panel scenarios">
        <div class="fb-row"><h2>高频使用场景</h2><span class="muted">按登记量排序 · 前 5 项</span></div>
        <button v-for="({ scenario, count }, index) in stats.ranked" :key="scenario" :data-point="'scenario:' + scenario" class="bar" @click="inspect($event, { scenario })">
          <small>{{ index + 1 }}</small><span :title="scenario">{{ scenario }}</span>
          <i><b :style="{ width: ratio(count) }" /></i><strong>{{ count }}</strong><small>{{ ratio(count) }}</small>
        </button>
      </section>
      <p class="muted">按当前可见反馈的登记日期统计。待跟进包括待处理、已分流和已转行动。关闭率为当前已关闭数除以登记总数，不采纳单独列示。</p>
    </template>
    <div v-else class="panel empty-state">
      <strong>暂无可统计的反馈</strong>
      <button v-if="period || source" class="quiet" @click="period = 0; source = ''">查看全部来源与日期</button>
      <p v-else>登记使用反馈后，这里将展示趋势和处理进度。</p>
    </div>
    </template>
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
  .distribution .bar { grid-template-columns: 4.2em minmax(0,1fr) auto 3.8em; gap: 6px; }
  .scenarios .bar { grid-template-columns: 12px minmax(0, 2fr) 1fr auto 3.8em; gap: 6px; }
}
@media screen { .print-source { display: none; } }
@media print {
  .scenarios span { overflow: visible; white-space: normal; overflow-wrap: anywhere; }
  .report { print-color-adjust: exact; gap: 8px; }
  .panel { padding: 12px; }
  .graphs { grid-template-columns: minmax(0,1fr) 270px; }
  .report > .fb-row:first-child, .trend p { display: none; }
  .panel { break-inside: avoid; }
}
</style>
