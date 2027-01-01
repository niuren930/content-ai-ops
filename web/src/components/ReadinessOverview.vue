<script setup lang="ts">
import { computed } from 'vue'
import type { ReadinessMetrics } from '../types/api'
import { workspaceTime } from '../api/time'
import MetricValue from './MetricValue.vue'

/** 在计划和问答中共享同一份服务端指标，不能用当前合格数量回填历史。 */
const props = defineProps<{
  /** 本次读取的覆盖与截止指标。 */
  metrics: ReadinessMetrics
  /** 是否限定为计划时区的本周。 */
  week?: boolean
  /** 截止留档页只显示历史基线。 */
  historyOnly?: boolean
  /** 过期批次必须标明时间效力。 */
  stale?: boolean
}>()
/** 按期指标时间与本批计算时刻分别标识。 */
const result = computed(() => props.week ? props.metrics.week : props.metrics.all)
</script>

<template>
  <div class="preparation" aria-label="准备指标">
    <div class="figures">
      <template v-if="!historyOnly">
        <MetricValue :label="stale ? '上次覆盖率' : '有效覆盖率'" :metric="metrics.coverage" unit="份" />
        <MetricValue :label="stale ? '上次准备率' : '渠道准备率'" :metric="metrics.readiness" unit="份" />
      </template>
      <MetricValue :label="week ? '本周按期准备率' : '按期准备率'" :metric="result.onTime" unit="份" />
    </div>
    <p v-if="!historyOnly && metrics.gapUnits.value != null">本批发放缺口 {{ metrics.gapItems.value }} 项 · {{ metrics.gapUnits.value }} 份，含合格待上架。</p>
    <p>{{ week ? '本周截止' : '首次启用基线' }} · 已到期 {{ result.due }} 项 · 未到期 {{ result.upcoming }} 项 · 待核验 {{ result.unverified }} 项 · 另增 {{ result.added }} 项</p>
    <p v-if="result.unverified" role="status">有到期项缺少截止证据，暂不计算整个范围的按期准备率。</p>
    <details>
      <summary>查看计算口径与时间</summary>
      <p>覆盖率按合格份数计算，渠道准备率按已就绪份数计算，均以本批必需份数为分母。按期准备率只看首次启用时的基线，在截止前已就绪的份数除以已到期的冻结目标份数。</p>
      <p v-if="result.window.from">{{ result.window.from.slice(0,10) }} 至 {{ result.window.until?.slice(0,10) }} 零点前</p>
      <p>核对时间 {{ workspaceTime(result.window.observedAt, result.window.timezone) }} · {{ result.window.timezone }} · 口径 v{{ result.onTime.version }}</p>
    </details>
  </div>
</template>

<style scoped>
.preparation { display: grid; gap: 8px; min-width: 0; }
.figures { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,145px),1fr)); gap: 9px; }
p, summary { font-size: 13px; line-height: 1.6; color: var(--muted); margin: 0; overflow-wrap: anywhere; }
summary { cursor: pointer; color: var(--accent); }
</style>
