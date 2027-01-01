<script setup lang="ts">
import { ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import type { MetricPeriod, ProductionFocus, ProductionReport } from '../types/api'
import { typeLabel } from '../constants/contentDictionary'
import { checkProduction } from './production'
import ProductionOverview from './ProductionOverview.vue'
import ProductionFilters from './ProductionFilters.vue'

/** 协作任务按需展开统计，离开后不保留人员和明细。 */
const props = defineProps<{
  /** 已授权接口。 */
  api: PlatformApi
  /** 当前空间。 */
  workspaceId: string
}>()
/** 仍通过现有制作单详情重新鉴权。 */
const emit = defineEmits<{ open: [id: string] }>()
/** 默认本周。 */
const period = ref<MetricPeriod>('THIS_WEEK')
/** 选择的证据队列。 */
const focus = ref<ProductionFocus>('DELIVERY')
/** 精确匹配派单类型。 */
const typeCode = ref('')
/** 明细页码。 */
const page = ref(0)
/** 同条件下的显式刷新。 */
const refresh = ref(0)
/** 仅持有当前有效响应。 */
const report = ref<ProductionReport>()
/** 加载失败允许重新读取。 */
const error = ref('')
watch([period, focus, typeCode], () => { page.value = 0 }, { flush: 'sync' })
watch([() => props.workspaceId, () => props.api, period, focus, typeCode, page, refresh], async (_, __, cancel) => {
  const job = new AbortController()
  cancel(() => job.abort())
  report.value = undefined
  error.value = ''
  const workspace = props.workspaceId
  const query = { period: period.value, focus: focus.value, typeCode: typeCode.value }
  const index = page.value
  try {
    const data = await props.api.productionReport(workspace, query, index, 10, job.signal)
    if (!job.signal.aborted) report.value = checkProduction(data, workspace, query, index)
  } catch (cause) { if (!job.signal.aborted) error.value = errorMessageOf(cause) }
}, { immediate: true })
</script>

<template>
  <section class="panel production-panel" aria-label="制作统计" :aria-busy="!report && !error">
    <ProductionFilters v-model:period="period" v-model:focus="focus" />
    <div class="inline-form">
      <button v-if="typeCode" class="secondary" @click="typeCode = ''">清除类型 · {{ typeLabel(typeCode) }}</button>
      <button type="button" class="quiet" @click="refresh++">刷新统计</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <ProductionOverview v-else-if="report" :report="report" @open="emit('open', $event)" @select-type="typeCode = $event" @page="page = $event" />
    <p v-else role="status">正在核对制作与审核记录…</p>
  </section>
</template>
<style scoped>
.production-panel { display: grid; gap: 12px; grid-template-columns: minmax(0,1fr); }
</style>
