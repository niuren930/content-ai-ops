<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { ApiError } from '../api/client'
import { errorMessageOf } from '../api/feedback'
import { workspaceTime } from '../api/time'
import { reasonLabels } from '../constants/coverageReasons'
import type { CoverageRun } from '../types/api'
import type { IndustryAnswer, IndustryQuery, IndustryInsights, IndustrySnapshot } from '../types/insights'
import type { ReportParameters } from '../types/reports'
import MetricValue from './MetricValue.vue'

/** 计划、批次历史与工作空间问答共用已冻结的指标和原需求证据。 */
const props = defineProps<{
  /** 当前登录会话。 */
  api: PlatformApi
  /** 已获准读取的批次。 */
  run: CoverageRun
  /** 计划重新读取后即使仍是同一批次，也要同步最新过时标记。 */
  stale?: boolean
  /** 只在用户展开时读取历史或追问。 */
  collapsed?: boolean
  /** 宿主请求进行中时禁止切换页面。 */
  busy: boolean
}>()
/** 只传递报告参数，用户仍需在报告中心预览和确认。 */
const emit = defineEmits<{ prepareReport: [parameters: ReportParameters] }>()
/** 是否展开行业统计。 */
const open = ref(!props.collapsed)
/** 读取与失败状态只属于当前批次。 */
const loading = ref(false)
/** 页面不把读取失败误报为没有缺件。 */
const error = ref('')
/** 服务器已计算的结果。 */
const data = ref<IndustryInsights>()
/** 只向当前仍有权新建报告的成员显示入口。 */
const available = ref<string[]>([])
/** 仅重新查询原批次。 */
const retry = ref(0)
/** 用户选择的行业配置。 */
const selected = ref(0)
/** 用户选择的分组，默认展示整份汇总。 */
const group = ref(-1)
/** 指标切换时恢复完整范围。 */
watch(selected, () => { group.value = -1 })
watch(() => props.run.id, () => { open.value = !props.collapsed })
watch([open, () => props.run.id, () => props.run.workspaceId, () => props.stale, retry], async (_, __, cancel) => {
  let active = true
  cancel(() => { active = false })
  data.value = undefined
  available.value = []
  selected.value = 0
  group.value = -1
  error.value = ''
  loading.value = false
  const { id, planId, workspaceId } = props.run
  if (!open.value) return
  loading.value = true
  try {
    const result = await props.api.industryInsights(workspaceId, planId, id)
    if (!active) return
    if (result.runId !== id) throw new Error('批次已变化，请重新读取。')
    data.value = { ...result, stale: result.stale || !!props.stale }
    if (result.snapshots.some(s => s.policy.templates.length)) {
      const choices = await props.api.reports(workspaceId).templates()
      if (active) available.value = choices.map(item => item.key)
    }
  } catch (cause) {
    if (active) { data.value = undefined; error.value = errorMessageOf(cause) }
  } finally { if (active) loading.value = false }
}, { immediate: true })
/** 按代次独立查看，不合并两份口径。 */
const snapshot = computed(() => data.value?.snapshots[selected.value])
/** 显示服务端的原始分子分母。 */
const metrics = computed(() => snapshot.value?.groups[group.value]?.metrics ?? snapshot.value?.totals ?? [])
/** 只展示贡献当前分组的需求，缺件排在待上架之前。 */
const rows = computed(() => {
  const sets = snapshot.value?.groups ?? []
  const ids = new Set(sets[group.value]?.revisionIds ?? sets.flatMap(row => row.revisionIds))
  return data.value?.evidence.filter(line => ids.has(line.revisionId)).sort((a, b) => b.missing - a.missing || b.pending - a.pending) ?? []
})
/** 工具答案不跨分组、批次或身份复用。 */
const answer = ref<IndustryAnswer>()
/** 明确区分没有匹配与查询失败。 */
const queryError = ref('')
/** 限制同时发起一个查询。 */
const asking = ref(false)
/** 即使切回同一分组也不能采用上一次的迟到结果。 */
let generation = 0
onBeforeUnmount(() => { generation++ })
watch([snapshot, group, open], () => {
  generation++
  answer.value = undefined
  asking.value = false
  queryError.value = ''
})
/** 仅对仍在当前授权结果中的证据显示标题。 */
const matches = computed(() => rows.value.filter(row => answer.value?.revisionIds.includes(row.revisionId)))
/** 受控追问，宿主独立校验权限、时效和返回引用。 */
async function ask(key: string, status: IndustryQuery['status']) {
  const current = snapshot.value
  if (!current || data.value?.stale || asking.value || props.busy) return
  const turn = ++generation
  const { workspaceId, planId, id } = props.run
  asking.value = true
  queryError.value = ''
  answer.value = undefined
  try {
    const result = await props.api.queryIndustry(workspaceId, planId, id, { key, epoch: current.epoch, status, ...(group.value >= 0 ? { group: group.value } : {}) })
    if (turn !== generation) return
    if (result.runId !== id || result.epoch !== current.epoch || result.behavior !== current.behavior || result.key !== key || result.status !== status
      || !result.revisionIds.every(revision => rows.value.some(row => row.revisionId === revision))) throw new Error('行业查询证据与当前范围不一致，请重新读取。')
    answer.value = result
  } catch (cause) {
    if (turn !== generation) return
    if (cause instanceof ApiError && [401, 403, 404, 409].includes(cause.status)) {
      data.value = undefined
      error.value = errorMessageOf(cause)
    } else queryError.value = errorMessageOf(cause)
  } finally { if (turn === generation) asking.value = false }
}
/** 缺省条件与字符串值分开，不用占位符参与实际分组。 */
function label(row: IndustrySnapshot, values: Record<string, string>) {
  return Object.entries(row.policy.dimensions).map(([key, name]) => name + ' ' + (values[key] ?? '未指定')).join(' · ')
}
</script>

<template>
  <section class="industry-insights" aria-label="行业统计">
    <button class="quiet" type="button" :aria-expanded="open" @click="open = !open">{{ open ? '收起行业统计' : '查看行业统计' }} · 第 {{ run.runNumber }} 批</button>
    <template v-if="open">
      <p v-if="loading" role="status">正在核对原批次…</p>
      <p v-else-if="error" role="alert">{{ error }} <button type="button" class="quiet" @click="retry++">重试</button></p>
      <template v-else-if="data && snapshot">
        <header>
          <strong>{{ snapshot.name }} · 规则 v{{ snapshot.behavior }} · 配置第 {{ snapshot.epoch }} 版</strong>
          <label v-if="data.snapshots.length > 1">行业配置<select v-model="selected">
            <option v-for="(row, index) in data.snapshots" :key="row.module + row.epoch" :value="index">{{ row.name }} · 配置第 {{ row.epoch }} 版</option>
          </select></label>
        </header>
        <p v-if="data.stale" class="notice" role="status">历史数据，仅供复核。需了解当前情况时请重新计算覆盖。</p>
        <label v-if="snapshot.groups.length > 1">按条件查看<select v-model="group">
          <option :value="-1">本配置全部必需需求</option>
          <option v-for="(row, index) in snapshot.groups" :key="index" :value="index">{{ label(snapshot, row.values) }}</option>
        </select></label>
        <p v-else-if="snapshot.groups.length">{{ label(snapshot, snapshot.groups[0].values) || '本配置全部必需需求' }}</p>
        <p v-else>本配置没有必需需求，可选项不计入统计。</p>
        <div class="figures">
          <MetricValue v-for="(metric, index) in metrics" :key="metric.key" :metric="metric"
            :label="snapshot.policy.formulas[index].label" :unit="snapshot.policy.formulas[index].unit" />
        </div>
        <template v-if="!data.stale">
          <div v-for="tool in snapshot.policy.tools" :key="tool.key" class="query">
            <span>{{ tool.description }}</span>
            <button type="button" class="quiet" :disabled="busy || asking" @click="ask(tool.key, 'MISSING')">哪些还缺资料？</button>
            <button type="button" class="quiet" :disabled="busy || asking" @click="ask(tool.key, 'PENDING')">哪些待上架？</button>
          </div>
          <p v-if="queryError" role="alert">{{ queryError }}</p>
          <div v-if="answer" class="answer" role="status">
            <strong>{{ answer.status === 'MISSING' ? '缺少资料' : '待上架' }} · 第 {{ run.runNumber }} 批</strong>
            <p v-if="!matches.length">当前范围没有符合条件的必需需求。</p>
            <p v-for="line in matches" :key="line.revisionId">{{ line.title }} · {{ answer.status === 'MISSING' ? line.missing : line.pending }} 份 · 需求修订 {{ line.revisionId.slice(0, 8) }}</p>
            <p v-if="answer.more">仅展示前 {{ matches.length }} 项，请展开下方明细核对全部需求。</p>
          </div>
        </template>
        <details :key="selected + '/' + group">
          <summary>核对 {{ rows.length }} 项需求与排除原因</summary>
          <p>{{ workspaceTime(data.asOf, data.timezone) }} · {{ data.timezone }} · 计划第 {{ data.planRevision }} 版 · 输入水位 {{ data.inputEpoch }}</p>
          <p>比例按必需份数汇总。复用同一版本时，每条需求分别计算合格份数，入选版本数只计一次。</p>
          <article v-for="line in rows" :key="line.revisionId">
            <strong>{{ line.title }}</strong> · {{ line.typeCode }}
            <p>需要 {{ line.required }} 份 · 合格 {{ line.eligible }} 份 · 缺件 {{ line.missing }} 份 · 待上架 {{ line.pending }} 份 · 就绪 {{ line.ready }} 份</p>
            <p v-if="line.exclusions.length">{{ line.exclusions.map(e => (reasonLabels[e.reason] ?? e.reason) + ' × ' + e.count).join('、') }}</p>
            <small>需求修订 {{ line.revisionId }}</small>
          </article>
        </details>
        <button v-for="template in snapshot.policy.templates.filter(t => available.includes(t.key))" :key="template.key" class="secondary" type="button" :disabled="busy"
          @click="emit('prepareReport', { template: template.key, sourceId: run.planId, runId: run.id, bindingEpoch: snapshot.epoch, details: true, feedback: false })">
          准备{{ template.title }}{{ group >= 0 ? '（本配置全部分组）' : '' }}
        </button>
      </template>
      <p v-else>本批没有行业统计记录。</p>
    </template>
  </section>
</template>

<style scoped>
.industry-insights { width: 100%; min-width: 0; display: grid; gap: 11px; padding-block: 12px; overflow-wrap: anywhere; font-size: 14px; line-height: 1.6; }
.query { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.answer { border-left: 3px solid var(--accent); padding: 10px 12px; background: var(--soft); }
header { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; justify-content: space-between; color: var(--ink); }
.figures { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); gap: 9px; }
@media (max-width: 880px) { .figures { grid-template-columns: repeat(2,minmax(0,1fr)); } }
button { justify-self: start; max-width: 100%; }
select, label, details { min-width: 0; max-width: 100%; }
summary { color: var(--accent); cursor: pointer; }
p, small { color: var(--muted); margin: 0; }
article { border-top: 1px solid var(--line); padding: 9px 0; margin-top: 8px; }
</style>
