<script setup lang="ts">
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { saveBlob } from '../api/download'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { PlatformApi } from '../api/platform'
import type {
  BusinessExport,
  ClaimView,
  FeedbackActionType,
  FeedbackDetail,
  FeedbackStatus,
  FeedbackView,
  Plan,
  WorkspacePermission,
} from '../types/api'

const props = defineProps<{
  api: PlatformApi
  workspaceId: string
  timezone: string
  permissions: WorkspacePermission[]
}>()

const canReadFeedback = computed(() => props.permissions.includes('FEEDBACK_READ'))
const canCreateFeedback = computed(() => props.permissions.includes('FEEDBACK_CREATE'))
const canManageFeedback = computed(() => props.permissions.includes('FEEDBACK_MANAGE'))
const canExport = computed(() => props.permissions.includes('EXPORT_DATA'))
const canReadClaims = computed(() => props.permissions.includes('CLAIM_READ'))

const feedbacks = ref<FeedbackView[]>([])
const selected = ref<FeedbackDetail | null>(null)
const claims = ref<ClaimView[]>([])
const plans = ref<Plan[]>([])
const exportResult = ref<BusinessExport | null>(null)
const statusFilter = ref<FeedbackStatus | ''>('')
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const feedbackRequestKey = ref('')

const createForm = reactive({
  claimId: '',
  assetId: '',
  versionId: '',
  releaseId: '',
  scenario: '',
  content: '',
})
const triageNote = ref('')
const actionForm = reactive({
  actionType: 'REVISION' as FeedbackActionType,
  summary: '',
  targetAssetId: '',
  planId: '',
  requirementTitle: '',
  requirementType: 'guide',
  quantity: 1,
  deadlineAt: '',
})
const closeResult = ref('')
const rejectReason = ref('')
const reopenReason = ref('')

const statusLabels: Record<string, string> = {
  OPEN: '待处理',
  TRIAGED: '已分流',
  ACTIONED: '已转行动',
  CLOSED: '已关闭',
  REJECTED: '不采纳',
}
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


function local(value: string | null | undefined) {
  return value ? localInWorkspace(value, props.timezone || 'UTC').slice(0, 16) : ''
}

async function loadFeedback() {
  if (!canReadFeedback.value) return
  feedbacks.value = (await props.api.listFeedback(props.workspaceId, statusFilter.value, 0, 100)).items
  if (!feedbacks.value.some((item) => item.id === selected.value?.feedback.id)) {
    const first = feedbacks.value[0]
    selected.value = first ? await props.api.getFeedback(props.workspaceId, first.id) : null
  }
}

async function selectFeedback(feedbackId: string) {
  error.value = ''
  try {
    selected.value = await props.api.getFeedback(props.workspaceId, feedbackId)
  } catch (cause) {
    error.value = messageOf(cause)
  }
}

async function loadClaimsForFeedback() {
  if (!canReadClaims.value || !canCreateFeedback.value) return
  claims.value = (await props.api.listClaims(props.workspaceId, '', 0, 100)).items
}

async function loadPlans() {
  if (!canManageFeedback.value || !props.permissions.includes('PLAN_READ')) return
  plans.value = (await props.api.listPlans(props.workspaceId, 0, 100)).items
}

function onClaimSelected() {
  const claim = claims.value.find((item) => item.id === createForm.claimId)
  if (!claim) return
  createForm.assetId = claim.assetId
  createForm.versionId = claim.assetVersionId
  createForm.releaseId = claim.releaseId
}

async function submitFeedback() {
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    if (!feedbackRequestKey.value) feedbackRequestKey.value = crypto.randomUUID()
    selected.value = await props.api.createFeedback(props.workspaceId, feedbackRequestKey.value, {
      assetId: createForm.assetId.trim(),
      versionId: createForm.versionId.trim(),
      releaseId: createForm.releaseId.trim() || null,
      claimId: createForm.claimId || null,
      scenario: createForm.scenario.trim(),
      content: createForm.content.trim(),
    })
    feedbackRequestKey.value = ''
    createForm.scenario = ''
    createForm.content = ''
    notice.value = '反馈已登记并绑定具体版本'
    await loadFeedback()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function triage() {
  if (!selected.value) return
  await runFeedbackAction('triage', {
    lockVersion: selected.value.feedback.lockVersion,
    note: triageNote.value.trim(),
  })
  triageNote.value = ''
}

async function createAction() {
  if (!selected.value) return
  const deadlineAt = actionForm.deadlineAt ? utcFromWorkspace(actionForm.deadlineAt, props.timezone || 'UTC') : null
  await runFeedbackAction('actions', {
    lockVersion: selected.value.feedback.lockVersion,
    actionType: actionForm.actionType,
    summary: actionForm.summary.trim(),
    targetAssetId: actionForm.targetAssetId.trim() || null,
    planId: actionForm.planId || null,
    requirementTitle: actionForm.requirementTitle.trim() || null,
    requirementType: actionForm.requirementType.trim() || null,
    quantity: actionForm.quantity,
    deadlineAt,
  })
}

async function closeFeedback() {
  if (!selected.value) return
  await runFeedbackAction('close', {
    lockVersion: selected.value.feedback.lockVersion,
    resolution: closeResult.value.trim(),
  })
  closeResult.value = ''
}

async function rejectFeedback() {
  if (!selected.value) return
  await runFeedbackAction('reject', {
    lockVersion: selected.value.feedback.lockVersion,
    reason: rejectReason.value.trim(),
  })
  rejectReason.value = ''
}

async function reopenFeedback() {
  if (!selected.value) return
  await runFeedbackAction('reopen', {
    lockVersion: selected.value.feedback.lockVersion,
    reason: reopenReason.value.trim(),
  })
  reopenReason.value = ''
}

async function runFeedbackAction(
  action: 'triage' | 'actions' | 'close' | 'reject' | 'reopen',
  body: Record<string, unknown>,
) {
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    selected.value = await props.api.feedbackAction(props.workspaceId, selected.value!.feedback.id, action, body)
    notice.value = '反馈状态和历史已更新'
    await loadFeedback()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function loadExport() {
  busy.value = true
  error.value = ''
  try {
    exportResult.value = await props.api.businessExport(props.workspaceId)
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 退出、切空间或离开面板后忽略迟到的下载。 */
let live = true
onBeforeUnmount(() => { live = false })

/** 明细始终向服务器请求，不能从已有数量摘要推断。 */
async function downloadDetails() {
  if (!canExport.value || busy.value) return
  const workspaceId = props.workspaceId
  busy.value = true
  error.value = ''
  try {
    const blob = await props.api.downloadBusinessDetails(workspaceId)
    if (live && canExport.value && props.workspaceId === workspaceId) saveBlob(blob, `business-${workspaceId}.json`)
  } catch (cause) {
    if (live && props.workspaceId === workspaceId) error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

function downloadExport() {
  if (!exportResult.value) return
  const blob = new Blob([JSON.stringify(exportResult.value, null, 2)], { type: 'application/json;charset=utf-8' })
  saveBlob(blob, `content-ai-ops-export-${props.workspaceId}.json`)
}

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    await Promise.all([loadFeedback(), loadClaimsForFeedback(), loadPlans()])
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    loading.value = false
  }
}

onMounted(() => void loadAll())
</script>

<template>
  <section :aria-busy="loading || busy" class="page-section feedback-page">
    <div class="page-heading">
      <div>
        <h1>反馈与导出</h1>
        <p class="muted">{{ canReadFeedback ? '按版本跟进反馈。关闭或不采纳时，请记录处理结果或理由。' : '只导出当前角色有权查看的数据。' }}</p>
      </div>
    </div>
    <RequestFeedback :error="error" :notice="notice" :pending="busy || loading" reload-label="重新读取当前状态" @reload="loadAll()" />
    <p v-if="loading" role="status">正在加载反馈与导出数据…</p>

    <form v-if="canCreateFeedback" class="panel form-stack feedback-create" @submit.prevent="submitFeedback">
      <h2>提交使用反馈</h2>
      <div class="config-grid">
        <label v-if="canReadClaims">从领取记录带入
          <select v-model="createForm.claimId" :disabled="busy" @change="onClaimSelected">
            <option value="">不关联领取记录</option>
            <option v-for="claim in claims" :key="claim.id" :value="claim.id">{{ claim.title }} · {{ local(claim.claimedAt) }}</option>
          </select>
        </label>
        <label>资产 ID<input v-model="createForm.assetId" required :disabled="busy" /></label>
        <label>版本 ID<input v-model="createForm.versionId" required :disabled="busy" /></label>
        <label>清单 ID（可选）<input v-model="createForm.releaseId" :disabled="busy" /></label>
        <label class="wide-label">使用场景<input v-model="createForm.scenario" required maxlength="512" :disabled="busy" placeholder="例如顾问在招生咨询中使用" /></label>
        <label class="wide-label">反馈内容<textarea v-model="createForm.content" required maxlength="4000" :disabled="busy" rows="3" /></label>
      </div>
      <button class="primary" type="submit" :disabled="busy">提交反馈</button>
    </form>

    <div v-if="canReadFeedback" class="feedback-layout">
      <div>
        <div class="inline-form feedback-filter">
          <label>状态筛选
            <select v-model="statusFilter" @change="loadFeedback">
              <option value="">全部</option>
              <option value="OPEN">待处理</option>
              <option value="TRIAGED">已分流</option>
              <option value="ACTIONED">已转行动</option>
              <option value="CLOSED">已关闭</option>
              <option value="REJECTED">不采纳</option>
            </select>
          </label>
        </div>
        <div class="table-panel" tabindex="0" role="region" aria-label="反馈与导出明细，可横向滚动">
          <table>
            <thead><tr><th>场景</th><th>版本</th><th>状态</th><th>更新时间</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="item in feedbacks" :key="item.id">
                <td>{{ item.scenario }}<br /><span class="mono">{{ item.content.slice(0, 36) }}</span></td>
                <td class="mono">{{ item.assetVersionId }}</td>
                <td><span class="status-tag" :class="{ danger: item.status === 'REJECTED', pending: item.status === 'OPEN' }">{{ statusLabels[item.status] }}</span></td>
                <td>{{ local(item.updatedAt) }}</td>
                <td><button class="secondary" type="button" @click="selectFeedback(item.id)">查看</button></td>
              </tr>
              <tr v-if="!loading && !error && !feedbacks.length"><td colspan="5" class="empty">当前没有可见反馈</td></tr>
            </tbody>
          </table>
        </div>
      </div>

      <article v-if="selected" class="panel feedback-detail">
        <div class="plan-summary__heading">
          <div><h2>{{ selected.feedback.scenario }}</h2><p class="muted">{{ selected.feedback.content }}</p></div>
          <span class="status-tag" :class="{ danger: selected.feedback.status === 'REJECTED', pending: selected.feedback.status === 'OPEN' }">{{ statusLabels[selected.feedback.status] }}</span>
        </div>
        <dl class="version-facts">
          <dt>绑定版本</dt><dd class="mono">{{ selected.feedback.assetId }} / {{ selected.feedback.assetVersionId }}</dd>
          <dt>清单/领取</dt><dd class="mono">{{ selected.feedback.releaseId || '未关联' }} / {{ selected.feedback.claimId || '未关联' }}</dd>
          <dt>当前结论</dt><dd>{{ selected.feedback.resolution || '尚未形成结论' }}</dd>
        </dl>

        <template v-if="canManageFeedback">
          <form v-if="selected.feedback.status === 'OPEN'" class="feedback-action-form" @submit.prevent="triage">
            <h3>分流</h3>
            <textarea v-model="triageNote" required maxlength="4000" rows="2" placeholder="分流说明或处理方向" :disabled="busy" />
            <button class="secondary" type="submit" :disabled="busy || !triageNote.trim()">保存分流</button>
          </form>

          <form v-if="selected.feedback.status === 'OPEN' || selected.feedback.status === 'TRIAGED'" class="feedback-action-form" @submit.prevent="createAction">
            <h3>转为后续行动</h3>
            <div class="config-grid">
              <label>行动类型
                <select v-model="actionForm.actionType" :disabled="busy">
                  <option value="REVISION">修订既有资产</option>
                  <option value="NEXT_ROUND">转下一轮需求</option>
                  <option value="NO_ACTION">不产生变更</option>
                </select>
              </label>
              <label>目标资产 ID（修订必填）<input v-model="actionForm.targetAssetId" :disabled="busy" /></label>
              <label v-if="actionForm.actionType === 'NEXT_ROUND'">下一轮计划
                <select v-model="actionForm.planId" :disabled="busy">
                  <option value="">请选择草稿计划</option>
                  <option v-for="plan in plans" :key="plan.id" :value="plan.id" :disabled="plan.status !== 'DRAFT'">{{ plan.title }} · {{ plan.status }}</option>
                </select>
              </label>
              <label v-if="actionForm.actionType === 'NEXT_ROUND'">需求标题<input v-model="actionForm.requirementTitle" :disabled="busy" /></label>
              <label v-if="actionForm.actionType === 'NEXT_ROUND'">资料类型<input v-model="actionForm.requirementType" :disabled="busy" /></label>
              <label v-if="actionForm.actionType === 'NEXT_ROUND'">数量<input v-model.number="actionForm.quantity" type="number" min="1" max="100" :disabled="busy" /></label>
              <label v-if="actionForm.actionType === 'NEXT_ROUND'">需求截止时间<input v-model="actionForm.deadlineAt" type="datetime-local" :disabled="busy" /></label>
              <label class="wide-label">行动说明<input v-model="actionForm.summary" required maxlength="2000" :disabled="busy" /></label>
            </div>
            <button class="primary" type="submit" :disabled="busy">登记行动</button>
          </form>

          <form v-if="selected.feedback.status !== 'CLOSED' && selected.feedback.status !== 'REJECTED'" class="feedback-action-form" @submit.prevent="closeFeedback">
            <h3>关闭反馈</h3>
            <textarea v-model="closeResult" required maxlength="4000" rows="2" placeholder="关闭结果、证据或交付物" :disabled="busy" />
            <button class="primary" type="submit" :disabled="busy || !closeResult.trim()">关闭</button>
          </form>

          <form v-if="selected.feedback.status === 'OPEN' || selected.feedback.status === 'TRIAGED' || selected.feedback.status === 'ACTIONED'" class="feedback-action-form" @submit.prevent="rejectFeedback">
            <h3>不采纳</h3>
            <textarea v-model="rejectReason" required maxlength="4000" rows="2" placeholder="不采纳理由" :disabled="busy" />
            <button class="secondary danger-button" type="submit" :disabled="busy || !rejectReason.trim()">标记不采纳</button>
          </form>

          <form v-if="selected.feedback.status === 'CLOSED' || selected.feedback.status === 'REJECTED'" class="feedback-action-form" @submit.prevent="reopenFeedback">
            <h3>重新打开</h3>
            <textarea v-model="reopenReason" required maxlength="4000" rows="2" placeholder="重开理由" :disabled="busy" />
            <button class="secondary" type="submit" :disabled="busy || !reopenReason.trim()">重开</button>
          </form>
        </template>

        <h3>转出行动</h3>
        <div v-for="action in selected.actions" :key="action.id" class="review-result">
          <strong>{{ actionLabels[action.actionType] }}</strong><p>{{ action.summary }}</p>
          <span class="mono">{{ action.planId ? `计划 ${action.planId} · 需求 ${action.requirementId}` : action.targetAssetId ? `资产 ${action.targetAssetId}` : '无后续对象' }}</span>
        </div>
        <p v-if="!selected.actions.length" class="muted">尚未转出行动</p>

        <h3>处理时间线</h3>
        <ol class="timeline-list">
          <li v-for="event in selected.events" :key="event.id"><strong>{{ eventLabels[event.eventType] }}</strong><span>{{ local(event.createdAt) }}</span><p>{{ event.detail }}</p></li>
        </ol>
      </article>
    </div>

    <section v-if="canExport" class="panel export-panel">
      <div class="plan-summary__heading">
        <div><h2>业务导出</h2><p class="muted">摘要提供数量和文件清单。JSON 明细按当前权限导出各类业务记录和有效文件摘要，不包含文件正文、内部存储路径或登录凭证。</p></div>
        <button class="secondary" type="button" :disabled="busy" @click="downloadDetails">下载业务明细 JSON</button>
        <button class="primary" type="button" :disabled="busy" @click="loadExport">生成导出摘要</button>
      </div>
      <template v-if="exportResult">
        <div class="metric-grid export-metrics">
          <article v-for="(value, key) in exportResult.counts" :key="key"><span>{{ key }}</span><strong>{{ value }}</strong></article>
        </div>
        <p v-if="props.permissions.includes('FILE_READ') && !exportResult.fileManifestComplete" class="notice">摘要最多展示 1000 项。请下载业务明细查看全部可见的有效文件。</p>
        <div class="version-actions"><button class="secondary" type="button" @click="downloadExport">下载 JSON 摘要</button></div>
        <div v-if="exportResult.fileManifest.length" class="table-panel" tabindex="0" role="region" aria-label="反馈与导出明细，可横向滚动">
          <table>
            <thead><tr><th>文件</th><th>大小</th><th>安全状态</th><th>SHA-256</th></tr></thead>
            <tbody>
              <tr v-for="file in exportResult.fileManifest" :key="file.fileId">
                <td>{{ file.originalName }}<br /><span class="mono">{{ file.fileId }}</span></td><td>{{ file.sizeBytes }} 字节</td><td>{{ file.securityStatus }}</td><td class="mono">{{ file.sha256 }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </section>
  </section>
</template>
