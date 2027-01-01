<script setup lang="ts">
import BusinessFieldsEditor from './BusinessFieldsEditor.vue'
import { fieldRows, fieldSnapshot } from './businessFields'
import { useContentType } from '../composables/useContentTypes'
import ContentCodeInput from './ContentCodeInput.vue'
import { defaultType } from '../constants/contentDictionary'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { FeedbackActionType, FeedbackDetail, Plan, WorkspacePermission } from '../types/api'
import { utcFromWorkspace } from '../api/time'
import { collectPages } from '../api/pagination'
import { errorMessageOf } from '../api/feedback'
import { distributionTime } from './distribution'
import { feedbackStatuses, pending } from './feedbackReport'
import RequestFeedback from './RequestFeedback.vue'

const props = defineProps<{
  /** 已登录会话的接口。 */
  api: PlatformApi
  /** 数据和操作仅限当前工作空间。 */
  workspaceId: string
  /** 按工作空间时区显示时间。 */
  timezone: string
  /** 仅展示已授权的功能，写入仍由服务端校验。 */
  permissions: WorkspacePermission[]
  /** 当前详情与锁版本一起切换，禁止把上条反馈的草稿提交到这里。 */
  detail: FeedbackDetail
}>()

const busy = defineModel<boolean>('busy', { required: true })
const emit = defineEmits<{ saved: [value: FeedbackDetail]; reload: [] }>()
const eventLabels: Record<string, string> = {
  CREATED: '登记反馈',
  TRIAGED: '完成分流',
  ACTIONED: '登记行动',
  CLOSED: '关闭反馈',
  REJECTED: '不采纳',
  REOPENED: '重新打开',
}
const actionLabels: Record<string, string> = {
  REVISION: '修订既有资产',
  NEXT_ROUND: '转下一轮需求',
  NO_ACTION: '不产生变更',
}

/** 按后端状态机提供当前可执行的处理命令。 */
type Command = Parameters<PlatformApi['feedbackAction']>[2]
const commands = {
  triage: ['分流', '分流说明或处理方向', '保存分流'],
  actions: ['转为后续行动', '行动说明', '登记行动'],
  close: ['关闭反馈', '关闭结果、证据或交付物', '关闭'],
  reject: ['不采纳', '不采纳理由', '标记不采纳'],
  reopen: ['重新打开', '重开理由', '重开'],
} as const
const row = computed(() => props.detail.feedback)
const available = computed<Command[]>(() => {
  const status = row.value.status
  if (!pending(status)) return ['reopen']
  if (status === 'ACTIONED') return ['close', 'reject']
  return status === 'OPEN' ? ['triage', 'actions', 'close', 'reject'] : ['actions', 'close', 'reject']
})
const mode = ref<Command>(available.value[0]!)
/** 不同处置理由独立保存，避免把分流说明当成关闭结论。 */
const notes = reactive({ triage: '', actions: '', close: '', reject: '', reopen: '' })
const error = ref('')
const plans = ref<Plan[]>([])
const planError = ref('')
const loading = ref(false)
const retry = ref(0)
const canReadPlans = computed(() => props.permissions.includes('PLAN_READ'))
const canPlan = computed(() => props.permissions.includes('PLAN_MANAGE'))
/** 默认修订反馈关联资产，可以手动指定其他有效资产。 */
const actionForm = reactive({
  actionType: 'REVISION' as FeedbackActionType,
  summary: '',
  targetAssetId: row.value.assetId,
  planId: '',
  requirementTitle: '',
  requirementType: defaultType,
  quantity: 1,
  deadlineAt: '',
})

/** 转需求时单独录入字段，不从无权读取的反馈版本自动复制。 */
const fields = ref(fieldRows())
const rule = useContentType(() => actionForm.requirementType)
const nextRound = computed(() => mode.value === 'actions' && actionForm.actionType === 'NEXT_ROUND')
const ready = computed(() => {
  if (!notes[mode.value].trim()) return false
  if (mode.value !== 'actions') return true
  if (nextRound.value) return canPlan.value && actionForm.planId.trim() && actionForm.requirementTitle.trim()
    && actionForm.requirementType.trim() && actionForm.deadlineAt && Number.isInteger(actionForm.quantity)
    && actionForm.quantity >= 1 && actionForm.quantity <= 100 && !loading.value && !planError.value
  return actionForm.actionType !== 'REVISION' || actionForm.targetAssetId.trim()
})
let live = true
onBeforeUnmount(() => { live = false })

/** 只有转下一轮时才读取计划，草稿之外的计划不得写入。 */
watch([nextRound, retry], async ([needed], _, onCleanup) => {
  if (!needed || !canPlan.value || !canReadPlans.value) return
  let active = true
  onCleanup(() => { active = false })
  planError.value = ''
  loading.value = true
  try {
    const rows = await collectPages((page, size) => props.api.listPlans(props.workspaceId, page, size), plan => plan.id, () => active)
    if (!active) return
    plans.value = rows.filter(plan => plan.status === 'DRAFT')
    if (!plans.value.some(plan => plan.id === actionForm.planId)) actionForm.planId = ''
  } catch (cause) {
    if (active) planError.value = errorMessageOf(cause)
  } finally {
    if (active) loading.value = false
  }
})

/** 只提交所选行动需要的字段，隐藏的计划与资产不会互相串用。 */
function body() {
  const lockVersion = row.value.lockVersion
  const value = notes[mode.value].trim()
  if (mode.value === 'triage') return { lockVersion, note: value }
  if (mode.value === 'close') return { lockVersion, resolution: value }
  if (mode.value !== 'actions') return { lockVersion, reason: value }
  const { actionType, targetAssetId, planId, requirementTitle, requirementType, quantity, deadlineAt } = actionForm
  const common = { lockVersion, actionType, summary: value }
  if (actionType === 'NEXT_ROUND') return {
    ...common, planId: planId.trim(), requirementTitle: requirementTitle.trim(), requirementType: requirementType.trim(),
    ...(fields.value.length || rule.value ? { matchFields: fieldSnapshot(fields.value, rule.value) } : {}),
    quantity, deadlineAt: utcFromWorkspace(deadlineAt, props.timezone || 'UTC'),
  }
  return actionType === 'REVISION' ? { ...common, targetAssetId: targetAssetId.trim() } : common
}

/** 写入失败保留草稿，重读按钮只查询，不自动重放命令。 */
async function submit() {
  if (busy.value || !ready.value || !available.value.includes(mode.value)) return
  busy.value = true
  error.value = ''
  try {
    const result = await props.api.feedbackAction(props.workspaceId, row.value.id, mode.value, body())
    if (live && result.feedback.id === row.value.id) emit('saved', result)
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause)
  } finally {
    if (live) busy.value = false
  }
}
</script>

<template>
  <article class="panel feedback-detail">
    <div class="fb-row">
      <span class="status-tag" :class="row.status">{{ feedbackStatuses[row.status] }}</span>
      <span class="muted">登记于 {{ distributionTime(row.createdAt, timezone) }}</span>
    </div>
    <h2>{{ row.scenario }}</h2>
    <p class="content-text">{{ row.content }}</p>
    <p v-if="row.resolution" class="resolution"><strong>当前结论</strong>&emsp;{{ row.resolution }}</p>
    <details>
      <summary>绑定版本 · {{ row.assetVersionId.slice(0, 8) }} · {{ row.claimId ? '关联领取' : '未关联领取' }}</summary>
      <dl class="version-facts">
        <dt>资产</dt><dd>{{ row.assetId }}</dd><dt>版本</dt><dd>{{ row.assetVersionId }}</dd>
        <dt>发布清单</dt><dd>{{ row.releaseId || '未关联' }}</dd><dt>领取记录</dt><dd>{{ row.claimId || '未关联' }}</dd>
      </dl>
    </details>
    <template v-if="permissions.includes('FEEDBACK_MANAGE')">
      <div v-if="available.length > 1" class="options" role="group" aria-label="处理方式">
        <button v-for="key in available" :key="key" :aria-pressed="mode === key" :disabled="busy" @click="mode = key">{{ commands[key][0] }}</button>
      </div>
      <form class="feedback-action-form" @submit.prevent="submit">
        <h3>{{ commands[mode][0] }}</h3>
        <fieldset class="form-stack" :disabled="busy">
          <template v-if="mode === 'actions'">
            <label>行动类型
              <select v-model="actionForm.actionType">
                <option v-for="(label,key) in actionLabels" :key="key" :value="key" :disabled="key === 'NEXT_ROUND' && !canPlan">{{ label }}</option>
              </select>
            </label>
            <label v-if="actionForm.actionType === 'REVISION'">目标资产 ID（修订必填）<input v-model="actionForm.targetAssetId" required /></label>
            <template v-if="nextRound">
              <RequestFeedback :error="planError" reload-label="重新读取计划" @reload="retry++" />
              <label v-if="canReadPlans">下一轮计划
                <select v-model="actionForm.planId" required :disabled="loading">
                  <option value="">{{ loading ? '加载中…' : plans.length ? '请选择草稿计划' : '暂无草稿，请先创建计划' }}</option>
                  <option v-for="plan in plans" :key="plan.id" :value="plan.id">{{ plan.title }}</option>
                </select>
              </label>
              <label v-else>草稿计划 ID<input v-model="actionForm.planId" required /></label>
              <label>需求标题<input v-model="actionForm.requirementTitle" required maxlength="512" /></label>
              <div class="config-grid">
                <ContentCodeInput v-model="actionForm.requirementType" kind="type" label="资料类型" />
                <label>数量<input v-model.number="actionForm.quantity" required type="number" min="1" max="100" /></label>
              </div>
              <BusinessFieldsEditor v-model="fields" :code="actionForm.requirementType" :disabled="busy" matching />
              <label>需求截止时间<input v-model="actionForm.deadlineAt" type="datetime-local" required /></label>
              <span class="muted">按 {{ timezone }} 录入，登记行动后仍需确认关闭。</span>
            </template>
          </template>
          <label>{{ commands[mode][1] }}
            <textarea v-model="notes[mode]" required :maxlength="mode === 'actions' ? 2000 : 4000" rows="2" :placeholder="commands[mode][1]" />
          </label>
          <button :class="mode === 'reject' ? 'secondary danger-button' : 'primary'" type="submit" :disabled="busy || !ready">{{ commands[mode][2] }}</button>
        </fieldset>
        <RequestFeedback :error="error" reload-label="重新读取当前状态" :pending="busy" @reload="emit('reload')" />
      </form>
    </template>
    <h3 v-if="detail.actions.length">转出行动</h3>
    <div v-for="action in detail.actions" :key="action.id" class="review-result">
      <strong>{{ actionLabels[action.actionType] }}</strong><p>{{ action.summary }}</p>
      <span class="mono">{{ action.planId ? '计划 ' + action.planId + ' · 需求 ' + action.requirementId : action.targetAssetId ? '资产 ' + action.targetAssetId : '无后续对象' }}</span>
    </div>
    <h3>处理时间线</h3>
    <ol class="timeline-list">
      <li v-for="event in detail.events" :key="event.id"><strong>{{ eventLabels[event.eventType] }}</strong><span>{{ distributionTime(event.createdAt, timezone) }}</span><p>{{ event.detail }}</p></li>
    </ol>
  </article>
</template>

<style scoped>
.feedback-detail { grid-template-columns: minmax(0, 1fr); }
.content-text, .resolution { white-space: pre-wrap; }
.resolution { background: var(--soft); padding: 12px; border-radius: 6px; }
summary { font-size: 13px; color: var(--accent); }
.version-facts { grid-template-columns: 65px minmax(0, 1fr); font-size: 13px; }
.options { display: flex; flex-wrap: wrap; gap: 6px; border-top: 1px solid var(--line); padding-top: 16px; }
.options button { background: var(--soft); padding: 7px 10px; border: none; color: var(--muted); border-radius: 6px; font-size: 13px; }
.options [aria-pressed=true] { color: var(--accent); background: var(--tint); font-weight: 600; }
.feedback-action-form { border: none; padding: 0; grid-template-columns: minmax(0,1fr); }
fieldset { padding: 0; margin: 0; border: 0; grid-template-columns: minmax(0,1fr); gap: 10px; }
fieldset button { justify-self: start; }
.options + .feedback-action-form h3 { margin: 0; font-size: 14px; }
</style>
