<script setup lang="ts">
import QualityHistory from './QualityHistory.vue'
import type { QualityCheck } from '../types/industry'
import MetadataSuggestions from './MetadataSuggestions.vue'
import { scanConfigKey } from '../composables/useScanner'
import VersionComparison from './VersionComparison.vue'
import { useContentType } from '../composables/useContentTypes'
import BusinessFieldsEditor from './BusinessFieldsEditor.vue'
import { fieldRows, fieldSnapshot, fieldSummary } from './businessFields'
import ReleaseEditor from './ReleaseEditor.vue'
import ContentCodeInput from './ContentCodeInput.vue'
import { channelLabel, defaultPurpose, defaultType, dictionaryLabel, itemLabel, localChannel, licensePurposes, purposes, typeLabel } from '../constants/contentDictionary'
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf } from '../api/feedback'
import { computed, inject, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ApiError } from '../api/client'
import { localInWorkspace, utcFromWorkspace, workspaceTime } from '../api/time'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetFile, AssetVersion, MetadataSuggestion, PublicationScope, ReviewerOption, VersionContent, VersionDecision, WorkspacePermission } from '../types/api'

const props = defineProps<{
  api: PlatformApi; workspaceId: string; asset: Asset; files: AssetFile[]; userId: string; permissions: WorkspacePermission[]; operator: boolean; timezone?: string
  /** 关联文件读取失败时保留版本表单，不能误导用户再次上传。 */
  filesError?: string
  /** 从消息进入时精确定位受派版本，无权时不选择其他稿件。 */
  initialVersionId?: string
}>()
const emit = defineEmits<{ (event: 'changed'): void }>()
/** 从正式版打开清单草稿，取消后仍停留在原版本。 */
const preparingRelease = ref(false)
/** 限定当前空间、资产和已核验的正式版，历史版与纯领取身份不展示入口。 */
const releaseVersion = computed(() => {
  const current = selected.value
  return current && current.workspaceId === props.workspaceId && props.asset.workspaceId === props.workspaceId
    && current.assetId === props.asset.id && props.asset.status !== 'WITHDRAWN' && current.id === props.asset.currentVersionId
    && current.status === 'PUBLISHED' && current.licenseStatus === 'VERIFIED' && current.publication
    && can('ASSET_READ') && can('PLAN_READ') && can('RELEASE_MANAGE') && can('RELEASE_READ') ? current : null
})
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
/** 选中版本独立的检查事实，切换后立即清空。 */
const quality = ref<QualityCheck[]>([])
/** 读取失败不能显示为专业检查通过。 */
const qualityError = ref('')
let live = true
let lastCreation = ''
let requestKey = ''
const reason = ref('')
const withdrawalConfirmed = ref(false)
const checks = reactive<Record<string, boolean>>({})
/** 新版本显式填写业务字段，历史版本保持只读。 */
const businessRows = ref(fieldRows())
/** 仅从当前已加载的可见版本手动带入字段，不沿用旧文件、审核或授权。 */
function copyBusinessFields() {
  const source = selected.value
  if (!canPrepare.value || busy.value || !source || source.workspaceId !== props.workspaceId || source.assetId !== props.asset.id) return
  if (businessRows.value.length) return
  businessRows.value = fieldRows(source.content.businessFields)
  form.typeCode = source.content.typeCode
  previousVersionId.value = source.id
}
const form = reactive({ summary: '', title: props.asset.title, typeCode: defaultType, tags: '', sourceType: '自制', sourceName: '', author: '', acquisitionMethod: '', acquiredAt: '', reference: '', evidence: '', purposes: [defaultPurpose] as string[], audiences: '', channels: localChannel, regions: '', validFrom: '', validUntil: '' })
/** 新稿按当前规则登记，历史审核项固定取版本快照。 */
const formRule = useContentType(() => form.typeCode)
const publication = reactive({ purpose: defaultPurpose as PublicationScope['purpose'], audience: '', channel: localChannel, region: '', from: '', until: '' })
const stateLabels: Record<string, string> = { DRAFT: '草稿', IN_REVIEW: '待审核', CHANGES_REQUESTED: '已退回', APPROVED: '审核通过', PUBLISHED: '正式版本', WITHDRAWN: '已撤回', UNKNOWN: '授权未知', VERIFIED: '许可已核验', DENIED: '许可不通过', REVOKED: '许可已撤销', LICENSE_VERIFIED: '许可核验通过', LICENSE_DENIED: '许可核验不通过', LICENSE_REVOKED: '许可撤销' }
const label = (value: string) => stateLabels[value] ?? value
const can = (permission: WorkspacePermission) => props.permissions.includes(permission)
const csv = (value: string) => [...new Set(value.split(/[,，]/).map((item) => item.trim()).filter(Boolean))]
/** 配置读取失败时保留手工填写，生成前仍需服务端核对权限。 */
const capabilities = inject(scanConfigKey, null)
/** 仅有效创作人可以使用建议。 */
const adviceMode = computed(() => {
  const mode = capabilities?.value?.metadataMode
  return canPrepare.value && can('ASSET_READ') && can('ASSET_WRITE') && can('FILE_READ') && !props.filesError && props.asset.status !== 'WITHDRAWN'
    && (mode === 'RULES' || mode === 'MODEL') ? mode : null
})
/** 浏览其他版本不自动切换修订来源。 */
const adviceSource = computed(() => versions.value.find(item => item.id === previousVersionId.value && item.workspaceId === props.workspaceId && item.assetId === props.asset.id))
/** 只允许选择本次沿用的附件。 */
const adviceFiles = computed(() => props.files.filter(file => selectedFiles.value.includes(file.fileId)))
/** 带入前保存手工值，取消或来源失效后恢复。 */
const applied = ref<{ id: string, file: string, original: { summary: string, tags: string, typeCode: string } }>()
/** 仅勾选的字段可以带入，不复制许可或改动业务字段。 */
function applyAdvice(result: MetadataSuggestion, summary: boolean, type: boolean, tags: string[]) {
  if (busy.value || applied.value || result.engine !== adviceMode.value || result.versionId !== adviceSource.value?.id || !selectedFiles.value.includes(result.fileId)) return
  applied.value = { id: result.id, file: result.fileId, original: { summary: form.summary, tags: form.tags, typeCode: form.typeCode } }
  if (summary) form.summary = result.advice.summary
  if (type) form.typeCode = result.advice.typeCode
  if (tags.length) form.tags = [...new Set([...csv(form.tags), ...tags])].join('，')
}
/** 清除本次建议，防止切换身份或修订来源后沿用。 */
function undoAdvice() {
  if (applied.value) Object.assign(form, applied.value.original)
  applied.value = undefined
}
watch([adviceMode, previousVersionId, () => props.userId, () => props.workspaceId, () => props.asset.id, () => adviceSource.value?.lockVersion], undoAdvice, { flush: 'sync' })
watch(adviceFiles, files => {
  if (applied.value && !files.some(file => file.fileId === applied.value?.file && file.securityStatus === 'CLEAN' && (file.lifecycleStatus ?? 'ACTIVE') === 'ACTIVE')) undoAdvice()
}, { flush: 'sync' })
const iso = (value: string) => utcFromWorkspace(value, props.timezone ?? 'UTC')
const localTime = (value: string | null | undefined) => localInWorkspace(value, props.timezone ?? 'UTC')
const availableReviewers = computed(() => reviewers.value.filter((reviewer) => reviewer.id !== selected.value?.createdBy))
/** 版本身份或有效权限变化时不沿用上一份清单。 */
watch(() => releaseVersion.value?.id, () => { preparingRelease.value = false })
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
  quality.value = []
  qualityError.value = ''
  if (version.content.typeRule?.industry) {
    void props.api.qualityChecks(props.workspaceId, props.asset.id, version.id).then(rows => {
      if (live && sequence === historySequence) quality.value = rows
    }).catch(failure => {
      if (live && sequence === historySequence) qualityError.value = errorMessageOf(failure, '读取行业检查记录失败')
    })
  }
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

async function load(preferredId = selectedId.value || props.initialVersionId) {
  const result = await props.api.listVersions(props.workspaceId, props.asset.id)
  if (!live) return
  versions.value = result.items
  page = 0
  hasMore.value = result.hasMore
  if (preferredId && !versions.value.some(row => row.id === preferredId)) {
    const target = await props.api.getVersion(props.workspaceId, props.asset.id, preferredId)
    if (!live) return
    if (target.id !== preferredId || target.assetId !== props.asset.id || target.workspaceId !== props.workspaceId) throw new Error('指定版本与当前内容不一致，请刷新。')
    versions.value.push(target)
  }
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
    ...(form.summary.trim() ? { summary: form.summary.trim() } : {}),
    ...(applied.value ? { suggestionId: applied.value.id } : {}),
    ...(formRule.value?.industry ? { bindingEpoch: formRule.value.industry.epoch } : {}),
    title: form.title, typeCode: form.typeCode, businessFields: fieldSnapshot(businessRows.value, formRule.value), tags: csv(form.tags), fileIds: [...selectedFiles.value],
    sourceLicense: { sourceType: form.sourceType, sourceName: form.sourceName, author: form.author, acquisitionMethod: form.acquisitionMethod,
      acquiredAt: iso(form.acquiredAt), reference: form.reference, evidence: form.evidence, purposes: [...form.purposes], audiences: csv(form.audiences),
      channels: csv(form.channels), regions: csv(form.regions), validFrom: iso(form.validFrom), validUntil: iso(form.validUntil) },
  }
  const parent = previousVersionId.value || null
  const body = JSON.stringify({ content, parent })
  if (lastCreation !== body || !requestKey) { lastCreation = body; requestKey = crypto.randomUUID() }
  void run(async () => {
    const created = await props.api.createVersion(props.workspaceId, props.asset.id, requestKey, content, parent)
    if (live && content.suggestionId && content.suggestionId === applied.value?.id) undoAdvice()
    return created
  }, '新版本已登记，仍需独立审核和许可核验。')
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
  <ReleaseEditor v-if="preparingRelease && releaseVersion" v-model:busy="busy" :api="api" :workspace-id="workspaceId"
    :timezone="timezone || 'UTC'" :permissions="permissions" :draft="null" :initial-version="releaseVersion"
    @cancel="preparingRelease = false" @saved="preparingRelease = false; notice = '已保存清单草稿。请到内容分发核对清单，由发布负责人锁定、核验渠道并开放领取。'" />
  <section v-else class="page-section panel version-panel">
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
      <p v-if="selected.status === 'WITHDRAWN' || selected.licenseStatus === 'REVOKED'">此版已停用。请停止使用旧副本，核对当前正式版或联系发布负责人。</p>
      <p v-else-if="selected.id === asset.currentVersionId">当前正式版 · 实际领取还需符合发放范围和开放窗口。</p>
      <p v-else-if="asset.currentVersionId" class="muted">正在查看其他版本，当前正式版未变更。</p>
      <p>{{ typeLabel(selected.content.typeCode, selected.content.typeRule) }} · {{ label(selected.status) }} / {{ label(selected.licenseStatus) }}</p>
      <p v-if="selected.publication && selected.status === 'PUBLISHED'" class="muted">{{ purposes[selected.publication.purpose] }} · {{ selected.publication.audience }} · {{ channelLabel(selected.publication.channel) }} · {{ selected.publication.region }} · 使用至 {{ workspaceTime(selected.publication.until, timezone) }}</p>
      <button v-if="releaseVersion" type="button" class="primary" :disabled="busy" @click="preparingRelease = true">发放此正式版</button>
      <p v-if="selected.content.summary" class="version-summary">摘要 · {{ selected.content.summary }}</p>
      <p v-if="selected.content.tags.length" class="muted">版本标签 · {{ selected.content.tags.join('、') }}</p>
      <p v-if="selected.content.suggestionId" class="muted">本版登记时采用了辅助整理建议 · 记录 {{ selected.content.suggestionId.slice(0, 8) }}</p>
      <p v-if="fieldSummary(selected.content.businessFields)" class="muted">业务字段 · {{ fieldSummary(selected.content.businessFields, selected.content.typeRule) }}</p>
      <p v-if="qualityError" role="alert">{{ qualityError }} <button class="quiet" type="button" :disabled="busy" @click="choose(selected)">重新读取记录</button></p>
      <QualityHistory :labels="selected.content.typeRule?.industry?.labels" :checks="quality" :timezone="timezone" />
      <p v-if="selected.status === 'IN_REVIEW'" class="muted">{{ canReview ? '请核对本版附件、业务字段和每一项验收要求。' : '等待指定审核人检查稿件。' }}</p>
      <p v-else-if="selected.status === 'APPROVED' && selected.licenseStatus !== 'VERIFIED'" class="muted">请发布负责人核对许可。许可通过后才能确认入库。</p>
      <p v-else-if="selected.status === 'CHANGES_REQUESTED'" class="muted">请按退回意见登记修订版本，再提交审核。</p>
      <VersionComparison :key="selected.id" :selected="selected" :versions="versions" :current-id="asset.currentVersionId"
        :files="can('FILE_READ') && !filesError ? files : []" :timezone="timezone ?? 'UTC'" />
      <p v-if="selected.reviewComment">审核意见：{{ selected.reviewComment }}</p>
      <details><summary>来源与许可声明</summary><dl class="version-facts">
        <dt>来源与作者</dt><dd>{{ selected.content.sourceLicense.sourceName || '待补充' }} / {{ selected.content.sourceLicense.author || '待补充' }}</dd>
        <dt>取得方式</dt><dd>{{ selected.content.sourceLicense.acquisitionMethod || '待补充' }}</dd>
        <dt>出处与证据</dt><dd>{{ selected.content.sourceLicense.reference || '待补充' }} / {{ selected.content.sourceLicense.evidence || '待补充' }}</dd>
        <dt>允许用途</dt><dd>{{ selected.content.sourceLicense.purposes.map(code => dictionaryLabel(licensePurposes, code)).join('、') || '未知' }}</dd>
        <dt>受众 / 渠道 / 地域</dt><dd>{{ selected.content.sourceLicense.audiences.join('、') }} / {{ selected.content.sourceLicense.channels.map(channelLabel).join('、') }} / {{ selected.content.sourceLicense.regions.join('、') }}</dd>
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
        <fieldset :disabled="busy"><legend>逐项审核</legend><label v-for="item in selected.content.acceptanceItems" :key="item" class="role-option"><input v-model="checks[item]" type="checkbox" />{{ itemLabel(item, selected.content.typeRule) }}</label></fieldset>
        <label>审核结论或退回原因<textarea v-model="reason" required maxlength="1000" /></label>
        <div class="version-actions"><button class="primary" type="submit" :disabled="busy || !reason.trim() || Object.values(checks).some(value => !value)">审核通过</button><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('review', { approved: false, reason, checks: { ...checks } }, '已退回。请以新版本重交，旧稿与意见保留。')">退回修改</button></div>
      </form>

      <div v-if="can('ASSET_PUBLISH') && selected.status !== 'WITHDRAWN' && selected.licenseStatus !== 'REVOKED'" class="form-stack version-action-form">
        <label>许可核验依据<textarea v-model="reason" maxlength="1000" placeholder="记录已核对的权利证据与结论" /></label>
        <div class="version-actions"><template v-if="selected.status !== 'PUBLISHED'"><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('license', { decision: 'VERIFIED', reason }, '许可核验已记录。')">许可核验通过</button><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('license', { decision: 'DENIED', reason }, '许可未通过，禁止发布与新访问。')">许可不通过</button></template><button class="secondary" type="button" :disabled="busy || !reason.trim()" @click="action('license', { decision: 'REVOKED', reason }, '许可已撤销，新访问被阻断。')">撤销许可</button></div>
      </div>

      <form v-if="can('ASSET_PUBLISH') && selected.status === 'APPROVED' && selected.licenseStatus === 'VERIFIED'" class="form-stack version-action-form" @submit.prevent="publish">
        <h3>核对发布范围</h3><div class="version-form-grid">
          <label>用途<select v-model="publication.purpose"><option v-for="(name, code) in purposes" :key="code" :value="code">{{ name }}</option></select></label>
          <label>受众<input v-model="publication.audience" required maxlength="160" /></label><ContentCodeInput v-model="publication.channel" kind="channel" label="渠道" /><label>地域<input v-model="publication.region" required maxlength="160" /></label>
          <label>使用开始<input v-model="publication.from" type="datetime-local" step="1" required /></label><label>使用结束<input v-model="publication.until" type="datetime-local" step="1" required /></label>
        </div><button class="primary" type="submit" :disabled="busy">确认此版本入库</button>
      </form>
      <div v-if="can('ASSET_WITHDRAW') && selected.status === 'PUBLISHED'" class="form-stack version-action-form">
        <label>撤回原因<textarea v-model="reason" maxlength="1000" /></label>
        <label class="role-option"><input v-model="withdrawalConfirmed" type="checkbox" />已确认撤回 v{{ selected.number }}：新访问将被阻断，已保存的外部副本仍需另行处置。</label>
        <button class="secondary" type="button" :disabled="busy || !reason.trim() || !withdrawalConfirmed" @click="action('withdraw', { reason }, '版本已撤回，新访问被阻断；当前正式版不会自动退回旧稿。')">撤回此版本</button>
      </div>
      <details class="version-history"><summary>审核与许可历史</summary><p v-if="!decisions.length" class="muted">尚无审核或核验结论。</p><article v-for="decision in decisions" :key="decision.id"><strong>{{ label(decision.decision) }}</strong> · {{ workspaceTime(decision.createdAt, timezone) }}<p>{{ decision.reason }}</p><p v-for="(passed, item) in decision.checks" :key="item">{{ itemLabel(String(item), selected.content.typeRule) }}：{{ passed ? '通过' : '有问题' }}</p></article><button v-if="historyHasMore" class="secondary" type="button" :disabled="busy" @click="moreHistory">更多审核历史</button></details>
    </div>

    <details v-if="canPrepare" class="new-version"><summary>登记新稿或退回后的修订版本</summary>
      <form class="form-stack" @submit.prevent="create">
        <div class="version-form-grid"><label>版本标题<input v-model="form.title" required maxlength="512" /></label><ContentCodeInput v-model="form.typeCode" kind="type" label="资料类型" /><label>标签（逗号分隔）<input v-model="form.tags" /></label><label>修订来源<select v-model="previousVersionId"><option value="">首次登记 / 独立新稿</option><option v-for="version in versions" :key="version.id" :value="version.id">v{{ version.number }} · {{ version.content.title }}</option></select></label></div>
        <button v-if="selected && fieldSummary(selected.content.businessFields) && !businessRows.length" class="quiet" type="button" :disabled="busy" @click="copyBusinessFields">以 v{{ selected.number }} 为修订来源，带入类型和业务字段</button>
        <label>版本摘要（可选）<textarea v-model="form.summary" maxlength="1000" rows="3" :disabled="busy" placeholder="用一两句话说明本版内容和适用场景" /></label>
        <BusinessFieldsEditor v-model="businessRows" :code="form.typeCode" :disabled="busy" />
        <fieldset :disabled="busy"><legend>锁定本版本文件</legend>
          <p v-if="filesError" role="alert">读取文件失败，请返回文件区刷新状态后再登记。</p>
          <p v-else-if="!props.files.length" class="muted">请先在资产文件区上传文件。</p>
          <label v-for="file in props.files" :key="file.fileId" class="role-option"><input v-model="selectedFiles" type="checkbox" :value="file.fileId" :disabled="['INFECTED','SCAN_FAILED'].includes(file.securityStatus)" />{{ file.originalName }}（{{ file.uploadStatus === 'IMPORTED' ? '已登记' : '待登记' }}）</label>
        </fieldset>
        <div v-if="applied" class="notice" role="status">已带入选中项，请核对上方内容。<button type="button" class="quiet" :disabled="busy" @click="undoAdvice">恢复带入前的摘要、标签和类型</button></div>
        <MetadataSuggestions v-else-if="adviceMode" :key="userId" :mode="adviceMode" :api="api" :workspace-id="workspaceId" :asset-id="asset.id"
          :source="adviceSource" :files="adviceFiles" :busy="busy" @apply="applyAdvice" />
        <details><summary>填写来源与许可声明</summary><p class="muted">可以先保留未知许可。核验前须补全，缺少资料时创建补全信息的新版本；一份声明必须覆盖本版本所选全部文件。</p><div class="version-form-grid">
          <label>来源类型<input v-model="form.sourceType" maxlength="2000" /></label><label>来源名称<input v-model="form.sourceName" maxlength="2000" /></label><label>作者或机构<input v-model="form.author" maxlength="2000" /></label><label>取得方式<input v-model="form.acquisitionMethod" maxlength="2000" /></label><label>取得时间<input v-model="form.acquiredAt" type="datetime-local" step="1" /></label><label>出处<input v-model="form.reference" maxlength="2000" /></label><label>许可证据或内部权属依据<input v-model="form.evidence" maxlength="2000" /></label><fieldset><legend>允许用途</legend><label v-for="(name, code) in purposes" :key="code" class="role-option"><input v-model="form.purposes" type="checkbox" :value="code" />{{ name }}</label><label v-if="adviceMode" class="role-option"><input v-model="form.purposes" type="checkbox" value="AI_METADATA" />AI 辅助整理</label><label v-if="adviceMode === 'MODEL'" class="role-option"><input v-model="form.purposes" type="checkbox" value="AI_QA" />AI 问答选段</label><label v-if="capabilities?.embeddingEnabled" class="role-option"><input type="checkbox" v-model="form.purposes" value="AI_EMBEDDING" />语义索引</label><small v-if="capabilities?.embeddingEnabled" class="muted">仅在证据明确允许时勾选。正式版在有效期内会自动将完整提取的正文分段交给本机向量服务，并保存索引。</small><small v-if="adviceMode" class="muted">仅在证据允许相应用途时勾选。辅助整理供修订使用，问答选段允许本机模型读取正式版原文片段，均须核验许可。</small></fieldset><label>允许受众（逗号分隔）<input v-model="form.audiences" /></label><ContentCodeInput v-model="form.channels" kind="channel" label="允许渠道（逗号分隔）" optional multiple /><label>允许地域（逗号分隔）<input v-model="form.regions" /></label><label>许可开始<input v-model="form.validFrom" type="datetime-local" step="1" /></label><label>许可结束（不含此刻）<input v-model="form.validUntil" type="datetime-local" step="1" /></label>
        </div></details>
        <button class="primary" type="submit" :disabled="busy || !!filesError || !selectedFiles.length">确认登记为独立新版本</button>
      </form>
    </details>
  </section>
</template>

<style scoped>
.new-version .role-option { overflow-wrap: anywhere; }
.version-form-grid { align-items: start; }
.version-summary { overflow-wrap: anywhere; white-space: pre-wrap; }
</style>
