<script setup lang="ts">
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { computed, onMounted, reactive, ref } from 'vue'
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
  api: PlatformApi
  workspaceId: string
  timezone: string
  permissions: WorkspacePermission[]
}>()
const emit = defineEmits<{
  (event: 'openAsset', assetId: string): void
  (event: 'openWorkOrder', prefill: WorkOrderPrefill): void
}>()

const plans = ref<Plan[]>([])
const selectedPlanId = ref('')
const requirements = ref<RequirementSnapshot[]>([])
const coverage = ref<CoverageView | null>(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const showPlanForm = ref(false)
const editingPlanId = ref('')
const editingRequirementId = ref('')
const coverageRequestKey = ref('')
let lastPlanRequest = ''
let planRequestKey = ''

const planForm = reactive({
  title: '',
  purpose: 'EXTERNAL' as Plan['purpose'],
  audience: '',
  channel: 'LOCAL',
  region: 'CN',
  timezone: props.timezone || 'UTC',
  useFrom: '',
  useUntil: '',
  preparationDeadline: '',
  ownerId: '',
})
const requirementForm = reactive({
  stableKey: '',
  status: 'ACTIVE' as RequirementStatus,
  title: '',
  typeCode: 'guide',
  quantity: 1,
  required: true,
  deadlineAt: '',
  acceptanceText: 'CONTENT_CORRECT, FORMAT_READABLE',
  changeReason: '',
})

const selectedPlan = computed(() => plans.value.find((item) => item.id === selectedPlanId.value) ?? null)
const canManagePlan = computed(() => props.permissions.includes('PLAN_MANAGE'))
const canRunCoverage = computed(() => props.permissions.includes('COVERAGE_RUN'))
const canCreateWorkOrder = computed(() => props.permissions.includes('WORK_ORDER_CREATE'))

const planStatuses: Record<string, string> = { DRAFT: '草稿', ACTIVE: '已启用', ENDED: '已结束', CANCELLED: '已取消' }
const requirementStatuses: Record<string, string> = { ACTIVE: '有效', INACTIVE: '已停用' }
const reasonLabels: Record<string, string> = {
  TYPE_MISMATCH: '类型不符',
  ASSET_WITHDRAWN: '资产已撤回',
  VERSION_NOT_PUBLISHED: '版本未入库',
  VERSION_NOT_CURRENT: '不是当前正式版',
  LICENSE_NOT_VERIFIED: '许可未核验',
  LICENSE_SCOPE_MISMATCH: '许可范围不符',
  LICENSE_PERIOD_MISMATCH: '许可期限不覆盖',
  FILE_NOT_READY: '文件未就绪',
  DUPLICATE_CONTENT: '同内容去重',
  CAPACITY_EXCEEDED: '超过目标数量',
}


function local(value: string | null | undefined, timezone = props.timezone || 'UTC') {
  return value ? localInWorkspace(value, timezone).slice(0, 16) : ''
}

function localAfter(days: number, timezone = props.timezone || 'UTC') {
  return localInWorkspace(new Date(Date.now() + days * 86_400_000).toISOString(), timezone).slice(0, 16)
}

function resetPlanForm() {
  editingPlanId.value = ''
  planForm.title = ''
  planForm.purpose = 'EXTERNAL'
  planForm.audience = ''
  planForm.channel = 'LOCAL'
  planForm.region = 'CN'
  planForm.timezone = props.timezone || 'UTC'
  planForm.useFrom = localAfter(7, planForm.timezone)
  planForm.useUntil = localAfter(14, planForm.timezone)
  planForm.preparationDeadline = localAfter(3, planForm.timezone)
  planForm.ownerId = ''
  planRequestKey = ''
  lastPlanRequest = ''
}

function openCreatePlan() {
  resetPlanForm()
  showPlanForm.value = true
  notice.value = ''
}

function openEditPlan() {
  const plan = selectedPlan.value
  if (!plan) return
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

function resetRequirementForm() {
  editingRequirementId.value = ''
  requirementForm.stableKey = ''
  requirementForm.status = 'ACTIVE'
  requirementForm.title = ''
  requirementForm.typeCode = 'guide'
  requirementForm.quantity = 1
  requirementForm.required = true
  requirementForm.deadlineAt = selectedPlan.value
    ? local(new Date(new Date(selectedPlan.value.useFrom).getTime() - 86_400_000).toISOString(), selectedPlan.value.timezone)
    : ''
  requirementForm.acceptanceText = 'CONTENT_CORRECT, FORMAT_READABLE'
  requirementForm.changeReason = ''
}

function openEditRequirement(item: RequirementSnapshot) {
  editingRequirementId.value = item.requirementId
  requirementForm.stableKey = item.stableKey
  requirementForm.status = item.status
  requirementForm.title = item.title
  requirementForm.typeCode = item.typeCode
  requirementForm.quantity = item.quantity
  requirementForm.required = item.required
  requirementForm.deadlineAt = local(item.deadlineAt)
  requirementForm.acceptanceText = item.acceptanceItems.join(', ')
  requirementForm.changeReason = ''
}

async function loadPlans() {
  loading.value = true
  error.value = ''
  try {
    const result = await props.api.listPlans(props.workspaceId, 0, 100)
    plans.value = result.items
    if (!plans.value.some((item) => item.id === selectedPlanId.value)) {
      selectedPlanId.value = plans.value[0]?.id ?? ''
    }
    if (selectedPlanId.value) await loadSelectedPlan()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    loading.value = false
  }
}

async function loadSelectedPlan() {
  const planId = selectedPlanId.value
  if (!planId) {
    requirements.value = []
    coverage.value = null
    return
  }
  try {
    const [requirementPage, coverageView] = await Promise.all([
      props.api.listRequirements(props.workspaceId, planId, 0, 100),
      props.api.getCoverage(props.workspaceId, planId),
    ])
    if (selectedPlanId.value !== planId) return
    plans.value = plans.value.map((item) => item.id === planId ? coverageView.plan : item)
    requirements.value = requirementPage.items
    coverage.value = coverageView
    resetRequirementForm()
    coverageRequestKey.value = ''
  } catch (cause) {
    error.value = messageOf(cause)
  }
}

async function selectPlan(planId: string) {
  selectedPlanId.value = planId
  notice.value = ''
  error.value = ''
  await loadSelectedPlan()
}

async function savePlan() {
  error.value = ''
  notice.value = ''
  try {
    const payload: PlanPayload = {
      title: planForm.title.trim(),
      purpose: planForm.purpose,
      audience: planForm.audience.trim(),
      channel: planForm.channel.trim(),
      region: planForm.region.trim(),
      timezone: planForm.timezone.trim(),
      useFrom: utcFromWorkspace(planForm.useFrom, planForm.timezone) ?? '',
      useUntil: utcFromWorkspace(planForm.useUntil, planForm.timezone) ?? '',
      preparationDeadline: utcFromWorkspace(planForm.preparationDeadline, planForm.timezone) ?? '',
      ownerId: planForm.ownerId.trim() || null,
    }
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
      notice.value = '计划已创建为草稿，添加需求后即可启用。'
    }
    showPlanForm.value = false
    resetPlanForm()
    await loadPlans()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function activateSelectedPlan() {
  const plan = selectedPlan.value
  if (!plan) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    const activated = await props.api.activatePlan(props.workspaceId, plan.id, plan.lockVersion)
    notice.value = '计划已启用，可发起覆盖计算。'
    plans.value = plans.value.map((item) => item.id === activated.id ? activated : item)
    await loadSelectedPlan()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

function requirementBody(): RequirementPayload {
  const deadlineAt = utcFromWorkspace(requirementForm.deadlineAt, selectedPlan.value?.timezone || props.timezone || 'UTC')
  if (!deadlineAt) throw new Error('请填写需求交付截止时间')
  const acceptanceItems = requirementForm.acceptanceText.split(',').map((item) => item.trim()).filter(Boolean)
  return {
    title: requirementForm.title.trim(),
    typeCode: requirementForm.typeCode.trim(),
    quantity: Number(requirementForm.quantity),
    required: requirementForm.required,
    deadlineAt,
    acceptanceItems,
    changeReason: requirementForm.changeReason.trim(),
  }
}

async function saveRequirement() {
  const plan = selectedPlan.value
  if (!plan) return
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    const body = requirementBody()
    if (editingRequirementId.value) {
      const existing = requirements.value.find((item) => item.requirementId === editingRequirementId.value)
      if (!existing) throw new Error('需求已不存在，请刷新')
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
    await loadSelectedPlan()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function toggleRequirement(item: RequirementSnapshot) {
  const plan = selectedPlan.value
  if (!plan || !canManagePlan.value) return
  error.value = ''
  busy.value = true
  try {
    const nextStatus: RequirementStatus = item.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE'
    await props.api.updateRequirement(props.workspaceId, plan.id, item.requirementId, {
      status: nextStatus,
      title: item.title,
      typeCode: item.typeCode,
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

async function runCoverage() {
  const plan = selectedPlan.value
  if (!plan) return
  const requestKey = coverageRequestKey.value || crypto.randomUUID()
  coverageRequestKey.value = requestKey
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    const result = await props.api.recalculateCoverage(props.workspaceId, plan.id, requestKey)
    if (selectedPlanId.value !== plan.id || coverageRequestKey.value !== requestKey) return
    coverage.value = result
    notice.value = `已保存不可变批次 #${result.run?.runNumber ?? '-'}。`
    coverageRequestKey.value = ''
  } catch (cause) {
    if (selectedPlanId.value === plan.id && coverageRequestKey.value === requestKey) {
      error.value = messageOf(cause)
    }
  } finally {
    busy.value = false
  }
}

function openWorkOrder(gap: CoverageView['gaps'][number]) {
  emit('openWorkOrder', {
    gapId: gap.id,
    planId: gap.planId,
    requirementRevisionId: gap.requirementRevisionId,
  })
}

onMounted(() => {
  resetPlanForm()
  void loadPlans()
})
</script>

<template>
  <section :aria-busy="loading || busy" class="page-section planning-page">
    <div class="page-heading">
      <div>
        <h1>计划、需求与缺口</h1>
        <p class="muted">按用途和时间安排内容需求，核对可用版本，还缺多少一目了然。</p>
      </div>
      <button v-if="canManagePlan" class="primary" type="button" @click="openCreatePlan">新建计划</button>
    </div>
    <RequestFeedback :error="error" :notice="notice" :pending="busy || loading" reload-label="重新读取当前状态" @reload="loadPlans()" />

    <div v-if="showPlanForm" class="panel planning-form">
      <div class="panel-heading">
        <h2>{{ editingPlanId ? '编辑计划配置' : '新建内容准备计划' }}</h2>
        <button class="secondary" type="button" @click="showPlanForm = false">关闭</button>
      </div>
      <div class="config-grid">
        <label>计划标题<input v-model="planForm.title" maxlength="512" /></label>
        <label>允许用途
          <select v-model="planForm.purpose">
            <option value="EXTERNAL">对外发放</option><option value="INTERNAL">仅内部</option><option value="RESTRICTED">受限使用</option>
          </select>
        </label>
        <label>目标受众<input v-model="planForm.audience" placeholder="例如 consultants" /></label>
        <label>渠道<input v-model="planForm.channel" placeholder="例如 LOCAL" /></label>
        <label>地域<input v-model="planForm.region" placeholder="例如 CN" /></label>
        <label>计划时区<input v-model="planForm.timezone" placeholder="Asia/Shanghai" /></label>
        <label>使用开始<input v-model="planForm.useFrom" type="datetime-local" /></label>
        <label>使用结束<input v-model="planForm.useUntil" type="datetime-local" /></label>
        <label>准备截止<input v-model="planForm.preparationDeadline" type="datetime-local" /></label>
        <label>负责人用户 ID（留空为自己）<input v-model="planForm.ownerId" /></label>
      </div>
      <button class="primary" type="button" :disabled="busy" @click="savePlan">{{ editingPlanId ? '保存计划修订' : '创建计划草稿' }}</button>
    </div>

    <button v-if="loading" class="secondary" type="button" disabled>刷新中…</button>
    <div v-else-if="!plans.length && !error && !showPlanForm" class="panel empty-state">
      <strong>暂无计划</strong>
      <span>{{ canManagePlan ? '新建计划，设置备齐时间，再添加需要的内容和数量。' : '团队创建计划后，你可以在这里查看需求和缺口。' }}</span>
    </div>
    <div v-else-if="plans.length" class="planning-layout">
      <aside class="panel plan-list">
        <div class="panel-heading"><h2>计划</h2></div>
        <button
          v-for="plan in plans"
          :key="plan.id"
          class="plan-choice"
          :class="{ selected: plan.id === selectedPlanId }"
          type="button"
          @click="selectPlan(plan.id)"
        >
          <strong>{{ plan.title }}</strong>
          <span>{{ planStatuses[plan.status] }} · 第 {{ plan.revisionNo }} 版</span>
        </button>
      </aside>

      <div class="planning-main">
        <p v-if="!selectedPlan" class="panel empty">请选择或创建一个计划。</p>
        <template v-else>
          <article class="panel plan-summary">
            <div class="panel-heading plan-summary__heading">
              <div>
                <h2>{{ selectedPlan.title }}</h2>
                <p class="muted">{{ selectedPlan.purpose }} · {{ selectedPlan.audience }} · {{ selectedPlan.channel }} · {{ selectedPlan.region }}</p>
              </div>
              <div class="version-actions">
                <button v-if="canManagePlan" class="secondary" type="button" @click="openEditPlan">编辑计划</button>
                <button v-if="canManagePlan && selectedPlan.status === 'DRAFT'" class="primary" type="button" :disabled="busy" @click="activateSelectedPlan">启用计划</button>
              </div>
            </div>
            <dl class="version-facts">
              <dt>状态</dt><dd>{{ planStatuses[selectedPlan.status] }}</dd>
              <dt>使用窗口</dt><dd>{{ local(selectedPlan.useFrom, selectedPlan.timezone) }} 至 {{ local(selectedPlan.useUntil, selectedPlan.timezone) }}（{{ selectedPlan.timezone }}）</dd>
              <dt>准备截止</dt><dd>{{ local(selectedPlan.preparationDeadline, selectedPlan.timezone) }}</dd>
              <dt>计划修订</dt><dd>第 {{ selectedPlan.revisionNo }} 版</dd>
            </dl>
          </article>

          <article v-if="canManagePlan" class="panel planning-form">
            <div class="panel-heading">
              <div>
                <h2>{{ editingRequirementId ? '编辑需求修订' : '添加需求项' }}</h2>
                <p class="muted">修改不覆盖旧修订；覆盖批次保留当时数量和验收项。</p>
              </div>
              <button v-if="editingRequirementId" class="secondary" type="button" @click="resetRequirementForm">取消编辑</button>
            </div>
            <div class="config-grid">
              <label>稳定键<input v-model="requirementForm.stableKey" :disabled="Boolean(editingRequirementId)" placeholder="review-guide" /></label>
              <label>资料标题<input v-model="requirementForm.title" /></label>
              <label>资料类型<input v-model="requirementForm.typeCode" placeholder="guide" /></label>
              <label>目标数量<input v-model.number="requirementForm.quantity" type="number" min="1" /></label>
              <label>交付截止<input v-model="requirementForm.deadlineAt" type="datetime-local" /></label>
              <label>验收项（逗号分隔）<input v-model="requirementForm.acceptanceText" /></label>
              <label v-if="editingRequirementId">状态
                <select v-model="requirementForm.status"><option value="ACTIVE">有效</option><option value="INACTIVE">停用</option></select>
              </label>
              <label>修订原因<input v-model="requirementForm.changeReason" placeholder="说明创建或修改原因" /></label>
              <label class="checkbox-label"><input v-model="requirementForm.required" type="checkbox" /> 必需项（计入缺口）</label>
            </div>
            <button class="primary" type="button" :disabled="busy" @click="saveRequirement">{{ editingRequirementId ? '追加需求修订' : '添加需求' }}</button>
          </article>

          <div class="panel table-panel requirement-table" tabindex="0" role="region" aria-label="计划需求与覆盖结果，可横向滚动">
            <table>
              <thead><tr><th>需求</th><th>类型</th><th>目标</th><th>截止</th><th>状态</th><th>验收项</th><th>操作</th></tr></thead>
              <tbody>
                <tr v-for="item in requirements" :key="item.requirementId">
                  <td><strong>{{ item.title }}</strong><br /><span class="mono">{{ item.stableKey }} · r{{ item.revisionNo }}</span></td>
                  <td>{{ item.typeCode }}</td>
                  <td>{{ item.quantity }} 份 · {{ item.required ? '必需' : '可选' }}</td>
                  <td>{{ local(item.deadlineAt) }}</td>
                  <td><span class="status-tag" :class="{ danger: item.status === 'INACTIVE' }">{{ requirementStatuses[item.status] }}</span></td>
                  <td class="wrap-cell">{{ item.acceptanceItems.join('、') }}</td>
                  <td>
                    <div v-if="canManagePlan" class="row-actions">
                      <button class="secondary" type="button" @click="openEditRequirement(item)">编辑</button>
                      <button class="secondary" type="button" :disabled="busy" @click="toggleRequirement(item)">{{ item.status === 'ACTIVE' ? '停用' : '启用' }}</button>
                    </div>
                  </td>
                </tr>
                <tr v-if="requirements.length === 0"><td colspan="7" class="empty">尚未配置需求</td></tr>
              </tbody>
            </table>
          </div>

          <div class="coverage-heading">
            <div>
              <h2>覆盖批次与缺口</h2>
              <p class="muted">渠道就绪只统计当前锁定/开放清单中最新回执已核验的版本；未完成回执的合格内容单列为待上架。</p>
            </div>
            <button v-if="canRunCoverage && selectedPlan.status === 'ACTIVE'" class="primary" type="button" :disabled="busy || requirements.length === 0" @click="runCoverage">重新计算覆盖</button>
          </div>
          <p v-if="coverage?.stale" class="notice" role="alert">覆盖结果已过时或尚未计算。需求、版本或渠道发生变化后请重新计算，历史批次保持原值。</p>
          <div v-if="coverage?.deadlines?.length" class="panel table-panel" tabindex="0" role="region" aria-label="计划需求与覆盖结果，可横向滚动">
            <h3>备齐截止留档</h3>
            <p class="muted">首次启用冻结需求分母。基线后新增项单独展示，待核验项不计算按期准备率。截止后补录不会覆盖冻结结果。</p>
            <table><thead><tr><th>需求</th><th>冻结目标</th><th>备齐截止</th><th>截止就绪</th><th>状态</th></tr></thead>
              <tbody><tr v-for="entry in coverage.deadlines" :key="entry.requirementId">
                <td>{{ entry.stableKey }}{{ entry.afterBaseline ? '（基线后新增）' : '' }}</td>
                <td>{{ entry.requiredQuantity }}</td><td>{{ local(entry.deadlineAt) }}</td>
                <td>{{ entry.readyQuantity ?? '待核验' }}</td>
                <td>{{ entry.status === 'VERIFIED' ? '已核实' : entry.status === 'UNVERIFIED' ? '待核验' : '未到截止' }}</td>
              </tr></tbody>
            </table>
          </div>
          <div v-if="!coverage?.run" class="panel empty">尚未形成完整覆盖批次。启用计划并点击“重新计算覆盖”后查看结果。</div>
          <template v-else>
            <div class="metric-grid coverage-metrics">
              <article><span>第 {{ coverage.run.runNumber }} 批 · 计划 r{{ coverage.run.planRevisionNo }}</span><strong>{{ coverage.run.summary.eligibleQuantity }} / {{ coverage.run.summary.requiredQuantity }}</strong><small>有效覆盖 / 目标</small></article>
              <article><span>内容缺件</span><strong>{{ coverage.run.summary.missingQuantity }}</strong><small>{{ coverage.run.summary.fullyCovered ? '整包齐备' : '仍有缺口' }}</small></article>
              <article><span>计算时间</span><strong class="small-value">{{ local(coverage.run.asOf) }}</strong><small>{{ coverage.run.rulesVersion }}</small></article>
            </div>
            <div class="panel table-panel" tabindex="0" role="region" aria-label="计划需求与覆盖结果，可横向滚动">
              <table>
                <thead><tr><th>需求</th><th>目标 q</th><th>合格 a</th><th>渠道就绪 r</th><th>待上架 a-r</th><th>缺件 q-a</th><th>排除原因</th><th>入选版本</th></tr></thead>
                <tbody>
                  <tr v-for="line in coverage.lines" :key="line.id">
                    <td><strong>{{ line.title }}</strong><br /><span class="mono">{{ line.stableKey }} · {{ line.required ? '必需' : '可选' }}</span></td>
                    <td>{{ line.requiredQuantity }}</td><td>{{ line.eligibleQuantity }}</td><td>{{ line.readyQuantity }}</td><td>{{ line.pendingListingQuantity }}</td>
                    <td><span class="status-tag" :class="{ danger: line.missingQuantity > 0, pending: !line.required }">{{ line.missingQuantity }}</span></td>
                    <td class="wrap-cell">
                      <span v-for="item in line.exclusions" :key="item.reason" class="reason-chip">{{ reasonLabels[item.reason] ?? item.reason }} × {{ item.count }}</span>
                      <span v-if="line.exclusions.length === 0" class="muted">无</span>
                    </td>
                    <td>
                      <button
                        v-for="(assetId, index) in line.selectedAssetIds"
                        :key="assetId"
                        class="secondary link-button"
                        type="button"
                        :title="`对应版本 ${line.selectedVersionIds[index] ?? ''}`"
                        @click="emit('openAsset', assetId)"
                      >查看资产</button>
                      <span v-if="line.selectedAssetIds.length === 0" class="muted">无</span>
                    </td>
                  </tr>
                  <tr v-if="coverage.lines.length === 0"><td colspan="8" class="empty">{{ coverage.run.summary.emptyReason === 'NO_REQUIRED_ITEMS' ? '当前没有有效需求' : '本批无结果行' }}</td></tr>
                </tbody>
              </table>
            </div>

            <div class="panel table-panel gap-table" tabindex="0" role="region" aria-label="计划需求与覆盖结果，可横向滚动">
              <table>
                <thead><tr><th>缺口</th><th>状态</th><th>缺件</th><th>已预占</th><th>已履行</th><th>可派份额</th><th>轮次</th><th>操作</th></tr></thead>
                <tbody>
                  <tr v-for="gap in coverage.gaps" :key="gap.id">
                    <td><strong>{{ gap.stableKey }}</strong><br /><span class="mono">{{ gap.audience }}</span></td>
                    <td><span class="status-tag" :class="{ danger: gap.status === 'OPEN' }">{{ gap.status === 'OPEN' ? '未满足' : '已关闭' }}</span></td>
                    <td>{{ gap.missingQuantity }}</td><td>{{ gap.reservedQuantity }}</td><td>{{ gap.fulfilledQuantity }}</td>
                    <td>{{ gap.availableQuantity }}</td><td>第 {{ gap.episode }} 轮</td>
                    <td>
                      <button
                        v-if="canCreateWorkOrder && gap.status === 'OPEN' && gap.availableQuantity > 0"
                        class="primary"
                        type="button"
                        :disabled="coverage.stale" @click="openWorkOrder(gap)"
                      >创建制作单</button>
                      <span v-if="gap.status === 'OPEN' && gap.availableQuantity === 0" class="muted">已全部预占</span>
                    </td>
                  </tr>
                  <tr v-if="coverage.gaps.length === 0"><td colspan="8" class="empty">当前批次没有缺口</td></tr>
                </tbody>
              </table>
            </div>
          </template>
        </template>
      </div>
    </div>
  </section>
</template>
