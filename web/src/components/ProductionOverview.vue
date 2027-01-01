<script setup lang="ts">
import { computed } from 'vue'
import { workspaceTime } from '../api/time'
import { typeLabel } from '../constants/contentDictionary'
import { workOrderLabels } from '../constants/workOrderLabels'
import type { ProductionReport } from '../types/api'
import { productionFocusLabels, periodLabels } from './production'
import MetricValue from './MetricValue.vue'
import UiPager from './UiPager.vue'

/** 制作看板和工作空间问答共用同一份指标、分组与分页证据。 */
const props = defineProps<{
  /** 仅限已授权的本次查询。 */
  report: ProductionReport
  /** 正在提交其他业务时禁止跳转。 */
  busy?: boolean
}>()
/** 打开任务、按资料类型收窄或重查明细。 */
const emit = defineEmits<{ open: [id: string], selectType: [code: string], page: [index: number] }>()
/** 业务时间由服务器规定，设备时区不能更改统计周期。 */
const window = computed(() => props.report.window)
/** 单次返回中汇总和分页使用相同的数据快照。 */
const evidence = computed(() => props.report.evidence)
/** 记录退回次数并列第一的所有类型，不从零次推断存在返工。 */
const most = computed(() => {
  const count = props.report.byType[0]?.returns
  return count ? props.report.byType.filter(row => row.returns === count).map(row => typeLabel(row.typeCode)).join('、') : ''
})
</script>

<template>
  <div class="production" role="region" aria-label="制作与审核指标">
    <div class="heading">
      <h3>{{ periodLabels[window.period] }}制作与审核</h3>
      <span>{{ report.restricted ? '本人可见的部分任务' : '全空间任务' }} · {{ report.typeCode ? typeLabel(report.typeCode) : '全部类型' }}</span>
    </div>
    <small>{{ window.from ? window.from.slice(0, 10) + ' 至 ' + window.until?.slice(0, 10) + ' 零点前 · ' : '' }}{{ window.timezone }} · 核对时间 {{ workspaceTime(window.observedAt, window.timezone) }}</small>
    <div class="figures">
      <MetricValue label="按期合格交付率" :metric="report.delivery" unit="单" />
      <MetricValue label="首审通过率" :metric="report.firstPass" unit="单" />
      <MetricValue label="平均退回" :metric="report.rework" unit="单" />
    </div>
    <p>应交 {{ report.delivery.denominator }} 单 · 迟交已合格 {{ report.late }} 单 · <strong :class="{ warning: report.overdue }">逾期未合格 {{ report.overdue }} 单</strong> · 未到期未合格 {{ report.upcoming }} 单</p>
    <p>首审 {{ report.firstPass.denominator }} 单 · 累计退回 {{ report.rework.numerator }} 次 · 首审后仍在制 {{ report.inProgress }} 单</p>
    <details>
      <summary>如何计算 · 口径 v{{ report.delivery.version }}</summary>
      <p>按期合格交付率按截止时间归入本期，分母含本期尚未到期的非取消任务。最终通过稿须在截止前提交。逾期未合格包含待审核稿，审核通过后按该稿的实际提交时间重新判断。</p>
      <p>首审和返工按第一次审核发生时间归入本期，首次退回后重交仍算首审未通过。平均退回按该组任务截至核对时的全部退回次数除以首审单数，保留审核后取消的记录。</p>
    </details>
    <p v-if="most && !report.typeCode">退回次数最多的类型为 {{ most }}，每类 {{ report.byType[0]!.returns }} 次。</p>
    <div v-if="report.byType.length && !report.typeCode" class="types" aria-label="按资料类型筛选">
      <button v-for="group in report.byType" :key="group.typeCode" class="secondary" type="button" @click="emit('selectType', group.typeCode)">
        {{ typeLabel(group.typeCode) }} · 首审通过 {{ group.firstPassed }}/{{ group.reviewed }} · 退回 {{ group.returns }} 次
      </button>
    </div>
    <button v-if="report.typeCode" class="quiet" type="button" @click="emit('selectType', '')">恢复全部资料类型</button>
    <h4>{{ productionFocusLabels[report.focus] }} · 任务依据</h4>
    <p v-if="!evidence.items.length">当前范围没有对应的制作单。</p>
    <article v-for="row in evidence.items" :key="row.id">
      <div class="heading"><button type="button" class="quiet" :disabled="busy" @click="emit('open', row.id)">{{ row.title }}</button><span>{{ workOrderLabels[row.status] }}</span></div>
      <small>{{ typeLabel(row.typeCode) }} · {{ row.assigneeId ? report.assignees[row.assigneeId] || '制作人未命名' : '待分派' }} · {{ workspaceTime(row.dueAt, window.timezone) }} 截止</small>
      <p>{{ row.approvedSubmissionAt ? '通过稿提交于 ' + workspaceTime(row.approvedSubmissionAt, window.timezone) : '暂无合格稿' }}</p>
      <p v-if="row.firstReviewedAt">首审{{ row.firstPassed ? '通过' : '退回' }} · {{ workspaceTime(row.firstReviewedAt, window.timezone) }} · 共退回 {{ row.returns }} 次</p>
    </article>
    <UiPager v-if="evidence.page || evidence.hasMore" :model-value="evidence.page" :size="evidence.size" :count="evidence.items.length" :has-more="evidence.hasMore" @update:model-value="emit('page', $event)" />
  </div>
</template>

<style scoped>
.production, article { display: grid; grid-template-columns: minmax(0,1fr); gap: 10px; min-width: 0; overflow-wrap: anywhere; }
.heading, .types { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.heading { justify-content: space-between; }
.figures { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,150px),1fr)); gap: 10px; }
h3, h4, p { margin: 0; }
h3 { font-size: 17px; }
h4 { margin-top: 6px; }
p, small, span, summary, .secondary { font-size: 13px; line-height: 1.65; }
small, span { color: var(--muted); }
summary, .quiet { color: var(--accent); cursor: pointer; }
button { white-space: normal; text-align: left; max-width: 100%; }
.quiet { padding: 0; justify-self: start; font-weight: 600; }
.warning { color: #a43d25; }
article { border-top: 1px solid var(--line); padding-top: 10px; gap: 4px; }
</style>
