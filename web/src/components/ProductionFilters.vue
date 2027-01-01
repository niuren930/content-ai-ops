<script setup lang="ts">
import type { ProductionFocus, MetricPeriod } from '../types/api'
import { productionFocusLabels, periodLabels } from './production'

/** 日期按工作空间时区计算；明细范围独立于指标分母。 */
const period = defineModel<MetricPeriod>('period', { required: true })
/** 用户明确选择要核对的任务依据。 */
const focus = defineModel<ProductionFocus>('focus', { required: true })
</script>

<template>
  <div class="production-filters">
    <label>制作统计周期<select v-model="period"><option v-for="(label, key) in periodLabels" :key="key" :value="key">{{ label }}</option></select></label>
    <label>任务依据<select v-model="focus"><option v-for="(label, key) in productionFocusLabels" :key="key" :value="key">{{ label }}</option></select></label>
  </div>
</template>
<style scoped>
.production-filters { display: flex; gap: 12px; flex-wrap: wrap; }
label { flex: 1 1 160px; min-width: 0; }
select { width: 100%; min-width: 0; }
</style>
