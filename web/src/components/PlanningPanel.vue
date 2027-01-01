<script setup lang="ts">
import type { ReportParameters } from '../types/reports'
import type { IndustryChoice } from '../types/industry'
import { contentCatalogKey, useContentType } from '../composables/useContentTypes'
import BusinessFieldsEditor from './BusinessFieldsEditor.vue'
import { fieldRows, fieldSnapshot, fieldSummary } from './businessFields'
import ContentCodeInput from './ContentCodeInput.vue'
import { channelLabel, defaultPurpose, defaultType, itemLabel, localChannel, purposes, typeLabel } from '../constants/contentDictionary'
import UiIcon from './UiIcon.vue'
import PlanAudience from './PlanAudience.vue'
import ReadinessOverview from './ReadinessOverview.vue'
import PlanCoverage from './PlanCoverage.vue'
import { planningItems, withPlanGaps } from '../api/planning'
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { computed, inject, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { PlanPayload, RequirementPayload } from '../api/platform'
import type { PlatformApi } from '../api/platform'
import type {
  CoverageView,
  Plan,
  RequirementSnapshot,
  RequirementStatus,
  WorkspacePermission,
  WorkOrderPrefill,
} from '../types/api'

const props = defineProps<{
  /** 当前会话的接口客户端。 */
  api: PlatformApi
  /** 计划和需求所属空间。 */
  workspaceId: string
  /** 问答中确认的具体计划，失效后不能偷偷选择其他计划。 */
  initialPlanId?: string
  /** 新建计划的默认时区。 */
  timezone: string
  /** 当前空间成员权限。 */
  permissions: WorkspacePermission[]
}>()
const emit = defineEmits<{
  (event: 'prepareReport', params: ReportParameters): void
  (event: 'openAsset', assetId: string): void
  (event: 'openWorkOrder', prefill: WorkOrderPrefill): void
}>()

const plans = ref<Plan[]>([])
const selectedPlanId = ref(props.initialPlanId ?? '')
const requirements = ref<RequirementSnapshot[]>([])
const coverage = ref<CoverageView | null>(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const showPlanForm = ref(false)
const editingPlanId = ref('')
const editingRequirementId = ref('')
/** 当前重算请求的幂等键，按计划独立保留到重算成功。 */
const coverageRequestKey = ref('')
let lastPlanRequest = ''
let planRequestKey = ''

const planForm = reactive({
  /** 可读的计划或需求名称。 */
  title: '',
  /** 内容允许使用的用途。 */
  purpose: defaultPurpose as Plan['purpose'],
  /** 目标受众编码。 */
  audience: '',
  /** 目标渠道编码。 */
  channel: localChannel,
  /** 许可区域编码。 */
  region: 'CN',
  /** 计划时间窗口使用的时区。 */
  timezone: props.timezone || 'UTC',
  /** 使用开始时间。 */
  useFrom: '',
  /** 使用结束时间。 */
  useUntil: '',
  /** 计划准备截止时间。 */
  preparationDeadline: '',
  /** 负责人标识，创建时可留空。 */
  ownerId: '',
})
const requirementForm = reactive({
  /** 需求在本计划中的唯一标识，创建后不可变。 */
  stableKey: '',
  /** 需求是否参与后续覆盖计算。 */
  status: 'ACTIVE' as RequirementStatus,
  /** 可读的计划或需求名称。 */
  title: '',
  /** 与资产匹配的类型编码。 */
  typeCode: defaultType,
  /** 当前修订精确匹配的业务字段。 */
  fields: fieldRows(),
  /** 共享为默认，独占须由用户明确选择。 */
  exclusive: false,
  /** 目标内容份数。 */
  quantity: 1,
  /** 必需项计入缺口汇总。 */
  required: true,
  /** 按计划时区输入的交付截止时间。 */
  deadlineAt: '',
  /** 逐项审核使用的验收编码。 */
  acceptanceText: 'CONTENT_CORRECT, FORMAT_READABLE',
  /** 本次修订的具体原因。 */
  changeReason: '',
})

/** 当前输入使用最新目录，已有修订显示原快照。 */
const formRule = useContentType(() => requirementForm.typeCode)
/** 用户主动重读时保留原草稿，同时刷新可用字段。 */
const directory = inject(contentCatalogKey, null)
const selectedPlan = computed(() => plans.value.find((item) => item.id === selectedPlanId.value) ?? null)
const canManagePlan = computed(() => props.permissions.includes('PLAN_MANAGE'))
/** 本次读取到的默认行业规则，不从其他空间或本地缓存恢复。 */
const industry = ref<IndustryChoice[]>([])
/** 规则加载不影响通用计划的读取。 */
const industryError = ref('')
/** 加载期间禁止按未知版本保存行业需求。 */
const readingRules = ref(false)
/** 仅根据明确选择的类型查找默认规则。 */
const selectedRule = computed(() => industry.value.find(row => row.types.includes(requirementForm.typeCode.trim())))
/** 重新核对配置仅更新规则，保留用户录入的原表单。 */
async function readRules() {
  if (!canManagePlan.value || !props.api.industryChoices || readingRules.value) return
  readingRules.value = true
  industryError.value = ''
  const ws = props.workspaceId
  try {
    const rules = await props.api.industryChoices(ws)
    if (ws === props.workspaceId) industry.value = rules
  } catch (cause) {
    industry.value = []
    industryError.value = messageOf(cause)
  } finally { readingRules.value = false }
}
const canRunCoverage = computed(() => props.permissions.includes('COVERAGE_RUN'))
const canCreateWorkOrder = computed(() => props.permissions.includes('WORK_ORDER_CREATE'))

const planStatuses: Record<string, string> = { DRAFT: '草稿', ACTIVE: '已启用', ENDED: '已结束', CANCELLED: '已取消' }

/** 草稿先维护需求，已启用的计划优先处理缺口。 */
const section = ref<'requirements' | 'analysis' | 'records'>('requirements')
/** 窄屏按需展开计划列表，保留空间给当前选中计划。 */
const choosingPlan = ref(false)
const planSearch = ref('')
const planFilter = ref<Plan['status'] | ''>('')
const requirementSearch = ref('')
const requirementFilter = ref<'all' | 'required' | 'optional' | 'inactive'>('all')
const showRequirementForm = ref(false)
const calculating = ref(false)
const pending = computed(() => loading.value || busy.value || calculating.value)
const editable = computed(() => canManagePlan.value && ['DRAFT', 'ACTIVE'].includes(selectedPlan.value?.status ?? ''))
const activeCount = computed(() => requirements.value.filter(item => item.status === 'ACTIVE').length)
const filteredPlans = computed(() => plans.value.filter(plan =>
  (!planFilter.value || plan.status === planFilter.value)
  && matches(planSearch.value, plan.title, plan.audience, channelLabel(plan.channel))))
const filteredRequirements = computed(() => requirements.value.filter(item => {
  if (!matches(requirementSearch.value, item.title, typeLabel(item.typeCode, item.typeRule), item.stableKey, fieldSummary(item.matchFields, item.typeRule))) return false
  if (requirementFilter.value === 'all') return true
  if (requirementFilter.value === 'inactive') return item.status === 'INACTIVE'
  return item.status === 'ACTIVE' && item.required === (requirementFilter.value === 'required')
}))

/** 标题、类型和业务编码支持大小写不敏感的包含查询。 */
function matches(input: string, ...values: string[]) {
  const keyword = input.trim().toLowerCase()
  return values.some(value => value.toLowerCase().includes(keyword))
}

/** 按计划时区显示日期，避免在工作空间默认时区下回填错误时间。 */
function displayTime(value: string, zone = selectedPlan.value?.timezone) {
  return local(value, zone).replace('T', ' ')
}

/** 启用中的计划必须保留至少一项有效需求。 */
function lastActive(item: RequirementSnapshot) {
  return selectedPlan.value?.status === 'ACTIVE' && item.status === 'ACTIVE' && activeCount.value === 1
}

/** 将服务端时间转换为日期控件所需的本地时间。 */
function local(value: string | null | undefined, timezone = props.timezone || 'UTC') {
  return value ? localInWorkspace(value, timezone).slice(0, 16) : ''
}

/** 在新计划时区内生成默认排期。 */
function localAfter(days: number, timezone = props.timezone || 'UTC') {
  return localInWorkspace(new Date(Date.now() + days * 86_400_000).toISOString(), timezone).slice(0, 16)
}

/** 恢复新计划默认值并清除上一次创建的幂等键。 */
function resetPlanForm() {
  editingPlanId.value = ''
  planForm.title = ''
  planForm.purpose = defaultPurpose
  planForm.audience = ''
  planForm.channel = localChannel
  planForm.region = 'CN'
  planForm.timezone = props.timezone || 'UTC'
  planForm.useFrom = localAfter(7, planForm.timezone)
  planForm.useUntil = localAfter(14, planForm.timezone)
  planForm.preparationDeadline = localAfter(3, planForm.timezone)
  planForm.ownerId = ''
  planRequestKey = ''
  lastPlanRequest = ''
}

/** 从计划列表进入独立的创建表单。 */
function openCreatePlan() {
  error.value = ''
  resetPlanForm()
  showPlanForm.value = true
  notice.value = ''
}

/** 从所选计划回填配置及其时区。 */
function openEditPlan() {
  error.value = ''
  notice.value = ''
  const plan = selectedPlan.value
  if (!plan || !editable.value) return
  editingPlanId.value = plan.id
  planForm.title = plan.title
  planForm.purpose = plan.purpose
  planForm.audience = plan.audience
  planForm.channel = plan.channel
  planForm.region = plan.region
  planForm.timezone = plan.timezone
  planForm.useFrom = local(plan.useFrom, plan.timezone)
  planForm.useUntil = local(plan.useUntil, plan.timezone)
  planForm.preparationDeadline = local(plan.preparationDeadline, plan.timezone)
  planForm.ownerId = plan.ownerId
  showPlanForm.value = true
}

/** 新需求默认在计划使用前一天交付。 */
function resetRequirementForm() {
  editingRequirementId.value = ''
  requirementForm.stableKey = ''
  requirementForm.status = 'ACTIVE'
  requirementForm.title = ''
  requirementForm.typeCode = defaultType
  requirementForm.fields = []
  requirementForm.exclusive = false
  requirementForm.quantity = 1
  requirementForm.required = true
  requirementForm.deadlineAt = selectedPlan.value
    ? local(new Date(new Date(selectedPlan.value.useFrom).getTime() - 86_400_000).toISOString(), selectedPlan.value.timezone)
    : ''
  requirementForm.acceptanceText = 'CONTENT_CORRECT, FORMAT_READABLE'
  requirementForm.changeReason = ''
}

/** 从当前版本回填需求，不复用旧修订原因。 */
function openEditRequirement(item: RequirementSnapshot) {
  error.value = ''
  notice.value = ''
  showRequirementForm.value = true
  editingRequirementId.value = item.requirementId
  requirementForm.stableKey = item.stableKey
  requirementForm.status = item.status
  requirementForm.title = item.title
  requirementForm.typeCode = item.typeCode
  requirementForm.fields = fieldRows(item.matchFields)
  requirementForm.exclusive = !!item.exclusive
  requirementForm.quantity = item.quantity
  requirementForm.required = item.required
  requirementForm.deadlineAt = local(item.deadlineAt, selectedPlan.value?.timezone)
  requirementForm.acceptanceText = item.acceptanceItems.join(', ')
  requirementForm.changeReason = ''
}

/** 切换计划或离开空间时，失效旧请求，避免相同计划往返后的迟到响应。 */
let request = 0
onBeforeUnmount(() => { request++ })

/** 新计划与当前计划的查询结果共用列表，保留刷新前选择。 */
async function loadPlans() {
  const current = ++request
  loading.value = true
  error.value = ''
  try {
    const result = await planningItems((page, size) => props.api.listPlans(props.workspaceId, page, size),
      item => item.id, () => current === request)
    if (current !== request) return
    plans.value = result.filter(item => item.workspaceId === props.workspaceId)
    const previous = selectedPlanId.value
    if (!selectedPlan.value && props.initialPlanId && previous === props.initialPlanId) {
      selectedPlanId.value = ''
      throw new Error('指定的计划已不可用，请重新选择。')
    }
    if (!selectedPlan.value) selectedPlanId.value = plans.value[0]?.id ?? ''
    await loadSelectedPlan(previous !== selectedPlanId.value || (previous === props.initialPlanId && !coverage.value))
  } catch (cause) {
    if (current === request) {
      error.value = messageOf(cause)
      coverage.value = null
    }
  } finally {
    if (current === request) loading.value = false
  }
}

/** 列表和覆盖读取必须指向同一计划，加载失败时禁止操作上一份结果。 */
async function loadSelectedPlan(resetSection = false) {
  const planId = selectedPlanId.value
  const current = ++request
  const valid = () => current === request
  loading.value = Boolean(planId)
  showRequirementForm.value = false
  coverageRequestKey.value = ''
  calculating.value = false
  requirements.value = []
  coverage.value = null
  if (!planId) return
  try {
    const [items, view] = await Promise.all([
      planningItems((page, size) => props.api.listRequirements(props.workspaceId, planId, page, size),
        item => item.requirementId, valid),
      props.api.getCoverage(props.workspaceId, planId).then(result =>
        withPlanGaps(props.api, props.workspaceId, planId, result, props.permissions.includes('GAP_READ'), valid)),
    ])
    if (!valid()) return
    plans.value = plans.value.map(item => item.id === planId ? view.plan : item)
    requirements.value = items.filter(item => item.workspaceId === props.workspaceId && item.planId === planId)
    coverage.value = view
    if (resetSection) section.value = view.plan.status === 'DRAFT' ? 'requirements' : 'analysis'
    resetRequirementForm()
  } catch (cause) {
    if (valid()) error.value = messageOf(cause)
  } finally {
    if (valid()) loading.value = false
  }
}

/** 仅在明确选择后切换详情，列表检索不改变当前计划。 */
async function selectPlan(planId: string) {
  choosingPlan.value = false
  if (busy.value || (selectedPlanId.value === planId && coverage.value)) return
  selectedPlanId.value = planId
  notice.value = ''
  error.value = ''
  requirementSearch.value = ''
  requirementFilter.value = 'all'
  await loadSelectedPlan(true)
}

/** 清空新建草稿，与已选需求的修订状态隔离。 */
function addRequirement() {
  resetRequirementForm()
  // 网络失败重试沿用同一需求键，已有导入对账编码时允许手动指定。
  requirementForm.stableKey = crypto.randomUUID()
  error.value = ''
  notice.value = ''
  showRequirementForm.value = true
}

/** 表单关闭后回到原先的计划与筛选结果。 */
function closeEditor() {
  showRequirementForm.value = false
  showPlanForm.value = false
  error.value = ''
}

/** 分钟级控件未改动时保留原始秒数与时区偏移，编辑其他字段不改变排期。 */
function inputInstant(value: string, zone: string, original?: string) {
  if (original && value === local(original, zone)) return original
  return utcFromWorkspace(value, zone)
}

/** 校验时间窗口后创建草稿或追加修订，相同请求重试复用幂等键。 */
async function savePlan() {
  if (pending.value || !canManagePlan.value) return
  error.value = ''
  notice.value = ''
  try {
    planForm.timezone = planForm.timezone.trim()
    if (!planForm.title.trim() || !planForm.audience.trim() || !planForm.channel.trim() || !planForm.region.trim()) {
      throw new Error('请填写计划标题、目标受众、渠道和地域。')
    }
    if (editingPlanId.value && !planForm.ownerId.trim()) throw new Error('编辑计划时请保留或指定负责人。')
    if (!planForm.timezone || !planForm.useFrom || !planForm.useUntil || !planForm.preparationDeadline) throw new Error('请填写计划时区和完整的使用时间。')
    try { new Intl.DateTimeFormat('zh-CN', { timeZone: planForm.timezone }) }
    catch { throw new Error('时区无效，请使用 Asia/Shanghai 等时区名。') }
    const original = editingPlanId.value && selectedPlan.value?.timezone === planForm.timezone
      ? selectedPlan.value : undefined
    const payload: PlanPayload = {
      title: planForm.title.trim(),
      purpose: planForm.purpose,
      audience: planForm.audience.trim(),
      channel: planForm.channel.trim(),
      region: planForm.region.trim(),
      timezone: planForm.timezone.trim(),
      useFrom: inputInstant(planForm.useFrom, planForm.timezone, original?.useFrom) ?? '',
      useUntil: inputInstant(planForm.useUntil, planForm.timezone, original?.useUntil) ?? '',
      preparationDeadline: inputInstant(planForm.preparationDeadline, planForm.timezone, original?.preparationDeadline) ?? '',
      ownerId: planForm.ownerId.trim() || null,
    }
    if (Date.parse(payload.useFrom) >= Date.parse(payload.useUntil)) throw new Error('使用结束时间必须晚于开始时间。')
    if (Date.parse(payload.preparationDeadline) > Date.parse(payload.useFrom)) throw new Error('准备截止时间不得晚于使用开始时间。')
    busy.value = true
    if (editingPlanId.value) {
      const current = plans.value.find((item) => item.id === editingPlanId.value)
      if (!current) throw new Error('计划已不存在，请刷新')
      const updated = await props.api.updatePlan(props.workspaceId, current.id, current.lockVersion, payload)
      selectedPlanId.value = updated.id
      notice.value = `计划已生成第 ${updated.revisionNo} 版修订。`
    } else {
      const serialized = JSON.stringify(payload)
      if (!planRequestKey || lastPlanRequest !== serialized) {
        planRequestKey = crypto.randomUUID()
        lastPlanRequest = serialized
      }
      const created = await props.api.createPlan(props.workspaceId, planRequestKey, payload)
      selectedPlanId.value = created.id
      section.value = 'requirements'
      requirementSearch.value = ''
      requirementFilter.value = 'all'
      notice.value = '计划已创建为草稿，添加需求后即可启用。'
    }
    showPlanForm.value = false
    choosingPlan.value = false
    planSearch.value = ''
    planFilter.value = ''
    resetPlanForm()
    await loadPlans()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 按当前锁版本启用草稿并进入分析页。 */
async function activateSelectedPlan() {
  const plan = selectedPlan.value
  if (!plan || plan.status !== 'DRAFT' || !activeCount.value || pending.value || !editable.value) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    const activated = await props.api.activatePlan(props.workspaceId, plan.id, plan.lockVersion)
    section.value = 'analysis'
    notice.value = '计划已启用，可发起覆盖计算。'
    plans.value = plans.value.map((item) => item.id === activated.id ? activated : item)
    await loadSelectedPlan()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 按计划时区组装需求，验收项编码与服务端约束一致。 */
function requirementBody(): RequirementPayload {
  const original = requirements.value.find(item => item.requirementId === editingRequirementId.value)
  const zone = selectedPlan.value?.timezone || props.timezone || 'UTC'
  const deadlineAt = inputInstant(requirementForm.deadlineAt, zone, original?.deadlineAt)
  if (!deadlineAt) throw new Error('请填写需求交付截止时间')
  if (selectedPlan.value && Date.parse(deadlineAt) > Date.parse(selectedPlan.value.useFrom)) throw new Error('交付截止不能晚于计划使用开始时间。')
  if (!editingRequirementId.value && !/^[A-Za-z0-9._-]{1,100}$/.test(requirementForm.stableKey.trim())) throw new Error('稳定键请使用 1 至 100 位英文字母、数字、点、下划线或短横线。')
  if (!requirementForm.title.trim() || !requirementForm.changeReason.trim()) throw new Error('请填写资料标题和修订原因。')
  if (!/^[A-Za-z0-9._-]{1,64}$/.test(requirementForm.typeCode.trim())) throw new Error('资料类型请使用 1 至 64 位英文字母、数字、点、下划线或短横线。')
  const quantity = Number(requirementForm.quantity)
  if (!Number.isInteger(quantity) || quantity < 1 || quantity > 10000) throw new Error('目标数量必须是 1 至 10000 的整数。')
  const acceptanceItems = requirementForm.acceptanceText.split(/[,，\n]/).map(item => item.trim()).filter(Boolean)
  if (!acceptanceItems.length || acceptanceItems.length > 10 || new Set(acceptanceItems).size !== acceptanceItems.length
    || acceptanceItems.some(code => !/^[A-Z0-9_]{1,40}$/.test(code))) {
    throw new Error('请填写 1 至 10 个不重复的验收项，每项限 40 个大写字母、数字或下划线。')
  }
  return {
    title: requirementForm.title.trim(),
    typeCode: requirementForm.typeCode.trim(),
    bindingEpoch: selectedRule.value?.epoch,
    matchFields: fieldSnapshot(requirementForm.fields, formRule.value),
    exclusive: requirementForm.exclusive,
    quantity,
    required: requirementForm.required,
    deadlineAt,
    acceptanceItems,
    changeReason: requirementForm.changeReason.trim(),
  }
}

/** 仅在当前计划中创建或修订需求。 */
async function saveRequirement() {
  const plan = selectedPlan.value
  if (!plan || pending.value || !editable.value) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    const body = requirementBody()
    if (editingRequirementId.value) {
      const existing = requirements.value.find((item) => item.requirementId === editingRequirementId.value)
      if (!existing) throw new Error('需求已不存在，请刷新')
      if (lastActive(existing) && requirementForm.status === 'INACTIVE') throw new Error('启用中的计划至少需要保留一项有效需求。')
      await props.api.updateRequirement(props.workspaceId, plan.id, existing.requirementId, {
        ...body, status: requirementForm.status, lockVersion: existing.lockVersion,
      })
      notice.value = '需求修订已追加，旧覆盖批次保持不变。'
    } else {
      await props.api.createRequirement(props.workspaceId, plan.id, {
        ...body, stableKey: requirementForm.stableKey.trim(),
      })
      notice.value = '需求已创建。修改计划需求会生成新的计划修订。'
    }
    requirementSearch.value = ''
    requirementFilter.value = 'all'
    await loadSelectedPlan()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 保留原有需求属性，仅修订启用状态。 */
async function toggleRequirement(item: RequirementSnapshot) {
  const plan = selectedPlan.value
  if (!plan || pending.value || !editable.value || lastActive(item)) return
  error.value = ''
  busy.value = true
  try {
    const nextStatus: RequirementStatus = item.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE'
    await props.api.updateRequirement(props.workspaceId, plan.id, item.requirementId, {
      status: nextStatus,
      title: item.title,
      typeCode: item.typeCode,
      bindingEpoch: industry.value.find(row => row.types.includes(item.typeCode))?.epoch,
      matchFields: item.matchFields,
      exclusive: item.exclusive,
      quantity: item.quantity,
      required: item.required,
      deadlineAt: item.deadlineAt,
      acceptanceItems: item.acceptanceItems,
      changeReason: nextStatus === 'ACTIVE' ? '重新启用需求' : '停用需求',
      lockVersion: item.lockVersion,
    })
    notice.value = nextStatus === 'ACTIVE' ? '需求已重新启用。' : '需求已停用，不再计入后续计算。'
    await loadSelectedPlan()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 同一次重算复用幂等键，计划切换后忽略迟到结果。 */
async function runCoverage() {
  const plan = selectedPlan.value
  if (!plan || pending.value || !canRunCoverage.value || plan.status !== 'ACTIVE') return
  const current = request
  const requestKey = coverageRequestKey.value || crypto.randomUUID()
  coverageRequestKey.value = requestKey
  error.value = ''
  notice.value = ''
  calculating.value = true
  try {
    const response = await props.api.recalculateCoverage(props.workspaceId, plan.id, requestKey)
    const result = await withPlanGaps(props.api, props.workspaceId, plan.id, response,
      props.permissions.includes('GAP_READ'), () => request === current)
    if (request !== current || coverageRequestKey.value !== requestKey) return
    coverage.value = result
    section.value = 'analysis'
    notice.value = `已完成第 ${result.run?.runNumber ?? '-'} 批覆盖计算。`
    coverageRequestKey.value = ''
  } catch (cause) {
    if (request === current && coverageRequestKey.value === requestKey) {
      error.value = messageOf(cause)
    }
  } finally {
    if (request === current) calculating.value = false
  }
}

onMounted(() => { void loadPlans(); void readRules() })
</script>

<template>
  <section :aria-busy="pending" class="page-section planning-page">
    <div class="page-heading">
      <div>
        <h1>内容计划</h1>
        <p class="muted">安排内容需求，核对渠道就绪情况，从缺口派发制作任务。</p>
      </div>
      <div v-if="!showPlanForm && !showRequirementForm" class="inline-form">
        <button v-if="plans.length" type="button" class="quiet choose-plan" :aria-expanded="choosingPlan" @click="choosingPlan = !choosingPlan"><UiIcon name="list" />{{ choosingPlan ? '收起计划' : '切换计划' }}</button>
        <button v-if="canManagePlan" class="primary" type="button" :disabled="pending" @click="openCreatePlan"><UiIcon name="plus" />新建计划</button>
        <button type="button" class="secondary" :disabled="pending" @click="loadPlans"><UiIcon name="refresh" />刷新计划</button>
      </div>
    </div>
    <RequestFeedback v-if="!showPlanForm && !showRequirementForm" :error="error" :notice="notice" :pending="pending"
      reload-label="重新读取当前状态" @reload="loadPlans" />
    <p v-if="loading && !plans.length" role="status">正在读取计划…</p>
    <form v-if="showPlanForm && canManagePlan" class="panel planning-form" @submit.prevent="savePlan">
      <div class="heading">
        <h2>{{ editingPlanId ? '编辑计划配置' : '新建内容准备计划' }}</h2>
        <button type="button" class="quiet" :disabled="busy" @click="closeEditor">取消</button>
      </div>
      <fieldset class="config-grid" :disabled="busy">
        <legend>计划与使用范围</legend>
        <label>计划标题<input v-model="planForm.title" maxlength="512" /></label>
        <label>{{ editingPlanId ? '负责人用户 ID' : '负责人用户 ID（留空为自己）' }}<input v-model="planForm.ownerId" /></label>
        <label>允许用途
          <select v-model="planForm.purpose">
            <option v-for="(name, code) in purposes" :key="code" :value="code">{{ name }}</option>
          </select>
        </label>
        <PlanAudience v-model="planForm.audience" :workspace-id="workspaceId" :api="api" />
        <ContentCodeInput v-model="planForm.channel" kind="channel" label="渠道" />
        <label>地域<input v-model="planForm.region" placeholder="例如 CN" /></label>
      </fieldset>
      <fieldset class="config-grid" :disabled="busy">
        <legend>排期</legend>
        <label>计划时区<input v-model="planForm.timezone" placeholder="Asia/Shanghai" /></label>
        <label>准备截止<input v-model="planForm.preparationDeadline" type="datetime-local" /></label>
        <label>使用开始<input v-model="planForm.useFrom" type="datetime-local" /></label>
        <label>使用结束<input v-model="planForm.useUntil" type="datetime-local" /></label>
      </fieldset>
      <p class="muted">所有时间按计划时区填写，准备截止不能晚于使用开始。</p>
      <RequestFeedback :error="error" />
      <button type="submit" class="primary" :disabled="busy">{{ editingPlanId ? '保存计划修订' : '创建计划草稿' }}</button>
    </form>

    <article v-else-if="showRequirementForm && editable && selectedPlan" class="panel planning-form">
      <div class="heading">
        <h2>{{ editingRequirementId ? '编辑需求修订' : '添加需求项' }} · {{ selectedPlan.title }}</h2>
        <button type="button" class="quiet" :disabled="busy" @click="closeEditor">取消编辑</button>
      </div>
      <fieldset class="config-grid" :disabled="busy">
        <legend>需求与交付</legend>
        <label>资料标题<input v-model="requirementForm.title" maxlength="512" /></label>
        <ContentCodeInput v-model="requirementForm.typeCode" kind="type" label="资料类型" />
        <label>目标数量<input v-model.number="requirementForm.quantity" type="number" min="1" max="10000" /></label>
        <label>交付截止<input v-model="requirementForm.deadlineAt" type="datetime-local" :max="local(selectedPlan.useFrom, selectedPlan.timezone)" /></label>
        <label class="checkbox-label"><input v-model="requirementForm.required" type="checkbox" /> 必需项（计入缺口）</label>
        <label v-if="editingRequirementId">状态
          <select v-model="requirementForm.status"><option value="ACTIVE">有效</option><option value="INACTIVE">停用</option></select>
        </label>
      </fieldset>
      <details :open="Boolean(editingRequirementId)">
        <summary>需求标识{{ editingRequirementId ? '（只读）' : '（自动生成，可调整）' }}</summary>
        <label>稳定键<input v-model="requirementForm.stableKey" :disabled="Boolean(editingRequirementId)" placeholder="例如 review-guide" maxlength="100" /></label>
        <p class="muted">稳定键仅用于区分需求，创建后不可修改。</p>
      </details>
      <section v-if="industry.length || industryError || error" aria-label="行业覆盖规则" class="industry-rule">
        <label v-if="industry.length">行业需求类型<select :value="selectedRule ? requirementForm.typeCode : ''" :disabled="busy || readingRules" @change="requirementForm.typeCode = ($event.target as HTMLSelectElement).value">
          <option disabled value="">可选择已启用的行业类型</option>
          <optgroup v-for="item in industry" :key="item.key" :label="item.name">
            <option v-for="code in item.types" :key="code" :value="code">{{ code }} · 规则 v{{ item.behavior }}</option>
          </optgroup>
        </select></label>
        <p v-if="selectedRule">本次将绑定{{ selectedRule.name }} v{{ selectedRule.behavior }}，配置第 {{ selectedRule.epoch }} 版。可核对字段为 {{ (formRule?.industry?.searchable ?? selectedRule.fields).map(key => formRule?.industry?.labels?.[key] ?? key).join('、') }}。只填写需要精确匹配的条件。</p>
        <p v-if="industryError" role="alert">{{ industryError }}</p>
        <button type="button" class="quiet" :disabled="busy || readingRules" @click="readRules(); directory?.reload()">重读行业规则</button>
      </section>
      <BusinessFieldsEditor v-model="requirementForm.fields" :code="requirementForm.typeCode" matching :disabled="busy" />
      <label class="checkbox-label"><input v-model="requirementForm.exclusive" type="checkbox" :disabled="busy" />独占入选内容，其他需求不可复用同一内容或副本</label>
      <p class="muted">默认可复用。按必需项、条件数量、独占优先分配，顺序相同时按稳定键排序。交付不得晚于 {{ displayTime(selectedPlan.useFrom) }}（{{ selectedPlan.timezone }}）。</p>
      <fieldset class="config-grid" :disabled="busy">
        <legend>验收与修订</legend>
        <label>验收项（逗号分隔）<input v-model="requirementForm.acceptanceText" /></label>
        <label>修订原因<input v-model="requirementForm.changeReason" maxlength="1000" placeholder="说明创建或修改原因" /></label>
      </fieldset>
      <p class="muted">审核时将检查{{ requirementForm.acceptanceText.split(/[,，]/).map(item => item.trim()).filter(Boolean).map(code => itemLabel(code, formRule)).join('、') || '所填项目' }}。最多 10 项，修改不影响历史批次。</p>
      <RequestFeedback :error="error" />
      <button class="primary" type="button" :disabled="busy || readingRules" @click="saveRequirement">{{ editingRequirementId ? '追加需求修订' : '添加需求' }}</button>
    </article>

    <div v-else-if="!plans.length && !loading && !error" class="panel empty-state">
      <UiIcon name="planning" /><strong>暂无计划</strong>
      <span>{{ canManagePlan ? '先创建计划草稿，添加至少一项有效需求后即可启用。' : '团队创建计划后，你可以在这里查看需求和缺口。' }}</span>
    </div>
    <div v-else-if="plans.length" class="planning-layout">
      <aside class="plan-list" :class="{ expanded: choosingPlan }" aria-label="计划列表">
        <div class="heading">
          <h2>内容计划 <small>{{ filteredPlans.length }}</small></h2>
          <select v-model="planFilter" aria-label="计划状态">
            <option value="">全部状态</option>
            <option v-for="(label, state) in planStatuses" :key="state" :value="state">{{ label }}</option>
          </select>
        </div>
        <div class="find"><UiIcon name="search" /><input v-model="planSearch" type="search" placeholder="搜索计划、受众或渠道" aria-label="搜索计划" /></div>
        <div v-if="filteredPlans.length" class="choices">
          <button v-for="item in filteredPlans" :key="item.id" class="plan-choice" :class="{ selected: item.id === selectedPlanId }"
            :aria-pressed="item.id === selectedPlanId" type="button" :disabled="busy" @click="selectPlan(item.id)">
            <strong>{{ item.title }}</strong>
            <span><i :data-status="item.status"></i>{{ planStatuses[item.status] }} · {{ displayTime(item.preparationDeadline, item.timezone).slice(0,10) }} 备齐</span>
          </button>
        </div>
        <div v-else class="muted" role="status">没有匹配的计划 <button type="button" class="quiet" @click="planFilter = ''; planSearch = ''">清除筛选</button></div>
      </aside>
      <div class="planning-main">
        <p v-if="loading" class="empty" role="status">正在读取需求和覆盖结果…</p>
        <template v-else-if="selectedPlan && coverage">
          <header class="plan-summary">
            <div class="heading">
              <div class="inline-form"><h2>{{ selectedPlan.title }}</h2>
                <span class="status-tag" :class="{ info: selectedPlan.status === 'ACTIVE', neutral: selectedPlan.status !== 'ACTIVE' }">{{ planStatuses[selectedPlan.status] }}</span>
              </div>
              <div class="inline-form">
                <button v-if="editable" type="button" class="quiet" :disabled="pending" @click="openEditPlan">编辑计划</button>
                <button v-if="editable && selectedPlan.status === 'DRAFT'" type="button" class="secondary" :disabled="pending || !activeCount" @click="activateSelectedPlan">启用计划</button>
                <button v-if="canRunCoverage && selectedPlan.status === 'ACTIVE'" class="secondary" type="button" :disabled="pending || !activeCount" @click="runCoverage">
                  <UiIcon name="refresh" />{{ calculating ? '正在计算…' : '重新计算覆盖' }}
                </button>
              </div>
            </div>
            <p class="muted">{{ purposes[selectedPlan.purpose] }} · {{ selectedPlan.audience }} · {{ channelLabel(selectedPlan.channel) }} · {{ selectedPlan.region }} · 第 {{ selectedPlan.revisionNo }} 版</p>
            <div class="schedule">
              <span><UiIcon name="planning" />准备截止 <b>{{ displayTime(selectedPlan.preparationDeadline) }}</b></span>
              <span>使用窗口 <b>{{ displayTime(selectedPlan.useFrom) }} 至 {{ displayTime(selectedPlan.useUntil) }}</b></span>
              <span>{{ selectedPlan.timezone }}</span>
            </div>
          </header>
          <nav class="subnav-tabs" aria-label="计划详情">
            <button type="button" :class="{ active: section === 'analysis' }" :aria-pressed="section === 'analysis'" @click="section = 'analysis'">缺口分析</button>
            <button type="button" :class="{ active: section === 'requirements' }" :aria-pressed="section === 'requirements'" @click="section = 'requirements'">需求管理 <small>{{ requirements.length }}</small></button>
            <button type="button" :class="{ active: section === 'records' }" :aria-pressed="section === 'records'" @click="section = 'records'">截止留档</button>
          </nav>

          <template v-if="section === 'requirements'">
            <div class="inline-form filters">
              <div class="find"><UiIcon name="search" /><input v-model="requirementSearch" type="search" aria-label="搜索需求" placeholder="搜索需求、稳定键或类型" /></div>
              <select v-model="requirementFilter" aria-label="需求筛选">
                <option value="all">全部需求</option><option value="required">有效必需项</option>
                <option value="optional">有效可选项</option><option value="inactive">已停用</option>
              </select>
              <button v-if="editable" type="button" class="primary" :disabled="pending" @click="addRequirement"><UiIcon name="plus" />新增需求</button>
            </div>
            <div v-if="!requirements.length" class="panel empty-state">
              <strong>尚未配置需求</strong><span>至少添加一项有效需求后才能启用计划。</span>
            </div>
            <div v-else-if="!filteredRequirements.length" class="empty-state" role="status">没有匹配的需求
              <button type="button" class="quiet" @click="requirementFilter = 'all'; requirementSearch = ''">清除筛选</button>
            </div>
            <div v-else class="requirement-table">
              <article v-for="item in filteredRequirements" :key="item.requirementId">
                <div>
                  <h3>{{ item.title }} <small>{{ item.status === 'INACTIVE' ? '已停用' : item.required ? '必需' : '可选' }}</small></h3>
                  <p class="muted">{{ typeLabel(item.typeCode, item.typeRule) }} · {{ item.quantity }} 份 · {{ displayTime(item.deadlineAt) }} 截止</p>
                  <p v-if="item.exclusive || Object.keys(item.matchFields ?? {}).length" class="muted">{{ item.exclusive ? '独占' : '可共享' }} · {{ fieldSummary(item.matchFields, item.typeRule) || '不限业务字段' }}</p>
                  <details>
                    <summary>验收项 {{ item.acceptanceItems.length }} · 第 {{ item.revisionNo }} 版</summary>
                    <p>稳定键 {{ item.stableKey }} · {{ item.changeReason }}</p>
                    <span v-for="code in item.acceptanceItems" :key="code" class="reason-chip">{{ itemLabel(code, item.typeRule) }}</span>
                  </details>
                </div>
                <div v-if="editable" class="inline-form">
                  <button type="button" class="quiet" :disabled="pending" @click="openEditRequirement(item)">编辑</button>
                  <button type="button" class="secondary" :disabled="pending || lastActive(item)" :title="lastActive(item) ? '至少保留一项有效需求' : undefined" @click="toggleRequirement(item)">{{ item.status === 'ACTIVE' ? '停用' : '启用' }}</button>
                </div>
              </article>
            </div>
          </template>
          <template v-else-if="section === 'records'">
            <h3>备齐截止留档</h3>
            <p class="muted">首次启用时确定基线。任一到期基线项待核验时，按期准备率整体待核验。截止后补录不会改变留档。</p>
            <ReadinessOverview v-if="coverage.metrics" :metrics="coverage.metrics" history-only />
            <div v-for="entry in coverage.deadlines" :key="entry.requirementId" class="deadline">
              <div><strong>{{ entry.stableKey }}</strong>{{ entry.afterBaseline ? ' · 基线后新增' : '' }}
                <p class="muted">{{ displayTime(entry.deadlineAt) }} 截止 · 冻结目标 {{ entry.requiredQuantity }} 份</p>
                <p v-if="entry.evidenceRunId" class="muted">证据批次 {{ entry.evidenceRunId }} · {{ entry.frozenAt ? displayTime(entry.frozenAt) : '时间待核对' }} 留档</p>
              </div>
              <span>{{ entry.status === 'VERIFIED' ? '已核实' : entry.status === 'UNVERIFIED' ? '待核验' : '未到截止' }}{{ entry.readyQuantity != null ? ' · 就绪 ' + entry.readyQuantity + ' 份' : '' }}</span>
            </div>
            <p v-if="!coverage.deadlines?.length" class="empty">暂无备齐截止记录</p>
          </template>
          <PlanCoverage v-else @prepare-report="emit('prepareReport', $event)" :key="selectedPlan.id" :view="coverage" :api="api" :pending="pending" :can-create="canCreateWorkOrder"
            @open-work-order="emit('openWorkOrder', $event)" @open-asset="emit('openAsset', $event)" />
        </template>
      </div>
    </div>
  </section>
</template>

<style scoped>
.industry-rule { padding: 12px; background: var(--soft); border-radius: 8px; min-width: 0; overflow-wrap: anywhere; }
.industry-rule p { font-size: 14px; line-height: 1.6; margin: 8px 0; }
.choose-plan { display: none; }
.planning-page { overflow-wrap: anywhere; }
.heading, .deadline, .requirement-table article { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.planning-form { max-width: 940px; gap: 16px; }
.planning-form p { margin: 0; font-size: 13px; }
.planning-form fieldset { border: 0; padding: 0; margin: 0; }
.planning-form legend { width: 100%; border-top: 1px solid var(--line); padding: 16px 0 12px; font-weight: 600; }
.planning-form .primary { justify-self: start; }
.planning-layout { gap: clamp(20px, 2.6vw, 36px); grid-template-columns: minmax(204px, 23%) minmax(0, 1fr); }
.plan-list { min-width: 0; grid-template-columns: minmax(0, 1fr); gap: 12px; padding-right: 16px; border-right: 1px solid var(--line); }
.plan-list h2 { font-size: 15px; }
small { display: inline-block; font-size: 12px; font-weight: 500; color: var(--muted); background: var(--soft); border-radius: 5px; padding: 1px 6px; }
.plan-list select { width: auto; color: var(--muted); font-size: 13px; padding: 4px 0; border: 0; }
.find { position: relative; min-width: 0; }
.find input { padding-left: 34px; font-size: 13px; height: 38px; }
.find .ui-icon { position: absolute; left: 10px; top: 11px; width: 16px; height: 16px; color: var(--muted); }
.choices { display: grid; grid-template-columns: minmax(0, 1fr); gap: 4px; max-height: calc(100dvh - 150px); overflow-y: auto; padding: 3px; }
.plan-choice { padding: 12px; border: 0; gap: 6px; }
.plan-choice strong { font-weight: 550; }
.plan-choice span { display: flex; align-items: center; gap: 7px; }
.plan-choice i { width: 7px; height: 7px; border-radius: 50%; background: #9296a6; flex: none; }
.plan-choice i[data-status=ACTIVE] { background: var(--accent); }
.plan-choice i[data-status=DRAFT] { background: #ca8622; }
.plan-choice:hover { background: var(--soft); }
.plan-choice.selected { background: var(--tint); color: var(--accent); }
.planning-main { display: block; container-type: inline-size; }
.plan-summary h2 { font-size: 21px; }
.plan-summary .heading > div:first-child { flex: 1 1 215px; }
.neutral { background: var(--soft); color: var(--muted); }
.plan-summary p { margin: 6px 0 14px; font-size: 13px; }
.schedule, .schedule span { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.schedule { border-radius: 8px; padding: 11px 14px; gap: 6px 20px; font-size: 12px; color: var(--muted); background: var(--soft); }
.schedule b { color: var(--ink); font-weight: 500; font-variant-numeric: tabular-nums; }
.schedule .ui-icon { width: 16px; height: 16px; color: var(--accent); }
.subnav-tabs { margin: 14px 0 20px; }
.subnav-tabs button { padding: 12px 6px; margin-right: 16px; }
.subnav-tabs .active small { background: var(--tint); color: inherit; }
.filters .find { flex: 1 1 190px; }
.filters select { flex: 0 0 auto; font-size: 13px; height: 38px; }
.requirement-table { margin-top: 10px; }
.requirement-table article, .deadline { border-bottom: 1px solid var(--line); padding: 16px 0; align-items: start; }
.requirement-table article > div:first-child { flex: 1 1 225px; min-width: 0; }
.requirement-table p, .deadline p { margin: 5px 0; font-size: 13px; }
details { font-size: 13px; }
summary { color: var(--accent); }
@container (max-width: 480px) {
  .subnav-tabs { justify-content: space-between; }
  .subnav-tabs button { padding-inline: 0; margin: 0; font-size: 13px; }
  .filters .find { flex-basis: 100%; }
  .filters select { flex: 1; }
}
@media (max-width: 960px) {
  .planning-layout { grid-template-columns: minmax(0, 1fr); }
  .choose-plan { display: inline-flex; }
  .plan-list:not(.expanded) { display: none; }
  .plan-list { position: static; grid-template-columns: auto minmax(0, 1fr); border-right: 0; padding: 0; gap: 6px 12px; }
  .plan-list h2 { display: none; }
  .choices { grid-column: 1 / -1; grid-template-columns: repeat(auto-fit, minmax(min(100%, 225px), 1fr)); max-height: 245px; }
  .plan-choice { min-width: 0; border: 1px solid var(--line); padding: 9px 11px; }
  .plan-choice.selected { border-color: transparent; }
  .plan-list [role=status] { grid-column: 1 / -1; }
  .page-heading > .inline-form { gap: 6px; }
  .page-heading .inline-form button { font-size: 13px; padding-inline: 7px; }
  .page-heading p { display: none; }
}
</style>
