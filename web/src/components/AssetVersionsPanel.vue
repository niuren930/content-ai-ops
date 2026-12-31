<script setup lang="ts">
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf } from '../api/feedback'
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ApiError } from '../api/client'
import { localInWorkspace, utcFromWorkspace, workspaceTime } from '../api/time'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetFile, AssetVersion, PublicationScope, ReviewerOption, VersionContent, VersionDecision, WorkspacePermission } from '../types/api'

const props = defineProps<{
  api: PlatformApi; workspaceId: string; asset: Asset; files: AssetFile[]; userId: string; permissions: WorkspacePermission[]; operator: boolean; timezone?: string
  /** 关联文件读取失败时保留版本表单，不能误导用户再次上传。 */
  filesError?: string
}>()
const emit = defineEmits<{ (event: 'changed'): void }>()
const versions = ref<AssetVersion[]>([])
const selectedId = ref('')
const selected = computed(() => versions.value.find((version) => version.id === selectedId.value) ?? null)
/** 仅以资产正式版指针区分当前生效版本，不能把较新的送审稿当作正式版。 */
const versionGroups = computed(() => [
  { name: '当前正式版', rows: versions.value.filter(v => v.id === props.asset.currentVersionId) },
  { name: '待处理稿件', rows: versions.value.filter(v => v.id !== props.asset.currentVersionId && !['PUBLISHED', 'WITHDRAWN'].includes(v.status)) },
  { name: '历史版本', rows: versions.value.filter(v => v.id !== props.asset.currentVersionId && ['PUBLISHED', 'WITHDRAWN'].includes(v.status)) },
].filter(group => group.rows.length))
const decisions = ref<VersionDecision[]>([])
const historyHasMore = ref(false)
let historyPage = 0
const reviewers = ref<ReviewerOption[]>([])
/** 一次只读取一页，当前选择独立于后续加载状态。 */
const nextReviewerPage = ref(0)
/** 查询失败保留已有选项，重试仍请求失败页。 */
const reviewerError = ref('')
/** 禁止重复请求同一页。 */
const reviewerLoading = ref(false)
/** 失效的权限上下文不能重新开启送审入口。 */
let reviewerSequence = 0
const canPrepare = ref(false)
const reviewerId = ref('')
const selectedFiles = ref<string[]>([])
const previousVersionId = ref('')
const busy = ref(false)
const error = ref('')
const notice = ref('')
const hasMore = ref(false)
let page = 0
let historySequence = 0
let live = true
let lastCreation = ''
let requestKey = ''
const reason = ref('')
const withdrawalConfirmed = ref(false)
const checks = reactive<Record<string, boolean>>({})
const form = reactive({ title: props.asset.title, typeCode: 'document', tags: '', sourceType: '自制', sourceName: '', author: '', acquisitionMethod: '', acquiredAt: '', reference: '', evidence: '', purposes: ['INTERNAL'], audiences: '', channels: '本地受控入口', regions: '', validFrom: '', validUntil: '' })
const publication = reactive({ purpose: 'INTERNAL' as PublicationScope['purpose'], audience: '', channel: 'LOCAL', region: '', from: '', until: '' })
const stateLabels: Record<string, string> = { DRAFT: '草稿', IN_REVIEW: '待审核', CHANGES_REQUESTED: '已退回', APPROVED: '审核通过', PUBLISHED: '正式版本', WITHDRAWN: '已撤回', UNKNOWN: '授权未知', VERIFIED: '许可已核验', DENIED: '许可不通过', REVOKED: '许可已撤销', LICENSE_VERIFIED: '许可核验通过', LICENSE_DENIED: '许可核验不通过', LICENSE_REVOKED: '许可撤销' }
const itemLabels: Record<string, string> = { CONTENT_CORRECT: '内容准确完整', FORMAT_READABLE: '格式完整可读', PURPOSE_MATCH: '符合目标用途' }
const label = (value: string) => stateLabels[value] ?? value
const itemLabel = (value: string) => itemLabels[value] ?? value
const can = (permission: WorkspacePermission) => props.permissions.includes(permission)
const csv = (value: string) => [...new Set(value.split(/[,，]/).map((item) => item.trim()).filter(Boolean))]
const iso = (value: string) => utcFromWorkspace(value, props.timezone ?? 'UTC')
const localTime = (value: string | null | undefined) => localInWorkspace(value, props.timezone ?? 'UTC')
const availableReviewers = computed(() => reviewers.value.filter((reviewer) => reviewer.id !== selected.value?.createdBy))
const canReview = computed(() => can('ASSET_REVIEW') && selected.value?.status === 'IN_REVIEW' && selected.value.reviewerId === props.userId && selected.value.createdBy !== props.userId)

onUnmounted(() => { live = false; historySequence += 1 })

async function choose(version: AssetVersion) {
  selectedId.value = version.id
  reason.value = ''
  reviewerId.value = ''
  withdrawalConfirmed.value = false
  Object.keys(checks).forEach((key) => delete checks[key])
  for (const item of version.content.acceptanceItems ?? []) checks[item] = false
  const source = version.content.sourceLicense
  publication.purpose = source.purposes.find((value) => ['INTERNAL', 'EXTERNAL', 'RESTRICTED'].includes(value)) as PublicationScope['purpose'] ?? 'INTERNAL'
  publication.audience = source.audiences[0] ?? ''
  publication.channel = source.channels[0] ?? ''
  publication.region = source.regions[0] ?? ''
  publication.from = localTime(source.validFrom)
  publication.until = localTime(source.validUntil)
  const sequence = ++historySequence
  decisions.value = []
  historyHasMore.value = false
  historyPage = 0
  try {
    const result = await props.api.versionDecisions(props.workspaceId, props.asset.id, version.id)
    if (live && sequence === historySequence) { decisions.value = result.items; historyHasMore.value = result.hasMore }
  } catch (failure) {
    if (live && sequence === historySequence) error.value = errorMessageOf(failure, '加载审核历史失败')
  }
}

async function load(preferredId = selectedId.value) {
  const result = await props.api.listVersions(props.workspaceId, props.asset.id)
  if (!live) return
  versions.value = result.items
  page = 0
  hasMore.value = result.hasMore
  const version = versions.value.find((v) => v.id === preferredId) ?? versions.value.find((v) => v.id === props.asset.currentVersionId) ?? versions.value[0]
  if (version) await choose(version)
}

async function more() {
  busy.value = true
  try {
    const result = await props.api.listVersions(props.workspaceId, props.asset.id, page + 1)
    if (!live) return
    versions.value = [...versions.value, ...result.items.filter((v) => !versions.value.some((old) => old.id === v.id))]
    page = result.page
    hasMore.value = result.hasMore
  } catch (failure) { if (live) error.value = errorMessageOf(failure, '加载版本失败') }
  finally { if (live) busy.value = false }
}

async function moreHistory() {
  const version = selected.value
  if (!version || busy.value) return
  const sequence = historySequence
  busy.value = true
  try {
    const result = await props.api.versionDecisions(props.workspaceId, props.asset.id, version.id, historyPage + 1)
    if (!live || sequence !== historySequence) return
    decisions.value = [...decisions.value, ...result.items.filter((decision) => !decisions.value.some((old) => old.id === decision.id))]
    historyPage = result.page; historyHasMore.value = result.hasMore
  } catch (failure) { if (live && sequence === historySequence) error.value = errorMessageOf(failure, '加载审核历史失败') }
  finally { if (live) busy.value = false }
}

async function run(operation: () => Promise<AssetVersion>, message: string) {
  if (busy.value) return
  busy.value = true; error.value = ''; notice.value = ''
  try {
    const version = await operation()
    if (!live) return
    await load(version.id)
    if (live) { notice.value = message; emit('changed') }
  } catch (failure) { if (live) error.value = errorMessageOf(failure, '操作失败') }
  finally { if (live) busy.value = false }
}

async function refresh() {
  if (busy.value) return
  busy.value = true; error.value = ''; notice.value = ''
  try { await load(); if (live) notice.value = '状态已刷新' }
  catch (failure) { if (live) error.value = errorMessageOf(failure, '刷新失败') }
  finally { if (live) busy.value = false }
}

function create() {
  if (props.filesError || !canPrepare.value) return
  try {
  const content: VersionContent = {
    title: form.title, typeCode: form.typeCode, tags: csv(form.tags), fileIds: [...selectedFiles.value],
    sourceLicense: { sourceType: form.sourceType, sourceName: form.sourceName, author: form.author, acquisitionMethod: form.acquisitionMethod,
      acquiredAt: iso(form.acquiredAt), reference: form.reference, evidence: form.evidence, purposes: [...form.purposes], audiences: csv(form.audiences),
      channels: csv(form.channels), regions: csv(form.regions), validFrom: iso(form.validFrom), validUntil: iso(form.validUntil) },
  }
  const parent = previousVersionId.value || null
  const body = JSON.stringify({ content, parent })
  if (lastCreation !== body || !requestKey) { lastCreation = body; requestKey = crypto.randomUUID() }
  void run(() => props.api.createVersion(props.workspaceId, props.asset.id, requestKey, content, parent), '新版本已登记，仍需独立审核和许可核验。')
  } catch (failure) { error.value = errorMessageOf(failure, '时间格式无效') }
}

function action(kind: 'submit' | 'review' | 'license' | 'publish' | 'withdraw', extra: object, message: string) {
  const version = selected.value
  if (!version) return
  void run(() => props.api.versionAction(props.workspaceId, props.asset.id, version.id, kind, { lockVersion: version.lockVersion, ...extra }), message)
}

function publish() {
  try {
  const from = iso(publication.from)
  const until = iso(publication.until)
  if (from && until) action('publish', { scope: { ...publication, from, until } }, '此版本已成为正式版。对外领取仍须通过发布清单和开放窗口。')
  } catch (failure) { error.value = errorMessageOf(failure, '时间格式无效') }
}

async function download(fileId: string) {
  const version = selected.value
  if (!version) return
  try {
    const blob = await props.api.downloadVersionFile(props.workspaceId, props.asset.id, version.id, fileId)
    if (!live) return
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url; anchor.download = props.files.find((file) => file.fileId === fileId)?.originalName ?? `${version.content.title}-v${version.number}`
    anchor.click(); setTimeout(() => URL.revokeObjectURL(url), 0)
  } catch (failure) { if (live) error.value = errorMessageOf(failure, '下载失败') }
}

/** 第一页同时校验受限制作人的资产归属，额外页由用户主动请求。 */
async function readReviewers() {
  if (!can('ASSET_WRITE') || reviewerLoading.value || nextReviewerPage.value < 0) return
  const sequence = ++reviewerSequence
  const index = nextReviewerPage.value
  reviewerLoading.value = true
  reviewerError.value = ''
  try {
    const result = await props.api.listReviewers(props.workspaceId, props.asset.id, index)
    if (!live || sequence !== reviewerSequence) return
    const entries = new Map(reviewers.value.map(entry => [entry.id, entry]))
    for (const entry of result.items) entries.set(entry.id, entry)
    nextReviewerPage.value = result.hasMore && entries.size > reviewers.value.length ? index + 1 : -1
    reviewers.value = [...entries.values()]
    canPrepare.value = true
  } catch (failure) {
    if (!live || sequence !== reviewerSequence) return
    if (failure instanceof ApiError && [403, 404].includes(failure.status)) {
      canPrepare.value = false
      reviewers.value = []
      reviewerId.value = ''
      nextReviewerPage.value = -1
    } else reviewerError.value = errorMessageOf(failure, '读取审核人失败')
  } finally {
    if (live && sequence === reviewerSequence) reviewerLoading.value = false
  }
}

/** 无文件读取权限时版本区直接可见。按资产、成员和写权限重新核对审核人范围。 */
watch([() => props.workspaceId, () => props.asset.id, () => props.userId, () => can('ASSET_WRITE'), () => props.operator], () => {
  reviewerSequence++
  nextReviewerPage.value = 0
  reviewerLoading.value = canPrepare.value = false
  reviewerError.value = reviewerId.value = ''
  reviewers.value = []
  if (can('ASSET_WRITE')) void readReviewers()
}, { immediate: true, flush: 'sync' })

onMounted(async () => {
  busy.value = true
  try {
    await load()
  } catch (failure) {
    if (live) error.value = errorMessageOf(failure, '加载版本失败')
  } finally { if (live) busy.value = false }
})
</script>

<template>
  <section class="page-section panel version-panel">
    <div class="page-heading"><div><h2>版本、许可与审核</h2><p class="muted">新稿独立登记，旧版和历史审核记录保留。上传文件不等于审核通过。</p><p class="muted">时间按工作空间时区 {{ props.timezone ?? 'UTC' }} 填写，结束时刻不包含在有效范围内。</p></div></div>
    <RequestFeedback :error="error" :notice="notice" :pending="busy" reload-label="重新读取版本状态" @reload="refresh()" />
    <div class="inline-form version-toolbar">
      <label>查看版本<select :value="selectedId" :disabled="busy" @change="choose(versions.find(v => v.id === ($event.target as HTMLSelectElement).value)!)">
        <option v-if="!versions.length" value="">尚无版本</option>
        <optgroup v-for="group in versionGroups" :key="group.name" :label="group.name">
          <option v-for="version in group.rows" :key="version.id" :value="version.id">v{{ version.number }} · {{ label(version.status) }}{{ version.id === props.asset.currentVersionId ? ' · 当前正式版' : '' }}</option>
        </optgroup>
      </select></label>
      <button class="secondary" type="button" :disabled="busy" @click="refresh">刷新版本</button>
      <button v-if="hasMore" class="secondary" type="button" :disabled="busy" @click="more">更多版本</button>
    </div>

    <p v-if="reviewerError" role="alert">{{ reviewerError }} <button class="quiet" type="button" @click="readReviewers">重试加载审核人</button></p>
    <div v-if="selected" class="version-detail">
      <h3>{{ selected.content.title }} · v{{ selected.number }}</h3>
      <p v-if="selected.id === asset.currentVersionId">当前正式版 · 实际领取还需符合发放范围和开放窗口。</p>
      <p v-else-if="asset.currentVersionId" class="muted">正在查看其他版本，当前正式版未变更。</p>
      <p>{{ label(selected.status) }} / {{ label(selected.licenseStatus) }}</p>
      <p v-if="selected.reviewComment">审核意见：{{ selected.reviewComment }}</p>
      <details><summary>来源与许可声明</summary><dl class="version-facts">
        <dt>来源与作者</dt><dd>{{ selected.content.sourceLicense.sourceName || '待补充' }} / {{ selected.content.sourceLicense.author || '待补充' }}</dd>
        <dt>取得方式</dt><dd>{{ selected.content.sourceLicense.acquisitionMethod || '待补充' }}</dd>
        <dt>出处与证据</dt><dd>{{ selected.content.sourceLicense.reference || '待补充' }} / {{ selected.content.sourceLicense.evidence || '待补充' }}</dd>
        <dt>允许用途</dt><dd>{{ selected.content.sourceLicense.purposes.join('、') || '未知' }}</dd>
        <dt>受众 / 渠道 / 地域</dt><dd>{{ selected.content.sourceLicense.audiences.join('、') }} / {{ selected.content.sourceLicense.channels.join('、') }} / {{ selected.content.sourceLicense.regions.join('、') }}</dd>
        <dt>有效期</dt><dd>{{ workspaceTime(selected.content.sourceLicense.validFrom, timezone) }} 至 {{ workspaceTime(selected.content.sourceLicense.validUntil, timezone) }}（结束时间不含）</dd>
      </dl></details>
      <div class="version-actions">
        <button v-for="fileId in selected.content.fileIds" :key="fileId" class="secondary" type="button" :disabled="busy || selected.status === 'WITHDRAWN' || ['DENIED','REVOKED'].includes(selected.licenseStatus)" @click="download(fileId)">下载 {{ props.files.find(file => file.fileId === fileId)?.originalName ?? '版本文件' }}</button>
      </div>

      <form v-if="canPrepare && selected.status === 'DRAFT' && (selected.createdBy === props.userId || props.operator)" class="form-stack version-action-form" @submit.prevent="action('submit', { reviewerId }, '已送审，稿件和验收项保持冻结。')">
        <label>独立审核人<select v-model="reviewerId" required :disabled="busy"><option value="" disabled>请选择审核人</option><option v-for="reviewer in availableReviewers" :key="reviewer.id" :value="reviewer.id">{{ reviewer.displayName }}</option></select></label>
        <button v-if="nextReviewerPage > 0" type="button" class="secondary" :disabled="busy || reviewerLoading" @click="readReviewers">{{ reviewerLoading ? '读取中…' : '加载更多审核人' }}</button>
        <p v-if="!availableReviewers.length && nextReviewerPage < 0" class="muted">请管理员配置另一名有效审核人。</p>
        <button class="primary" type="submit" :disabled="busy || !reviewerId">送审此版本</button>
      </form>

      <form v-if="canReview" class="form-stack version-action-form" @submit.prevent="action('review', { approved: true, reason, checks: { ...checks } }, '审核通过，发布仍需许可核验。')">
        <fieldset :disabled="busy"><legend>逐项审核</legend><label v-for="item in selected.content.acceptanceItems" :key="item" class="role-option"><input v-model="checks[item]" type="checkbox" />{{ itemLabel(item) }}</label></fieldset>
        <label>审核结论或退回原因<textarea v-model="reason" required maxlength="1000" /></label>
        <div class="version-actions"><button class="primary" type="submit" :disabled="busy || !reason.trim() || Object.values(checks).some(value => !value)">审核通过</button><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('review', { approved: false, reason, checks: { ...checks } }, '已退回。请以新版本重交，旧稿与意见保留。')">退回修改</button></div>
      </form>

      <div v-if="can('ASSET_PUBLISH') && selected.status !== 'WITHDRAWN' && selected.licenseStatus !== 'REVOKED'" class="form-stack version-action-form">
        <label>许可核验依据<textarea v-model="reason" maxlength="1000" placeholder="记录已核对的权利证据与结论" /></label>
        <div class="version-actions"><template v-if="selected.status !== 'PUBLISHED'"><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('license', { decision: 'VERIFIED', reason }, '许可核验已记录。')">许可核验通过</button><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('license', { decision: 'DENIED', reason }, '许可未通过，禁止发布与新访问。')">许可不通过</button></template><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('license', { decision: 'REVOKED', reason }, '许可已撤销，新访问被阻断。')">撤销许可</button></div>
      </div>

      <form v-if="can('ASSET_PUBLISH') && selected.status === 'APPROVED' && selected.licenseStatus === 'VERIFIED'" class="form-stack version-action-form" @submit.prevent="publish">
        <h3>核对发布范围</h3><div class="version-form-grid">
          <label>用途<select v-model="publication.purpose"><option value="INTERNAL">内部使用</option><option value="EXTERNAL">对外发放</option><option value="RESTRICTED">受限使用</option></select></label>
          <label>受众<input v-model="publication.audience" required maxlength="160" /></label><label>渠道<input v-model="publication.channel" required maxlength="160" /></label><label>地域<input v-model="publication.region" required maxlength="160" /></label>
          <label>使用开始<input v-model="publication.from" type="datetime-local" step="1" required /></label><label>使用结束<input v-model="publication.until" type="datetime-local" step="1" required /></label>
        </div><button class="primary" type="submit" :disabled="busy">确认此版本入库</button>
      </form>
      <div v-if="can('ASSET_WITHDRAW') && selected.status === 'PUBLISHED'" class="form-stack version-action-form">
        <label>撤回原因<textarea v-model="reason" maxlength="1000" /></label>
        <label class="role-option"><input v-model="withdrawalConfirmed" type="checkbox" />已确认撤回 v{{ selected.number }}：新访问将被阻断，已保存的外部副本仍需另行处置。</label>
        <button class="secondary" type="button" :disabled="busy || !reason.trim() || !withdrawalConfirmed" @click="action('withdraw', { reason }, '版本已撤回，新访问被阻断；当前正式版不会自动退回旧稿。')">撤回此版本</button>
      </div>
      <details class="version-history"><summary>审核与许可历史</summary><p v-if="!decisions.length" class="muted">尚无审核或核验结论。</p><article v-for="decision in decisions" :key="decision.id"><strong>{{ label(decision.decision) }}</strong> · {{ workspaceTime(decision.createdAt, timezone) }}<p>{{ decision.reason }}</p><p v-for="(passed, item) in decision.checks" :key="item">{{ itemLabel(String(item)) }}：{{ passed ? '通过' : '有问题' }}</p></article><button v-if="historyHasMore" class="secondary" type="button" :disabled="busy" @click="moreHistory">更多审核历史</button></details>
    </div>

    <details v-if="canPrepare" class="new-version"><summary>登记新稿或退回后的修订版本</summary>
      <form class="form-stack" @submit.prevent="create">
        <div class="version-form-grid"><label>版本标题<input v-model="form.title" required maxlength="512" /></label><label>资料类型<input v-model="form.typeCode" required pattern="[a-zA-Z0-9._\-]{1,64}" /></label><label>标签（逗号分隔）<input v-model="form.tags" /></label><label>修订来源<select v-model="previousVersionId"><option value="">首次登记 / 独立新稿</option><option v-for="version in versions" :key="version.id" :value="version.id">v{{ version.number }} · {{ version.content.title }}</option></select></label></div>
        <fieldset :disabled="busy"><legend>锁定本版本文件</legend>
          <p v-if="filesError" role="alert">读取文件失败，请返回文件区刷新状态后再登记。</p>
          <p v-else-if="!props.files.length" class="muted">请先在资产文件区上传文件。</p>
          <label v-for="file in props.files" :key="file.fileId" class="role-option"><input v-model="selectedFiles" type="checkbox" :value="file.fileId" :disabled="['INFECTED','SCAN_FAILED'].includes(file.securityStatus)" />{{ file.originalName }}（{{ file.uploadStatus === 'IMPORTED' ? '已登记' : '待登记' }}）</label>
        </fieldset>
        <details><summary>填写来源与许可声明</summary><p class="muted">可以先保留未知许可。核验前须补全，缺少资料时创建补全信息的新版本；一份声明必须覆盖本版本所选全部文件。</p><div class="version-form-grid">
          <label>来源类型<input v-model="form.sourceType" maxlength="2000" /></label><label>来源名称<input v-model="form.sourceName" maxlength="2000" /></label><label>作者或机构<input v-model="form.author" maxlength="2000" /></label><label>取得方式<input v-model="form.acquisitionMethod" maxlength="2000" /></label><label>取得时间<input v-model="form.acquiredAt" type="datetime-local" step="1" /></label><label>出处<input v-model="form.reference" maxlength="2000" /></label><label>许可证据或内部权属依据<input v-model="form.evidence" maxlength="2000" /></label><fieldset><legend>允许用途</legend><label class="role-option"><input v-model="form.purposes" type="checkbox" value="INTERNAL" />内部使用</label><label class="role-option"><input v-model="form.purposes" type="checkbox" value="EXTERNAL" />对外发放</label><label class="role-option"><input v-model="form.purposes" type="checkbox" value="RESTRICTED" />受限使用</label></fieldset><label>允许受众（逗号分隔）<input v-model="form.audiences" /></label><label>允许渠道（逗号分隔）<input v-model="form.channels" /></label><label>允许地域（逗号分隔）<input v-model="form.regions" /></label><label>许可开始<input v-model="form.validFrom" type="datetime-local" step="1" /></label><label>许可结束（不含此刻）<input v-model="form.validUntil" type="datetime-local" step="1" /></label>
        </div></details>
        <button class="primary" type="submit" :disabled="busy || !!filesError || !selectedFiles.length">确认登记为独立新版本</button>
      </form>
    </details>
  </section>
</template>
