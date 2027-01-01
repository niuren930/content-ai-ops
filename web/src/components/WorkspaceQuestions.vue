<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { scanConfigKey } from '../composables/useScanner'
import { collectPages } from '../api/pagination'
import { workspaceTime } from '../api/time'
import { ApiError } from '../api/client'
import { typeLabel } from '../constants/contentDictionary'
import { errorMessageOf } from '../api/feedback'
import { reasonLabels } from '../constants/coverageReasons'
import type { ReportParameters } from '../types/reports'
import type { PlatformApi } from '../api/platform'
import MetricValue from './MetricValue.vue'
import ProductionOverview from './ProductionOverview.vue'
import ProductionFilters from './ProductionFilters.vue'
import IndustryInsights from './IndustryInsights.vue'
import ReadinessOverview from './ReadinessOverview.vue'
import UsageOverview from './UsageOverview.vue'
import { checkProduction, checkUsage } from './production'
import type { FeedbackSummary, MetricPeriod, ProductionFocus, ProductionReport, UsageReport, CoverageView, InboxNotice, KnowledgeAnswer, KnowledgeReference, KnowledgeSource, PageResult, Plan, ReleaseView, UnitProgress, WorkspacePermission } from '../types/api'
import { interpretScope, type Topic } from './questionScope'
import UiIcon from './UiIcon.vue'
import UiPager from './UiPager.vue'

/** 查询只在当前身份和空间内有效。 */
const props = defineProps<{
  /** 业务请求统一从现有会话发起。 */
  api: PlatformApi
  /** 当前空间。 */
  workspaceId: string
  /** 展示范围。 */
  name: string
  /** 回答中的时间按空间时区显示。 */
  timezone: string
  /** 只提供有效权限对应的问题。 */
  permissions: WorkspacePermission[]
  /** 清单与领取记录都能全空间读取时才展示。 */
  showTargets: boolean
  /** 其他页面正在写入时禁止跳转。 */
  busy: boolean
}>()
/** 仅跳转到原有业务页面。 */
const emit = defineEmits<{ prepareReport: [parameters: ReportParameters], visit: [target: { page: 'assets' | 'planning' | 'distribution' | 'feedback', id: string, versionId?: string, period?: number }], openOrder: [id: string] }>()

/** 入口根据当前权限裁剪，后端仍会独立核验。 */
const options = computed(() => {
  const has = (permission: WorkspacePermission) => props.permissions.includes(permission)
  const rows: { key: Topic, label: string, example: string }[] = []
  if (has('ASSET_READ') && has('FILE_READ')) rows.push({ key: 'document', label: '查正式版', example: '设备更换滤网前需要做哪些准备？' })
  if (has('PLAN_READ')) rows.push({ key: 'gaps', label: '查缺件', example: '计划中还缺哪些必需资料？' })
  if (has('RELEASE_READ') && has('CLAIM_READ') && props.showTargets) rows.push({ key: 'units', label: '查领取', example: '哪些单位还没有人领齐？' })
  if (has('ASSET_READ') && has('ASSET_PUBLISH')) rows.push({ key: 'expiry', label: '查到期', example: '未来七天哪些正式版即将到期？' })
  if (has('WORK_ORDER_READ')) rows.push({ key: 'production', label: '查制作', example: '本周制作交付情况如何？' })
  if (has('FEEDBACK_READ')) rows.push({ key: 'feedback', label: '查反馈', example: '近 30 天哪类反馈最多？' })
  return rows
})
/** 跨页仅保留到用户关闭本次窗口。 */
const dialog = ref<HTMLDialogElement>()
/** 当前待确认的问题。 */
const question = ref('')
/** 用户明确选择查正式版后，正文中的到期或领取词仍按资料内容处理。 */
const documentOnly = ref(false)
/** 当前确认的查询工具。 */
const topic = ref<Topic>('document')
/** 计划或清单必须显式选择。 */
const target = ref('')
/** 当前可见的计划选项。 */
const plans = ref<Plan[]>([])
/** 仅查询已经开放过的清单。 */
const releases = ref<ReleaseView[]>([])
/** 制作窗口和依据条件，使用业务时间而非设备日期。 */
const period = ref<MetricPeriod>('THIS_WEEK')
/** 明细队列独立于统计分母。 */
const focus = ref<ProductionFocus>('DELIVERY')
/** 反馈按登记自然日计算。 */
const days = ref(30)
/** 只按本周的基线截止时刻计算历史准备率。 */
const week = ref(false)
/** 整包单位进度与个人使用率分开核对。 */
const usageMode = ref(false)
/** 只展开没有明确确认的清单项。 */
const unused = ref(false)
/** 当前制作报告。 */
const production = ref<ProductionReport>()
/** 当前反馈快照。 */
const feedback = ref<FeedbackSummary>()
/** 当前修订的使用统计。 */
const usage = ref<UsageReport>()
/** 同一清单可切换代表和全员口径。 */
const everyone = ref(false)
/** 清单上区分领取和实际确认。 */
const confirmation = ref(false)
/** 明确限定为七天、四十八小时或已到期。 */
const deadline = ref<'EXPIRING' | 'EXPIRING_SOON' | 'EXPIRED'>('EXPIRING')
/** 当前计划的明细条件只适用于本次覆盖查询。 */
const pendingListing = ref(false)
/** 仅在用户选定的资料类型内查看必需项，不改变全计划统计。 */
const typeCode = ref('')
/** 窗口内保留单份来源的定位条件，不保留旧引文或标题。 */
const reference = ref<KnowledgeReference>()
/** 显示所选版本号和附件标识前缀，不复制旧文件名。 */
const sourceHint = ref('')
/** 回到问题框继续输入，尤其避免窄屏用户重新寻找表单。 */
const input = ref<HTMLInputElement>()
/** 上一轮已核对的业务条件，含覆盖批次，不含结果与人员信息。 */
const previous = ref<{ run?: string, number?: number, types?: string[] }>()
/** 识别到互相冲突或超出支持范围的条件时，请用户重新选择。 */
const clarification = ref('')
/** 每次打开均默认只检索原文。 */
const useModel = ref(false)
/** 按次允许将本次问题交给独立的本机向量模型，改问和追问均清除。 */
const hybrid = ref(false)
/** 查询来源独立于问答选段，可以只用向量检索而不启用选段模型。 */
const retrievalLabels: Record<KnowledgeAnswer['retrieval'], string> = {
  LITERAL: '按原文匹配', HYBRID: '已合并原文和语义检索，近义结果请核对原件',
  NOT_READY: '当前范围没有就绪的语义索引，已按原文查询',
  UNAVAILABLE: '本机向量服务暂不可用，已按原文查询', LIMIT: '本小时语义查询额度已用完，已按原文查询',
}
/** 服务能力标签不授权读取文件。 */
const configuration = inject(scanConfigKey, null)
/** 请求和窗口生命周期绑定。 */
let controller: AbortController | undefined
/** 当前页码及每页记录数。 */
const page = ref(0)
/** 单位与到期明细按十行分页。 */
const pageSize = 10
/** 清单和计划选项载入时不可提交。 */
const loading = ref(false)
/** 正在等待业务结果。 */
const pending = ref(false)
/** 当前请求错误只在本次窗口内展示。 */
const error = ref('')
/** 引文、覆盖、单位和期限只保留当前查询的一种结果。 */
const answer = ref<KnowledgeAnswer>()
const coverage = ref<CoverageView>()
const units = ref<UnitProgress>()
const deadlines = ref<PageResult<InboxNotice>>()
/** 只在当前批次的必需需求中筛选，旧类型消失时不能展开全部明细。 */
const missing = computed(() => coverage.value?.lines.filter(item => item.required && (!typeCode.value || item.typeCode === typeCode.value)
  && (pendingListing.value ? item.pendingListingQuantity : item.missingQuantity) > 0) ?? [])
/** 本次有权读取的类型，按编码去重。 */
const types = computed(() => [...new Set(coverage.value?.lines.filter(item => item.required && item.typeCode).map(item => item.typeCode))])
/** 新批次须直观提示，避免误将两次的差异归因于追加的条件。 */
const changedRun = ref<number>()
/** 与消息中心共用截止阶段和服务端时钟。 */
const deadlineLabel = computed(() => deadline.value === 'EXPIRED' ? '已到期' : deadline.value === 'EXPIRING_SOON' ? '未来 48 小时内到期' : '未来 7 天内到期')
/** 单位名的服务端筛选与汇总使用同一个口径。 */
const unitFilter = computed(() => confirmation.value ? (everyone.value ? 'NOT_ALL_CONFIRMED' : 'NO_CONFIRMATION') : (everyone.value ? 'INCOMPLETE' : 'NO_RECIPIENT'))
/** 代表要求同一人领齐整包，全员要求开放时每位应领成员都领齐。 */
const missingUnits = computed(() => {
  const counts = units.value?.counts
  if (!counts) return 0
  const done = confirmation.value ? (everyone.value ? counts.allConfirmed : counts.confirmed) : (everyone.value ? counts.allComplete : counts.complete)
  return counts.expected - done
})
/** 不把过期、未授权模型或证据不足表述为可靠结论。 */
const labels: Record<KnowledgeAnswer['mode'], string> = {
  MATCH: '找到以下正式版原文', MODEL: '本机模型选出的相关原文', NO_ANSWER: '未找到可核实的答案',
  FALLBACK: '模型暂不可用，以下为原文匹配', NO_PERMISSION: '没有可供模型处理的片段，以下为原文匹配', QUOTA: '本小时模型额度已用完，以下为原文匹配',
}
/** 切换时清掉旧的授权结果，异步请求即使晚到也无法写入。 */
function resetResult() {
  controller?.abort()
  pending.value = loading.value = false
  changedRun.value = undefined
  production.value = feedback.value = usage.value = undefined
  answer.value = coverage.value = units.value = deadlines.value = undefined
  error.value = ''
  page.value = 0
}
/** 打开窗口不会发出正文或模型请求。 */
function show() {
  topic.value = options.value[0]!.key
  dialog.value?.showModal()
  if (topic.value === 'units' || topic.value === 'gaps') void loadOptions()
}
/** 关闭和切换身份后不能恢复之前的名称与聊天内容。 */
function clear() {
  resetResult()
  question.value = target.value = typeCode.value = sourceHint.value = clarification.value = ''
  documentOnly.value = false
  reference.value = previous.value = undefined
  period.value = 'THIS_WEEK'
  focus.value = 'DELIVERY'
  days.value = 30
  week.value = usageMode.value = unused.value = false
  deadline.value = 'EXPIRING'
  hybrid.value = useModel.value = everyone.value = confirmation.value = pendingListing.value = false
  releases.value = []
  plans.value = []
}
/** 按所选业务范围分页获取选项，不能默认挑第一项。 */
async function loadOptions() {
  resetResult()
  const job = new AbortController()
  controller = job
  const active = () => !job.signal.aborted
  const { api, workspaceId } = props
  loading.value = true
  try {
    if (topic.value === 'gaps') {
      const rows = await collectPages((p, n) => api.listPlans(workspaceId, p, n), item => item.id, active)
      if (active()) plans.value = rows.filter(row => row.workspaceId === workspaceId)
    } else if (topic.value === 'units') {
      const rows = await collectPages((p, n) => api.listReleases(workspaceId, '', p, n), item => item.id, active)
      if (active()) releases.value = rows.filter(row => row.workspaceId === workspaceId && ['OPEN', 'CLOSED', 'INVALIDATED'].includes(row.status))
    }
  } catch (cause) { if (active()) error.value = errorMessageOf(cause) }
  finally { if (active()) loading.value = false }
}
/** 快捷问题只带入条件，仍须本人提交。 */
function choose(key: Topic, example?: string) {
  clear()
  topic.value = key
  documentOnly.value = key === 'document'
  question.value = example ?? ''
  if (key === 'units' || key === 'gaps') void loadOptions()
}
/** 回到问题框，快捷条件只预填，不发起查询或模型请求。 */
function focusQuestion() {
  void nextTick(() => { input.value?.focus(); input.value?.select() })
}
/** 手动指定正文查询时保留输入，其他快捷问题带入示例及默认条件。 */
function chooseExample(key: Topic, example: string) {
  choose(key, key === 'document' && question.value.trim() ? question.value : example)
  focusQuestion()
}
/** 放弃前次选择，允许用户重新输入独立问题。 */
function startOver() {
  clear()
  topic.value = options.value[0]!.key
  if (topic.value === 'units' || topic.value === 'gaps') void loadOptions()
  focusQuestion()
}
/** 引文内容立即丢弃。只保留该文件与版本的定位，模型选择重新确认。 */
function askSource(item: KnowledgeSource) {
  const { assetId, versionId, fileId, revision } = item
  choose('document')
  reference.value = { assetId, versionId, fileId, revision }
  sourceHint.value = '版本 ' + item.versionNumber + ' · 附件 ' + item.fileId.slice(0, 8)
  focusQuestion()
}
/** 业务追问保留上轮明确选定的对象，切换主题或主动重置才放弃。 */
function interpret() {
  if (!loading.value) resetResult()
  hybrid.value = useModel.value = false
  clarification.value = ''
  if (documentOnly.value) return
  const value = question.value
  const scope = interpretScope(value, previous.value ? topic.value : undefined)
  if (scope.clarification) { clarification.value = scope.clarification; return }
  if (scope.topic && !options.value.some(row => row.key === scope.topic)) {
    clarification.value = '当前没有这类业务查询入口，请选择下方可用范围。'
    return
  }
  if (scope.topic && scope.topic !== topic.value) choose(scope.topic, value)
  if (scope.topic === 'expiry' && scope.deadline) deadline.value = scope.deadline
  if (scope.topic === 'production') {
    period.value = scope.period ?? period.value
    focus.value = scope.focus ?? focus.value
  }
  if (scope.topic === 'feedback') days.value = scope.days ?? days.value
  if (scope.topic === 'units') {
    usageMode.value = !!scope.usage
    unused.value = !!scope.unused
    everyone.value = scope.everyone ?? everyone.value
    confirmation.value = scope.confirmation ?? confirmation.value
  }
  if (scope.topic === 'gaps') {
    week.value = scope.week ?? week.value
    pendingListing.value = scope.pendingListing ?? pendingListing.value
  }
  if ((topic.value === 'gaps' || topic.value === 'production') && previous.value && /只看|仅看|只查|上一类|这类|全部类型/.test(value)) {
    const named = previous.value.types?.filter(code => value.includes(typeLabel(code).split('（')[0]!) || value.includes(code)) ?? []
    if (/全部类型/.test(value)) typeCode.value = ''
    else if (named.length === 1) typeCode.value = named[0]!
    else if (named.length > 1 || (!(/上一类|这类/.test(value) && typeCode.value) && !/^(只看|仅看|只查)(缺件|缺口|待上架|未上架|逾期|返工|首审|迟交|本周|上周)[？?]?$/.test(value))) {
      clarification.value = '请从上次结果的资料类型中选择一项。'
    }
  }
  if (!scope.topic && previous.value && value.trim() && !((topic.value === 'gaps' || topic.value === 'production') && /只看|仅看|只查|上一类|这类|全部类型/.test(value))) {
    clarification.value = '无法确定追问条件，请使用下方选项，或点击「新问题」。'
  }
  if (!scope.topic && !previous.value && !target.value && !value.trim() && options.value[0]?.key === 'document' && topic.value !== 'document') {
    clear()
    topic.value = 'document'
  }
}
/** 必需项明细按选定类型重查，汇总保留全计划口径。 */
function askType(code: string) {
  clarification.value = ''
  typeCode.value = code
  question.value = topic.value === 'production' ? (code ? '只看' + typeLabel(code) : '全部类型') : !code ? '查看计划全部类型' : pendingListing.value ? '同一计划中这类资料还有哪些待上架？' : '同一计划中这类资料还缺哪些？'
  resetResult()
  focusQuestion()
}
/** 快捷条件与手动输入走相同的解释路径。 */
function follow(value: string) {
  question.value = value
  interpret()
  focusQuestion()
}
/** 仅当前选择有效时才允许提交，切换条件使旧结果立即失效。 */
const ready = computed(() => !clarification.value && !loading.value && !pending.value && options.value.some(item => item.key === topic.value)
  && (topic.value === 'document' ? !!question.value.trim() && [...question.value.trim()].length <= 128
    : topic.value === 'gaps' ? plans.value.some(row => row.id === target.value)
      : topic.value === 'units' ? releases.value.some(row => row.id === target.value) : true))
watch(target, () => {
  previous.value = undefined
  typeCode.value = ''
  if (!loading.value) resetResult()
}, { flush: 'sync' })
watch([everyone, confirmation, deadline, pendingListing, typeCode, useModel, hybrid, period, focus, days, week, usageMode, unused], () => { if (!loading.value) resetResult() }, { flush: 'sync' })
/** 手动更改互斥口径时，清掉可能冲突的文字，保留选定的业务对象。 */
function correctScope() {
  question.value = clarification.value = ''
}
/** 业务数字直接取原接口，用户问题不会送给业务报表。 */
async function submit(index = 0) {
  if (!ready.value) return
  const model = useModel.value && configuration?.value?.metadataMode === 'MODEL'
  const semantic = hybrid.value && configuration?.value?.embeddingEnabled === true
  hybrid.value = useModel.value = false
  resetResult()
  const job = new AbortController()
  controller = job
  const { api, workspaceId } = props
  pending.value = true
  page.value = index
  try {
    if (topic.value === 'document') {
      const scope = reference.value
      const args = [workspaceId, question.value.trim(), model, job.signal] as const
      const data = semantic ? await api.askLibrary(...args, scope, true) : scope ? await api.askLibrary(...args, scope) : await api.askLibrary(...args)
      if (job.signal.aborted) return
      if (scope && data.citations.some(item => item.assetId !== scope.assetId || item.versionId !== scope.versionId || item.fileId !== scope.fileId || item.revision !== scope.revision)) {
        throw new Error('返回的引文与选定来源不符，请重新查询。')
      }
      answer.value = data
    } else if (topic.value === 'gaps') {
      const data = await api.getCoverage(workspaceId, target.value)
      if (job.signal.aborted) return
      if (data.plan.workspaceId !== workspaceId || data.plan.id !== target.value || (data.run && (data.run.workspaceId !== workspaceId || data.run.planId !== target.value))) throw new Error('覆盖结果与所选计划不符')
      if (previous.value?.run && previous.value.run !== data.run?.id) changedRun.value = previous.value.number
      coverage.value = { ...data, stale: data.stale || (!!data.run && data.run.planRevisionNo !== data.plan.revisionNo) }
      previous.value = { run: data.run?.id, number: data.run?.runNumber, types: data.run?.status === 'COMPLETED' ? types.value : [] }
    } else if (topic.value === 'production') {
      const query = { period: period.value, focus: focus.value, typeCode: typeCode.value }
      const data = await api.productionReport(workspaceId, query, index, pageSize, job.signal)
      if (job.signal.aborted) return
      production.value = checkProduction(data, workspaceId, query, index)
      previous.value = { types: data.byType.map(row => row.typeCode) }
    } else if (topic.value === 'feedback') {
      const data = await api.feedbackReport(workspaceId, days.value, '')
      if (job.signal.aborted) return
      if (data.timezone !== props.timezone) throw new Error('工作空间时区已变化，请刷新。')
      previous.value = {}
      feedback.value = data
    } else if (topic.value === 'units' && usageMode.value) {
      const release = releases.value.find(item => item.id === target.value)!
      const data = await api.usageReport(workspaceId, target.value, job.signal)
      if (job.signal.aborted) return
      usage.value = checkUsage(data, release)
      previous.value = {}
    } else if (topic.value === 'units') {
      const data = await api.unitProgress(workspaceId, target.value, index, pageSize, unitFilter.value)
      if (job.signal.aborted) return
      previous.value = {}
      units.value = data
    } else {
      const data = await api.inbox(workspaceId, deadline.value, index, pageSize)
      if (job.signal.aborted) return
      previous.value = {}
      deadlines.value = { ...data, items: data.items.filter(row => row.kind === 'VERSION_EXPIRY' && row.detailId && row.dueAt) }
    }
  } catch (cause) {
    if (job.signal.aborted) return
    if (cause instanceof ApiError && [401, 403, 404].includes(cause.status)) clear()
    error.value = errorMessageOf(cause)
  } finally { if (!job.signal.aborted) pending.value = false }
}
/** 离开窗口或页面后不保留已读取的业务数据。 */
function close() { clear(); if (dialog.value?.open) dialog.value.close() }
/** 报告按原始范围重取，单个证据队列和问答临时明细条件不改变汇总。 */
function prepareReport() {
  if (props.busy) return
  const parameters: ReportParameters = production.value
    ? { template: 'core.production', period: production.value.window.period, typeCode: production.value.typeCode, details: true, feedback: false }
    : { template: usage.value ? 'core.usage' : 'core.readiness', sourceId: target.value, details: true, feedback: false }
  close()
  emit('prepareReport', parameters)
}
/** 打开原页面时只转交标识，业务数据会重新读取。 */
function visit(page: 'assets' | 'planning' | 'distribution', id: string, versionId?: string) {
  if (props.busy) return
  close()
  emit('visit', { page, id, versionId })
}
/** 通过原有详情路由打开单据，不携带权限或统计快照。 */
function openOrder(id: string) {
  if (props.busy) return
  close()
  emit('openOrder', id)
}
/** 反馈页重新核对相同登记周期。 */
function openFeedback() {
  if (props.busy) return
  const period = days.value
  close()
  emit('visit', { page: 'feedback', id: '', period })
}
/** 后台标签页隐藏时清理旧的访问结果。 */
function hide() { if (document.hidden && dialog.value?.open) close() }
watch([() => props.workspaceId, () => props.permissions.join('/'), () => props.showTargets, () => props.api], close)
onMounted(() => document.addEventListener('visibilitychange', hide))
onBeforeUnmount(() => { document.removeEventListener('visibilitychange', hide); close() })
</script>

<template>
  <button v-if="options.length" class="quiet ask" type="button" aria-label="工作空间问答" aria-haspopup="dialog" title="工作空间问答" @click="show"><UiIcon name="ask" /><span>问答</span></button>
  <Teleport to="body">
    <dialog ref="dialog" aria-label="工作空间问答" @close="clear">
      <header><div><h2>工作空间问答</h2><small>{{ name }} · {{ timezone }}</small></div><button class="quiet" type="button" aria-label="关闭问答" @click="close"><UiIcon name="close" /></button></header>
      <form @submit.prevent="submit()">
        <div v-if="reference || previous || clarification || documentOnly" class="scope">
          <strong v-if="reference">只在选中附件追问 · {{ sourceHint }}</strong>
          <strong v-else-if="previous">{{ topic === 'gaps' ? '沿用已选计划' : topic === 'units' ? '沿用已选清单' : topic === 'production' ? '继续核对制作指标' : topic === 'feedback' ? '继续核对反馈' : '继续核对使用期限' }}</strong>
          <strong v-else-if="documentOnly">在可读正式版中查找</strong>
          <button type="button" class="quiet" @click="startOver">新问题</button>
        </div>
        <input ref="input" v-model="question" autofocus aria-label="输入问题" autocomplete="off" :placeholder="reference ? '输入要在这份附件中查找的内容' : '输入问题，或选择下方快捷问题'" maxlength="256" @input="interpret" />
        <div class="topics" aria-label="选择查询范围">
          <button v-for="option in options" :key="option.key" type="button" class="secondary" :aria-pressed="topic === option.key" @click="chooseExample(option.key, option.example)">{{ option.label }}</button>
        </div>
        <p v-if="clarification" role="alert">{{ clarification }}</p>
        <small v-else-if="topic !== 'document'">仅按下列条件查询，可在提交前修改范围和口径。</small>
        <template v-if="topic === 'document'">
          <p v-if="reference">仅查询该版本的同一份原件。换版或无法读取时不自动改查其他资料。</p>
          <p v-else>从当前批准使用且可读的正式版查找原文，最多列出 5 份附件。</p>
          <p v-if="[...question.trim()].length > 128" role="alert">请将问题缩短至 128 个字符。</p>
          <label v-if="configuration?.embeddingEnabled" class="option"><input type="checkbox" v-model="hybrid" :disabled="pending" />同时查找近义表达。仅将本次问题交给本机向量服务，检索有专项许可且已就绪的语义索引。</label>
          <label v-if="configuration?.metadataMode === 'MODEL'" class="option"><input type="checkbox" v-model="useModel" :disabled="pending" />允许本机模型从已核验问答用途的引文中选段，将发送本次问题和候选片段。</label>
        </template>
        <template v-else-if="topic === 'gaps'">
          <label>内容计划<select v-model="target" :disabled="loading"><option disabled value="">请选择要核对的计划</option><option v-for="plan in plans" :key="plan.id" :value="plan.id">{{ plan.title }} · {{ plan.audience }} · {{ plan.id.slice(0, 8) }}</option></select></label>
          <p v-if="!loading && !error && !plans.length">当前没有可核对的计划。</p>
          <label v-if="previous?.types?.length && clarification">选择资料类型<select aria-label="选择资料类型" :value="typeCode" @change="askType(($event.target as HTMLSelectElement).value)"><option value="">全部类型</option><option v-for="code in previous.types" :key="code" :value="code">{{ typeLabel(code) }}</option></select></label>
          <div v-if="typeCode" class="scope">只看 {{ typeLabel(typeCode) }} <button type="button" class="quiet" @click="askType('')">恢复全部类型</button></div>
          <label class="option"><input type="checkbox" v-model="week" @change="correctScope" />按期准备率只看本周截止的基线</label>
          <label class="option"><input type="checkbox" v-model="pendingListing" @change="correctScope" />明细只看待上架</label>
          <p>按最近一次覆盖批次核对必需项。已合格但渠道尚未就绪的份数计入待上架。</p>
        </template>
        <template v-else-if="topic === 'units'">
          <label>发放清单<select v-model="target" :disabled="loading"><option disabled value="">请选择要核对的清单</option><option v-for="row in releases" :key="row.id" :value="row.id">{{ row.revision.title }} · {{ row.status === 'OPEN' ? '已开放' : row.status === 'CLOSED' ? '已关闭' : '已失效' }} · {{ row.id.slice(0,8) }}</option></select></label>
          <p v-if="!loading && !error && !releases.length">尚无已开放或结束的清单。</p>
          <div class="follow">
            <button type="button" class="secondary" :aria-pressed="!usageMode" @click="usageMode = false; correctScope()">单位进度</button>
            <button type="button" class="secondary" :aria-pressed="usageMode" @click="usageMode = true; correctScope()">使用统计</button>
          </div>
          <label v-if="usageMode" class="option"><input type="checkbox" v-model="unused" @change="correctScope" />只列无人确认使用的内容项</label>
          <template v-else>
          <label class="option"><input type="checkbox" v-model="everyone" @change="correctScope" />要求全员{{ confirmation ? '确认使用' : '领齐' }}</label>
          <label class="option"><input type="checkbox" v-model="confirmation" @change="correctScope" />按确认使用统计</label>
          <p>按开放时的组织归属，要求{{ everyone ? '每位应领成员' : '至少一名应领成员' }}{{ confirmation ? '确认使用' : '领齐' }}整包。已关闭或失效的清单仅供回看。</p>
          </template>
        </template>
        <template v-else-if="topic === 'production'">
          <ProductionFilters v-model:period="period" v-model:focus="focus" @change="correctScope" />
          <div v-if="typeCode" class="scope">只看 {{ typeLabel(typeCode) }} <button type="button" class="quiet" @click="askType('')">恢复全部类型</button></div>
          <label v-if="previous?.types?.length && clarification">选择资料类型<select aria-label="选择资料类型" :value="typeCode" @change="askType(($event.target as HTMLSelectElement).value)"><option value="">全部类型</option><option v-for="code in previous.types" :key="code" :value="code">{{ typeLabel(code) }}</option></select></label>
          <small>应交按截止时间，首审和返工按第一次审核时间，明细只列本人有权查看的制作单。</small>
        </template>
        <template v-else-if="topic === 'feedback'">
          <label>反馈登记范围<select v-model="days" @change="correctScope"><option v-for="n in [7,30,90,0]" :key="n" :value="n">{{ n ? '近 ' + n + ' 天' : '全部时间' }}</option></select></label>
        </template>
        <template v-else>
          <label class="option"><input type="checkbox" v-model="deadline" @change="correctScope" true-value="EXPIRED" false-value="EXPIRING" />只看已到期</label>
          <label v-if="deadline !== 'EXPIRED'" class="option"><input type="checkbox" v-model="deadline" @change="correctScope" true-value="EXPIRING_SOON" false-value="EXPIRING" />只看未来 48 小时</label>
          <p>按批准使用截止时刻，列出{{ deadlineLabel }}的当前正式版，包含已读提醒。</p>
        </template>
        <div class="actions">
          <small v-if="loading" role="status">正在读取可选范围…</small>
          <button v-if="pending" class="quiet" type="button" @click="resetResult">停止等待</button>
          <button v-if="error && !target && (topic === 'units' || topic === 'gaps')" class="secondary" type="button" @click="loadOptions">重读选项</button>
          <button class="primary" type="submit" :disabled="!ready">{{ pending ? '正在查询…' : '查询依据' }}</button>
        </div>
      </form>
      <section aria-label="问答结果" aria-live="polite" :aria-busy="pending || loading">
        <p v-if="error" role="alert">{{ error }}</p>
        <template v-if="answer">
          <h3>{{ labels[answer.mode] }}</h3>
          <p v-if="answer.retrieval && answer.retrieval !== 'LITERAL'">{{ retrievalLabels[answer.retrieval] }}</p>
          <p v-if="!answer.citations.length && reference">选中附件内没有可核实的依据。可以换个关键词，或点「新问题」重新查找当前正式版。</p>
          <p v-else-if="!answer.citations.length">请尝试具体的设备型号、课程名称或原文短语，草稿和已失效版本不在查询范围内。</p>
          <small>核对时间 {{ workspaceTime(answer.asOf, timezone) }} · 当前可读的正式版</small>
          <article v-for="(item, i) in answer.citations" :key="item.versionId + item.fileId">
            <strong>{{ i === 0 && answer.mode === 'MODEL' ? '推荐依据' : '相关原文' }} · {{ item.title }}</strong>
            <blockquote>{{ item.quote }}</blockquote>
            <small>版本 {{ item.versionNumber }} · {{ item.fileName }} · 正文第 {{ item.start }} 字起{{ item.partial ? ' · 部分提取' : '' }}<template v-if="item.ocrPage"> · 扫描件第 {{ item.ocrPage }} 页 · 识别置信度 {{ item.ocrConfidence }}/100，请核对原件</template></small>
            <div class="follow">
              <button type="button" class="quiet" :disabled="busy" @click="visit('assets', item.assetId, item.versionId)">查看来源版本 <UiIcon name="arrow" /></button>
              <button type="button" class="secondary" @click="askSource(item)">在此附件追问</button>
            </div>
          </article>
        </template>
        <template v-if="coverage">
          <ReadinessOverview v-if="coverage.metrics" :metrics="coverage.metrics" :stale="coverage.stale" :week="week" />
          <h3 v-if="!coverage.run">尚未计算覆盖</h3>
          <h3 v-else-if="coverage.run.status !== 'COMPLETED'">本批计算未成功，请到计划核对</h3>
          <template v-else>
            <p v-if="changedRun" role="status">上次查看的是第 {{ changedRun }} 批，本次已按第 {{ coverage.run.runNumber }} 批重新核对。</p>
            <p v-if="coverage.stale" role="alert">结果已过时，仅展示上次计算，请重新计算后再安排制作。</p>
            <h3 v-if="!coverage.run.summary.requiredQuantity">本批没有必需需求</h3>
            <h3 v-else>全计划必需内容合格 {{ coverage.run.summary.eligibleQuantity }} / {{ coverage.run.summary.requiredQuantity }} 份 · 缺 {{ coverage.run.summary.missingQuantity }} 份 · 待上架 {{ coverage.run.summary.pendingListingQuantity }} 份</h3>
            <small>{{ coverage.plan.title }} · 第 {{ coverage.run.runNumber }} 批 · {{ workspaceTime(coverage.run.asOf, timezone) }} · {{ coverage.run.rulesVersion }}</small>
            <IndustryInsights v-if="coverage.run.inputWatermark?.industrySnapshots && !typeCode" :api="api" :run="coverage.run" :stale="coverage.stale" :busy="busy" collapsed @prepare-report="close(); emit('prepareReport', $event)" />
            <p v-if="typeCode && !types.includes(typeCode)">本批没有所选类型的必需项。可恢复全部类型后查询。</p>
            <p v-else-if="!missing.length && coverage.run.summary.requiredQuantity">当前范围没有{{ pendingListing ? '待上架的必需内容' : '必需缺件' }}。</p>
            <article v-for="line in missing" :key="line.id">
              <strong>{{ line.title }} · {{ pendingListing ? '待上架 ' + line.pendingListingQuantity : '缺 ' + line.missingQuantity }} 份</strong>
              <small>{{ line.stableKey }}<template v-if="line.typeCode"> · {{ typeLabel(line.typeCode) }}</template></small>
              <template v-if="!pendingListing"><p v-for="item in line.exclusions" :key="item.reason">{{ reasonLabels[item.reason] ?? item.reason }} × {{ item.count }}</p></template>
            </article>
          </template>
          <button class="quiet" type="button" :disabled="busy" @click="visit('planning', target)">打开计划与覆盖批次 <UiIcon name="arrow" /></button>
          <div v-if="coverage.run?.status === 'COMPLETED' && types.length" class="follow">
            <button type="button" class="secondary" @click="follow(pendingListing ? '还缺哪些必需资料？' : '哪些必需资料待上架？')">{{ pendingListing ? '追问缺件' : '追问待上架' }}</button>
            <label v-if="types.length > 1">按类型追问<select :value="typeCode" @change="askType(($event.target as HTMLSelectElement).value)"><option value="">全部类型</option><option v-for="code in types" :key="code" :value="code">{{ typeLabel(code) }}</option></select></label>
          </div>
        </template>
        <template v-if="units">
          <h3 v-if="!units.counts">没有开放时的组织快照，无法核对</h3>
          <template v-else>
            <h3 v-if="units.counts.expected">{{ missingUnits }} / {{ units.counts.expected }} 个单位{{ everyone ? '尚未全员' : '无人' }}{{ confirmation ? '确认使用' : '领齐' }}</h3>
            <h3 v-else>开放时没有应领单位</h3>
            <small>按 {{ workspaceTime(units.counts.capturedAt, timezone) }} 冻结的名单统计 · 未分配单位 {{ units.counts.unassigned }} 人</small>
            <template v-if="units.units">
              <article v-for="item in units.units.items" :key="item.unitId"><strong>{{ item.name }}</strong><small>{{ confirmation ? '确认使用' : '领齐' }} {{ confirmation ? item.confirmed : item.complete }} / {{ item.expected }} 人</small></article>
              <UiPager v-if="page || units.units.hasMore" :model-value="page" :size="pageSize" :count="units.units.items.length" :has-more="units.units.hasMore" @update:model-value="submit" />
            </template>
            <p v-else-if="missingUnits">单位名称仅对同时具备成员管理权限的负责人可见。</p>
          </template>
          <button type="button" class="quiet" :disabled="busy" @click="visit('distribution', target)">核对发放清单 <UiIcon name="arrow" /></button>
          <div v-if="units.counts?.expected" class="follow">
            <button type="button" class="secondary" @click="follow(everyone ? '按代表呢？' : '全员呢？')">{{ everyone ? '改看代表' : '改看全员' }}</button>
            <button type="button" class="secondary" @click="follow(confirmation ? '领取情况呢？' : '确认使用呢？')">{{ confirmation ? '追问领取' : '追问确认使用' }}</button>
          </div>
        </template>
        <template v-if="production">
          <ProductionOverview :report="production" :busy="busy" @select-type="askType" @page="submit" @open="openOrder" />
          <div class="follow"><button type="button" class="secondary" @click="follow('哪些任务逾期未合格？')">追问逾期</button><button type="button" class="secondary" @click="follow('哪类返工最多？')">追问返工</button></div>
        </template>
        <template v-if="usage">
          <UsageOverview :report="usage" :timezone="timezone" :unused="unused" />
          <button type="button" class="quiet" :disabled="busy" @click="visit('distribution', target)">核对发放清单 <UiIcon name="arrow" /></button>
        </template>
        <template v-if="feedback">
          <h3>{{ feedback.personal ? '本人登记的反馈' : '可见反馈' }} · {{ feedback.start }} 至 {{ feedback.end }}</h3>
          <MetricValue v-if="feedback.closedRate" label="反馈关闭率" :metric="feedback.closedRate" unit="条" />
          <small>当前已关闭条数占登记条数，重开后移出分子。核对时间 {{ workspaceTime(feedback.observedAt, feedback.timezone) }} · 口径 v{{ feedback.closedRate?.version }}</small>
          <strong v-if="feedback.scenarios.length">高频场景 · 最多五项</strong>
          <p v-else>当前范围没有登记反馈。</p>
          <article v-for="row in feedback.scenarios" :key="row.scenario">{{ row.scenario }} · {{ row.count }} 条</article>
          <button type="button" class="quiet" :disabled="busy" @click="openFeedback">查看反馈统计与明细 <UiIcon name="arrow" /></button>
        </template>
        <template v-if="deadlines">
          <h3>{{ deadlineLabel }}的正式版</h3>
          <p v-if="!deadlines.items.length">当前范围暂无对应的正式版提醒。</p>
          <article v-for="row in deadlines.items" :key="row.key"><strong>{{ row.title }}</strong><small>使用截止 {{ workspaceTime(row.dueAt!, timezone) }}</small>
            <button class="quiet" type="button" :disabled="busy" @click="visit('assets', row.targetId, row.detailId!)">查看来源版本 <UiIcon name="arrow" /></button>
          </article>
          <UiPager v-if="page || deadlines.hasMore" :model-value="page" :size="pageSize" :count="deadlines.items.length" :has-more="deadlines.hasMore" @update:model-value="submit" />
          <div class="follow">
            <button v-if="deadline !== 'EXPIRING_SOON'" type="button" class="secondary" @click="follow('只看未来 48 小时内到期的')">只看 48 小时</button>
            <button v-if="deadline !== 'EXPIRING'" type="button" class="secondary" @click="follow('未来 7 天内到期的呢？')">看未来 7 天</button>
            <button v-if="deadline !== 'EXPIRED'" type="button" class="secondary" @click="follow('已到期的呢？')">看已到期</button>
          </div>
        </template>
        <div v-if="coverage?.run || production || usage" class="follow">
          <button type="button" class="secondary" :disabled="busy" @click="prepareReport">准备报告</button>
          <small>带入{{ production ? '制作周期和资料类型' : usage ? '整份清单' : '完整计划' }}，到报告中心重新预览并确认。明细筛选不沿用。</small>
        </div>
      </section>
    </dialog>
  </Teleport>
</template>

<style scoped>
.ask { display: inline-flex; gap: 6px; flex: none; align-items: center; }
dialog { margin: auto; padding: 0; width: min(680px, 95vw); max-height: 90dvh; border: 1px solid var(--line); border-radius: 16px; background: var(--paper); color: var(--ink); box-shadow: 0 18px 65px #12133330; overflow-wrap: anywhere; }
dialog::backdrop { background: #10162d66; }
header, form, section { padding: 18px 24px; }
header, .topics, .actions, .scope, .follow { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
header { flex-wrap: nowrap; justify-content: space-between; border-bottom: 1px solid var(--line); }
.scope { justify-content: space-between; background: var(--soft); border-radius: 8px; padding: 4px 10px; font-size: 13px; }
.scope .quiet { color: var(--accent); }
.follow { gap: 12px; }
.follow button { font-size: 13px; }
.follow label { flex: 1 1 180px; }
header div { min-width: 0; }
header button { flex: none; }
h2, h3, p, blockquote { margin: 0; }
h2 { font-size: 19px; }
h3 { font-size: 16px; }
form, section, article { display: grid; grid-template-columns: minmax(0,1fr); gap: 12px; }
section:empty { display: none; }
section { border-top: 1px solid var(--line); }
article { border-top: 1px solid var(--line); padding-top: 14px; gap: 7px; }
section .quiet { color: var(--accent); justify-self: start; padding-inline: 0; }
blockquote { background: var(--soft); padding: 14px; border-left: 3px solid var(--accent); border-radius: 4px; line-height: 1.7; white-space: pre-wrap; }
p, small { color: var(--muted); font-size: 13px; }
small { display: block; }
[role=alert] { color: #ac3328; }
[aria-pressed=true] { background: var(--tint); color: var(--accent); border-color: currentColor; }
.actions { justify-content: flex-end; }
.option { display: flex; gap: 8px; align-items: center; }
.option input { width: auto; flex: none; }
select, input, label { max-width: 100%; min-width: 0; }
@media(max-width: 800px) { .ask span { display: none; } }
@media(max-width: 500px) { header, form, section { padding: 14px; } .topics { display: grid; grid-template-columns: 1fr 1fr; } }
</style>
