<script setup lang="ts">
import type { Metric } from '../types/api'

/** 只展示服务端核对的数值与分母，不用本页条数重算。 */
defineProps<{
  /** 展示名称。 */
  label: string
  /** 同一口径的指标值与无值原因。 */
  metric: Metric
  /** 分母单位。 */
  unit: string
}>()
/** 区分无样本、未计算与证据不足，未知原因一律不显示零。 */
const reasons: Record<string, string> = {
  NO_SAMPLE: '暂无样本', NO_REQUIRED: '无必需项', NOT_CALCULATED: '尚未计算', FAILED: '计算失败',
  NOT_CONNECTED: '渠道尚未接入', UNVERIFIED: '待核验', NOT_DUE: '尚未到截止', NO_BASELINE: '无对应基线', NO_SNAPSHOT: '无开放名单',
}
</script>

<template>
  <div class="metric" :data-metric="metric.key" :title="metric.key + ' · 口径 v' + metric.version">
    <span>{{ label }}</span>
    <strong v-if="metric.value != null">{{ metric.unit === 'COUNT' ? metric.value : metric.value.toFixed(1) }}{{ metric.unit === 'PERCENT' ? '%' : metric.unit === 'MEAN' ? ' 次/单' : unit }}</strong>
    <strong v-else class="unknown">{{ reasons[metric.reason ?? ''] ?? '暂无结果' }}</strong>
    <small v-if="metric.denominator != null && metric.numerator != null">{{ metric.numerator }}{{ metric.unit === 'MEAN' ? ' 次' : '' }} / {{ metric.denominator }} {{ unit }}</small>
    <progress v-if="metric.unit === 'PERCENT' && metric.value != null" :aria-label="label" :value="metric.value" max="100" />
  </div>
</template>

<style scoped>
.metric { font-variant-numeric: tabular-nums; display: grid; gap: 5px; align-content: start; min-width: 0; padding: 13px; background: var(--soft); border-radius: 10px; }
span, small { color: var(--muted); font-size: 13px; }
strong { color: var(--ink); font-size: 21px; overflow-wrap: anywhere; }
.unknown { font-size: 15px; }
progress { width: 100%; height: 6px; accent-color: var(--accent); }
</style>
