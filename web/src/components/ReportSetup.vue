<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { ReportOption, ReportParameters } from '../types/reports'
import type { CoverageRun, MetricPeriod } from '../types/api'
import { collectPages } from '../api/pagination'
import { errorMessageOf } from '../api/feedback'
import { periodLabels } from './production'
import ContentCodeInput from './ContentCodeInput.vue'

/** 每次从问答或历史版本进入只预填范围，仍需手工预览。 */
const props = defineProps<{
  /** 已登录的业务接口。 */
  api: PlatformApi
  /** 本次查询所属空间。 */
  workspaceId: string
  /** 服务端允许的模板。 */
  options: ReportOption[]
  /** 已选版本或问答参数。 */
  initial?: ReportParameters
  /** 重新生成时锁定模板。 */
  regenerate: boolean
  /** 请求期间禁止调整。 */
  busy: boolean
}>()
/** 仅传递模板可以处理的条件。 */
const emit = defineEmits<{ preview: [params: ReportParameters] }>()
/** 首次进入只选模板，不代选业务对象。 */
const template = ref(props.initial?.template ?? props.options[0]?.key)
/** 当前模板支持的筛选项。 */
const option = computed(() => props.options.find(item => item.key === template.value))
/** 三种模板的用途。 */
const hints: Record<string, string> = {
  'core.readiness': '核对覆盖、渠道准备、按期情况与必需缺件。',
  'core.production': '核对应交、迟交、首审与返工，覆盖两组任务。',
  'core.usage': '核对开放名单、领取、下载和确认使用情况。',
}
/** 当前计划或清单。 */
const source = ref(props.initial?.sourceId ?? '')
/** 行业模板需要同时选择原始计划、批次和配置代次。 */
const industry = computed(() => !!option.value && !option.value.key.startsWith('core.'))
/** 读取到的批次按原计划和空间限定。 */
const runs = ref<CoverageRun[]>([])
/** 从计划入口或旧版重跑时保留指定批次。 */
const runId = ref(props.initial?.runId ?? '')
/** 同一批次可能包含不同配置的需求。 */
const bindings = ref<{ epoch: number, behavior: number }[]>([])
/** 未选择时不能发起预览。 */
const epoch = ref(props.initial?.bindingEpoch)
/** 读取批次期间保留其他表单输入。 */
const loadingRuns = ref(false)
/** 原始统计尚未核对时禁止预览。 */
const loadingInsights = ref(false)
/** 旧批次仍能预览，但必须标记时效。 */
const stale = ref(false)
/** 可选组织。 */
const unit = ref(props.initial?.unitId ?? '')
/** 制作窗口默认本周。 */
const period = ref<MetricPeriod>(props.initial?.period ?? 'THIS_WEEK')
/** 精确资料类型。 */
const code = ref(props.initial?.typeCode ?? '')
/** 默认仅汇总。 */
const details = ref(props.initial?.details ?? false)
/** 反馈处置统计需要单独勾选。 */
const feedback = ref(props.initial?.feedback ?? false)
/** 每次切换模板重新获取的授权选项。 */
const choices = ref<{ id: string, label: string }[]>([])
/** 请求中禁止继续提交。 */
const loading = ref(false)
/** 目录错误禁止悄悄放宽条件。 */
const error = ref('')
/** 仅重试读取。 */
const refresh = ref(0)
watch([option, refresh], async ([current], previous, cancel) => {
  if (previous?.[0] && previous[0] !== current) { source.value = unit.value = ''; feedback.value = false }
  let active = true
  cancel(() => { active = false })
  const { api, workspaceId: ws } = props
  choices.value = []
  error.value = ''
  loading.value = true
  try {
    const rows = current?.key === 'core.readiness' || industry.value
      ? (await collectPages((page, size) => api.listPlans(ws, page, size), row => row.id, () => active))
        .filter(row => row.workspaceId === ws).map(row => ({ id: row.id, label: row.title + ' · ' + row.audience + ' · ' + row.channel }))
      : current?.key === 'core.usage'
        ? (await collectPages((page, size) => api.listReleases(ws, '', page, size), row => row.id, () => active))
          .filter(row => row.workspaceId === ws).map(row => ({ id: row.id, label: row.revision.title + ' · 修订 ' + row.currentRevisionNo + ' · ' + row.revision.audience + ' · ' + row.revision.channel }))
        : current?.units ? (await collectPages((page, size) => api.units(ws, page, size), row => row.id, () => active))
          .filter(row => row.workspaceId === ws).map(row => ({ id: row.id, label: row.name })) : []
    if (active) choices.value = rows
  } catch (cause) { if (active) error.value = errorMessageOf(cause) }
  finally { if (active) loading.value = false }
}, { immediate: true })
/** 更换来源后清除上次选项，取消迟到的读取。 */
watch([source, option, refresh], async ([plan], previous, cancel) => {
  let active = true
  cancel(() => { active = false })
  runs.value = []
  loadingRuns.value = false
  if (previous?.length && (previous[0] !== plan || previous[1] !== option.value)) runId.value = ''
  if (!industry.value || !plan) return
  loadingRuns.value = true
  try {
    const ws = props.workspaceId
    const result = await collectPages((page, size) => props.api.listCoverageRuns(ws, plan, page, size), row => row.id, () => active)
    if (!active) return
    runs.value = result.filter(row => row.workspaceId === ws && row.planId === plan && row.status === 'COMPLETED' && row.inputWatermark?.industrySnapshots)
    if (!runId.value) runId.value = runs.value[0]?.id ?? ''
    else if (!runs.value.some(row => row.id === runId.value)) runId.value = ''
  } catch (cause) { if (active) error.value = errorMessageOf(cause) }
  finally { if (active) loadingRuns.value = false }
}, { immediate: true })
/** 按模板筛选确切的原始代次，不自动改用其他模板。 */
watch([runId, runs], async ([id], previous, cancel) => {
  let active = true
  cancel(() => { active = false })
  bindings.value = []
  stale.value = false
  loadingInsights.value = false
  if (previous?.length && previous[0] !== id) epoch.value = undefined
  if (!industry.value || !runs.value.some(row => row.id === id)) return
  loadingInsights.value = true
  try {
    const result = await props.api.industryInsights(props.workspaceId, source.value, id)
    if (!active) return
    if (result.runId !== id) throw new Error('覆盖批次不一致，请重新核对。')
    stale.value = result.stale
    bindings.value = result.snapshots.filter(s => s.policy.templates.some(t => t.key === template.value))
      .map(s => ({ epoch: s.epoch, behavior: s.behavior }))
    if (epoch.value && !bindings.value.some(row => row.epoch === epoch.value)) epoch.value = undefined
    else if (!epoch.value && bindings.value.length === 1) epoch.value = bindings.value[0].epoch
  } catch (cause) { if (active) error.value = errorMessageOf(cause) }
  finally { if (active) loadingInsights.value = false }
}, { immediate: true })
/** 预览不能省略行业限定条件，也不能混用上次来源的选项。 */
const valid = computed(() => !industry.value || (!loadingRuns.value && !loadingInsights.value && !!runId.value && bindings.value.some(row => row.epoch === epoch.value)))
/** 明细不影响原始汇总。 */
function preview() {
  if (!option.value || props.busy || loading.value || error.value || !valid.value) return
  if (template.value !== 'core.production' && !choices.value.some(row => row.id === source.value)) {
    error.value = '请选择当前空间内可见的计划或清单。'
    return
  }
  const common = { template: template.value, details: details.value, feedback: !!option.value.feedback && feedback.value }
  emit('preview', template.value === 'core.production'
    ? { ...common, period: period.value, typeCode: code.value || undefined, unitId: unit.value || undefined }
    : { ...common, sourceId: source.value, ...(industry.value ? { runId: runId.value, bindingEpoch: epoch.value } : {}) })
}
</script>

<template>
  <form class="panel setup" aria-label="报告条件" @submit.prevent="preview">
    <h2>{{ regenerate ? '重新生成' : '新建报告' }}</h2>
    <div class="templates" role="group" aria-label="报告模板">
      <button v-for="item in options" :key="item.key" type="button" class="secondary" :aria-pressed="template === item.key"
        :disabled="busy || (regenerate && template !== item.key)" @click="template = item.key">
        <strong>{{ item.title }}</strong><small>{{ hints[item.key] ?? '按已完成批次和行业配置核对必需需求、合格份数与缺件。' }}</small>
      </button>
    </div>
    <p v-if="error" role="alert">{{ error }} <button type="button" class="quiet" @click="refresh++">重读选项</button></p>
    <p v-else-if="loading" role="status">正在读取可选范围…</p>
    <p v-else-if="!option">当前身份没有这个模板的读取权限。</p>
    <fieldset v-else :disabled="busy">
      <template v-if="template === 'core.production'">
        <label>制作统计周期<select v-model="period"><option v-for="(label, key) in periodLabels" :key="key" :value="key">{{ label }}</option></select></label>
        <ContentCodeInput kind="type" label="资料类型（留空查全部）" optional v-model="code" />
        <label v-if="option.units">制作人所属单位<select v-model="unit"><option value="">全部组织</option><option v-for="row in choices" :key="row.id" :value="row.id">{{ row.label }}</option></select></label>
      </template>
      <template v-else>
        <label>{{ template !== 'core.usage' ? '内容计划' : '发放清单' }}<select v-model="source" required>
          <option disabled value="">请选择</option><option v-for="row in choices" :key="row.id" :value="row.id">{{ row.label }} · {{ row.id.slice(0, 8) }}</option>
        </select></label>
        <small v-if="!choices.length">{{ template !== 'core.usage' ? '请先创建计划并计算覆盖。' : '请先创建发放清单。' }}</small>
        <template v-else-if="industry">
          <p v-if="loadingRuns" role="status">正在读取覆盖批次…</p>
          <p v-else-if="source && !runs.length">该计划还没有行业统计，请先按行业需求计算覆盖。</p>
          <label v-else-if="source">原始覆盖批次<select v-model="runId" required>
            <option disabled value="">原批次不可用，请重新选择</option>
            <option v-for="run in runs" :key="run.id" :value="run.id">第 {{ run.runNumber }} 批 · 计划第 {{ run.planRevisionNo }} 版</option>
          </select></label>
          <p v-if="loadingInsights" role="status">正在读取原配置…</p>
          <label v-else-if="bindings.length">统计范围<select v-model="epoch" required>
            <option :value="undefined" disabled>选择配置代次</option>
            <option v-for="row in bindings" :key="row.epoch" :value="row.epoch">配置第 {{ row.epoch }} 版 · 规则 v{{ row.behavior }}</option>
          </select></label>
          <p v-else-if="runId && !loadingRuns">本批次没有该模板的统计，请选择其他批次。</p>
          <small v-if="stale">正在使用历史批次，报告会保留原始数字。</small>
          <small>按本配置全部必需需求汇总。明细包含原分组、缺件与排除原因。</small>
        </template>
        <small v-else>{{ template === 'core.readiness' ? '使用最近一次覆盖批次，按期准备以首次启用的基线为准。' : '使用清单当前修订。缺少开放名单时，人数和使用率显示未知。' }}</small>
      </template>
    </fieldset>
    <div class="actions">
      <label><input type="checkbox" v-model="details" :disabled="busy" />附业务明细</label>
      <label v-if="option?.feedback"><input type="checkbox" v-model="feedback" :disabled="busy" />附领取反馈处置统计</label>
      <button class="primary" type="submit" :disabled="busy || loading || !!error || !option || !valid || (template !== 'core.production' && !source)">预览报告</button>
    </div>
  </form>
</template>

<style scoped>
.setup { display: grid; gap: 20px; min-width: 0; }
h2, p { margin: 0; }
.templates, fieldset { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,200px),1fr)); gap: 12px; align-items: start; min-width: 0; border: 0; padding: 0; margin: 0; }
.templates button { text-align: left; display: grid; gap: 7px; padding: 16px; white-space: normal; align-self: stretch; justify-content: start; }
.templates button[aria-pressed=true] { border-color: var(--accent); color: var(--accent); background: var(--soft); box-shadow: inset 0 0 0 1px var(--accent); }
small { color: var(--muted); font-size: 13px; line-height: 1.6; align-self: center; }
label, select { min-width: 0; max-width: 100%; }
.actions, .actions label { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.actions input { width: auto; }
.actions button { margin-left: auto; }
</style>
