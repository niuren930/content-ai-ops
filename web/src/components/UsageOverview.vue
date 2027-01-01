<script setup lang="ts">
import { computed } from 'vue'
import { workspaceTime } from '../api/time'
import type { UsageReport } from '../types/api'
import MetricValue from './MetricValue.vue'

/** 区分整包完成和至少一次使用。无名单时不推测分母。 */
const props = defineProps<{
  /** 单次快照，包含去重后的单项人数。 */
  report: UsageReport
  /** 以清单时区解释捕获时间。 */
  timezone: string
  /** 只展示没有明确使用确认的内容项，保留总体分母。 */
  unused?: boolean
}>()
/** 未确认不推断为实际未使用。 */
const items = computed(() => props.report.items.filter(row => !props.unused || row.confirmed === 0))
</script>

<template>
  <div class="usage" role="region" aria-label="清单使用指标">
    <div class="figures">
      <MetricValue label="至少领取一项" :metric="report.claimRate" unit="人" />
      <MetricValue label="至少确认一项" :metric="report.useRate" unit="人" />
    </div>
    <p v-if="!report.capturedAt">没有开放时的应领名单，无法计算使用情况。</p>
    <template v-else>
      <p>下载过 {{ report.downloaded }} 人 · 领齐 {{ report.complete }} 人 · 整包确认 {{ report.allConfirmed }} 人</p>
      <small>第 {{ report.revisionNo }} 版 · 名单冻结于 {{ workspaceTime(report.capturedAt, timezone) }}</small>
      <small>核对时间 {{ workspaceTime(report.observedAt, timezone) }} · {{ timezone }} · 口径 v{{ report.useRate.version }}</small>
      <p>按开放时的应领成员去重，保留后续失效记录。下载和确认分开统计，未确认的内容可能已在线下使用。</p>
      <p v-if="!report.claimRate.denominator">该清单开放时没有应领成员。</p>
      <p v-else-if="!items.length">每个内容项都有人确认使用。</p>
      <article v-for="row in items" :key="row.itemId">
        <strong>{{ row.title }}</strong>
        <small>领取 {{ row.claimed }} 人 · 下载 {{ row.downloaded }} 人 · 确认 {{ row.confirmed }} 人</small>
      </article>
    </template>
  </div>
</template>
<style scoped>
.usage, article { display: grid; gap: 8px; grid-template-columns: minmax(0,1fr); overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.figures { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,160px),1fr)); gap: 10px; }
p, small { color: var(--muted); font-size: 13px; margin: 0; line-height: 1.6; }
article { padding-top: 10px; border-top: 1px solid var(--line); }
</style>
