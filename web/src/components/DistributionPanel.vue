<script setup lang="ts">
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf as messageOf } from '../api/feedback'
import { computed, onMounted, reactive, ref } from 'vue'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { PlatformApi } from '../api/platform'
import type {
  Asset,
  AssetVersion,
  CatalogView,
  ClaimView,
  Plan,
  ReleaseItem,
  ReleaseView,
  WorkspacePermission,
} from '../types/api'

const props = defineProps<{
  api: PlatformApi
  workspaceId: string
  timezone: string
  permissions: WorkspacePermission[]
}>()

const canReadReleases = computed(() => props.permissions.includes('RELEASE_READ'))
const canManageRelease = computed(() => props.permissions.includes('RELEASE_MANAGE'))
const canControlRelease = computed(() => props.permissions.includes('RELEASE_CONTROL'))
const canClaim = computed(() => props.permissions.includes('CLAIM_READ'))
const canUseClaim = computed(() => props.permissions.includes('CLAIM_USE'))
const canReadAssets = computed(() => props.permissions.includes('ASSET_READ'))

const activeTab = ref<'releases' | 'catalog' | 'claims'>('releases')
const releases = ref<ReleaseView[]>([])
const selectedRelease = ref<ReleaseView | null>(null)
const plans = ref<Plan[]>([])
const assets = ref<Asset[]>([])
const versions = ref<AssetVersion[]>([])
const catalog = ref<CatalogView[]>([])
const claims = ref<ClaimView[]>([])
const selectedClaim = ref<ClaimView | null>(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')

const showReleaseForm = ref(false)
const editingReleaseId = ref('')
const selectedAssetId = ref('')
const selectedVersionId = ref('')
const releaseRequestKey = ref('')
const selectedItems = ref<ReleaseItem[]>([])

const releaseForm = reactive({
  planId: '',
  title: '',
  openFrom: '',
  openUntil: '',
  note: '',
})
const receiptForm = reactive({
  releaseItemId: '',
  targetIdentity: '',
  entryUrl: '',
  evidence: '',
  status: 'VERIFIED' as 'VERIFIED' | 'REJECTED',
  note: '',
})
const invalidationReason = ref('')
const dispositionNotes = reactive<Record<string, string>>({})
const confirmNote = ref('')

const releaseStatuses: Record<string, string> = {
  DRAFT: '草稿',
  LOCKED: '已锁定',
  OPEN: '已开放',
  CLOSED: '已关闭',
  INVALIDATED: '已撤回失效',
}
const receiptStatuses: Record<string, string> = { VERIFIED: '已核验', REJECTED: '核验拒绝' }
const dispositionStatuses: Record<string, string> = { PENDING_DISPOSITION: '待处置', VERIFIED: '已核实' }
const eventLabels: Record<string, string> = {
  CLAIMED: '领取',
  VIEWED: '查看',
  DOWNLOADED: '下载',
  CONFIRMED_USE: '确认使用',
}


function local(value: string | null | undefined, timezone = props.timezone || 'UTC') {
  return value ? localInWorkspace(value, timezone).slice(0, 16) : ''
}

function localAfter(days: number) {
  return localInWorkspace(new Date(Date.now() + days * 86_400_000).toISOString(), props.timezone || 'UTC').slice(0, 16)
}

function newKey() {
  return crypto.randomUUID()
}

function saveBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}

function sizeLabel(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function resetReleaseForm() {
  editingReleaseId.value = ''
  selectedItems.value = []
  versions.value = []
  selectedVersionId.value = ''
  releaseRequestKey.value = ''
  releaseForm.planId = plans.value.find((plan) => plan.status === 'ACTIVE')?.id ?? plans.value[0]?.id ?? ''
  releaseForm.title = ''
  releaseForm.openFrom = localAfter(1)
  releaseForm.openUntil = localAfter(7)
  releaseForm.note = ''
}

function openCreateRelease() {
  resetReleaseForm()
  showReleaseForm.value = true
  notice.value = ''
}

function editReleaseRevision() {
  const release = selectedRelease.value
  if (!release || release.status !== 'DRAFT') return
  editingReleaseId.value = release.id
  releaseForm.planId = release.planId
  releaseForm.title = release.revision.title
  releaseForm.openFrom = local(release.revision.openFrom, release.revision.timezone)
  releaseForm.openUntil = local(release.revision.openUntil, release.revision.timezone)
  releaseForm.note = release.revision.note
  selectedItems.value = [...release.items]
  showReleaseForm.value = true
  releaseRequestKey.value = ''
}

function addSelectedVersion() {
  const version = versions.value.find((item) => item.id === selectedVersionId.value)
  if (!version) return
  if (selectedItems.value.some((item) => item.assetVersionId === version.id)) {
    error.value = '该版本已加入当前发布清单'
    return
  }
  selectedItems.value.push({
    id: `draft-${version.id}`,
    assetId: version.assetId,
    assetVersionId: version.id,
    title: version.content.title,
    typeCode: version.content.typeCode,
  })
  selectedVersionId.value = ''
  error.value = ''
}

function removeSelectedItem(index: number) {
  selectedItems.value.splice(index, 1)
}

async function loadPlans() {
  if (!props.permissions.includes('PLAN_READ')) return
  plans.value = (await props.api.listPlans(props.workspaceId, 0, 100)).items
}

async function loadAssets() {
  if (!canReadAssets.value) return
  assets.value = (await props.api.listAssets(props.workspaceId, 0, 100)).items
  selectedAssetId.value = assets.value.find((asset) => asset.status !== 'WITHDRAWN')?.id ?? ''
}

async function onAssetChanged() {
  versions.value = []
  selectedVersionId.value = ''
  if (!selectedAssetId.value) return
  try {
    versions.value = (await props.api.listVersions(props.workspaceId, selectedAssetId.value, 0)).items
  } catch (cause) {
    error.value = messageOf(cause)
  }
}

async function loadReleases() {
  if (!canReadReleases.value) return
  const previousId = selectedRelease.value?.id
  releases.value = (await props.api.listReleases(props.workspaceId, '', 0, 100)).items
  const selectedId = releases.value.some((item) => item.id === previousId)
    ? previousId!
    : releases.value[0]?.id ?? ''
  selectedRelease.value = selectedId ? await props.api.getRelease(props.workspaceId, selectedId) : null
}

async function selectRelease(releaseId: string) {
  error.value = ''
  try {
    selectedRelease.value = await props.api.getRelease(props.workspaceId, releaseId)
  } catch (cause) {
    error.value = messageOf(cause)
  }
}

async function refreshSelectedRelease() {
  await loadReleases()
}

async function submitRelease() {
  if (!selectedItems.value.length) {
    error.value = '发布清单至少需要锁定一个具体版本'
    return
  }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const openFrom = utcFromWorkspace(releaseForm.openFrom, props.timezone || 'UTC')
    const openUntil = utcFromWorkspace(releaseForm.openUntil, props.timezone || 'UTC')
    if (!openFrom || !openUntil) throw new Error('请填写完整的开放开始和结束时间')
    const payload = {
      title: releaseForm.title.trim(),
      items: selectedItems.value.map((item) => ({ assetId: item.assetId, versionId: item.assetVersionId })),
      openFrom,
      openUntil,
      timezone: props.timezone || 'UTC',
      note: releaseForm.note.trim(),
    }
    if (editingReleaseId.value) {
      const release = selectedRelease.value
      if (!release) throw new Error('请选择要修订的发布清单')
      selectedRelease.value = await props.api.reviseRelease(props.workspaceId, release.id, release.lockVersion, payload)
      notice.value = '已追加新的不可变清单修订'
    } else {
      if (!releaseRequestKey.value) releaseRequestKey.value = newKey()
      selectedRelease.value = await props.api.createRelease(props.workspaceId, releaseRequestKey.value, {
        ...payload,
        planId: releaseForm.planId,
      })
      notice.value = '发布清单已创建'
      releaseRequestKey.value = ''
    }
    showReleaseForm.value = false
    await loadReleases()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function runReleaseAction(action: 'lock' | 'open' | 'close') {
  const release = selectedRelease.value
  if (!release) return
  busy.value = true
  error.value = ''
  try {
    selectedRelease.value = await props.api.releaseAction(props.workspaceId, release.id, action, release.lockVersion)
    notice.value = action === 'lock' ? '清单已锁定' : action === 'open' ? '清单已开放领取' : '清单已关闭'
    await loadReleases()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function submitReceipt() {
  const release = selectedRelease.value
  if (!release) return
  busy.value = true
  error.value = ''
  try {
    await props.api.recordReceipt(props.workspaceId, release.id, newKey(), { ...receiptForm })
    receiptForm.targetIdentity = ''
    receiptForm.entryUrl = ''
    receiptForm.evidence = ''
    receiptForm.note = ''
    notice.value = '渠道回执已录入；开放前将采用每个内容项的最新回执'
    await refreshSelectedRelease()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function invalidateRelease() {
  const release = selectedRelease.value
  if (!release) return
  busy.value = true
  error.value = ''
  try {
    selectedRelease.value = await props.api.invalidateRelease(
      props.workspaceId,
      release.id,
      release.lockVersion,
      invalidationReason.value.trim(),
    )
    invalidationReason.value = ''
    notice.value = '清单和有效领取已失效；已核验渠道回执已转为待处置副本'
    await loadReleases()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function resolveDisposition(dispositionId: string) {
  const disposition = selectedRelease.value?.dispositions.find((item) => item.id === dispositionId)
  if (!disposition) return
  busy.value = true
  error.value = ''
  try {
    await props.api.resolveDisposition(
      props.workspaceId,
      dispositionId,
      disposition.lockVersion,
      dispositionNotes[dispositionId]?.trim() ?? '',
    )
    notice.value = '外部副本处置已核实'
    await selectRelease(disposition.releaseId)
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function loadCatalog() {
  if (!canClaim.value) return
  catalog.value = (await props.api.listClaimCatalog(props.workspaceId, 0, 100)).items
}

async function loadClaims() {
  if (!canClaim.value) return
  claims.value = (await props.api.listClaims(props.workspaceId, '', 0, 100)).items
  if (!claims.value.some((item) => item.id === selectedClaim.value?.id)) {
    selectedClaim.value = claims.value[0] ?? null
  }
}

async function claimItem(releaseId: string, itemId: string) {
  busy.value = true
  error.value = ''
  try {
    selectedClaim.value = await props.api.createClaim(props.workspaceId, releaseId, itemId, newKey())
    activeTab.value = 'claims'
    notice.value = '领取成功；仍须在清单开放且版本有效时访问文件'
    await Promise.all([loadClaims(), loadCatalog()])
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function selectClaim(claimId: string) {
  error.value = ''
  try {
    selectedClaim.value = await props.api.getClaim(props.workspaceId, claimId)
  } catch (cause) {
    error.value = messageOf(cause)
  }
}

async function recordView() {
  if (!selectedClaim.value) return
  busy.value = true
  error.value = ''
  try {
    selectedClaim.value = await props.api.recordClaimView(props.workspaceId, selectedClaim.value.id)
    notice.value = '已记录查看行为'
    await loadClaims()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function confirmUse() {
  if (!selectedClaim.value) return
  busy.value = true
  error.value = ''
  try {
    selectedClaim.value = await props.api.confirmClaimUse(
      props.workspaceId,
      selectedClaim.value.id,
      confirmNote.value.trim(),
    )
    confirmNote.value = ''
    notice.value = '已确认使用并留存证据'
    await loadClaims()
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function downloadClaimFile(claim: ClaimView, fileId: string, filename: string) {
  busy.value = true
  error.value = ''
  try {
    const blob = await props.api.downloadClaimFile(props.workspaceId, claim.id, fileId)
    saveBlob(blob, filename)
    await selectClaim(claim.id)
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    busy.value = false
  }
}

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    await Promise.all([loadPlans(), loadAssets(), loadReleases(), loadCatalog(), loadClaims()])
  } catch (cause) {
    error.value = messageOf(cause)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  resetReleaseForm()
  if (canReadReleases.value) activeTab.value = 'releases'
  else if (canClaim.value) activeTab.value = 'catalog'
  void loadAll()
})
</script>

<template>
  <section :aria-busy="loading || busy" class="page-section distribution-page">
    <div class="page-heading">
      <div>
        <h1>发布与领取</h1>
        <p class="muted">{{ canReadReleases ? '清单锁定具体版本，渠道回执通过后才能开放。' : '领取向你开放的内容。查看、下载和确认使用都会留下记录。' }}</p>
      </div>
      <button v-if="canManageRelease" class="primary" type="button" @click="openCreateRelease">创建发布清单</button>
    </div>
    <RequestFeedback :error="error" :notice="notice" :pending="busy || loading" reload-label="重新读取当前状态" @reload="loadAll()" />
    <p v-if="loading" role="status">正在加载发布与领取数据…</p>

    <div class="subnav-tabs" role="tablist">
      <button v-if="canReadReleases" type="button" :class="{ active: activeTab === 'releases' }" @click="activeTab = 'releases'">发布清单</button>
      <button v-if="canClaim" type="button" :class="{ active: activeTab === 'catalog' }" @click="activeTab = 'catalog'">领取目录</button>
      <button v-if="canClaim" type="button" :class="{ active: activeTab === 'claims' }" @click="activeTab = 'claims'">领取记录</button>
    </div>

    <template v-if="activeTab === 'releases' && canReadReleases">
      <form v-if="showReleaseForm" class="panel form-stack release-form" @submit.prevent="submitRelease">
        <h2>{{ editingReleaseId ? '追加清单修订' : '创建发布清单' }}</h2>
        <div class="config-grid">
          <label v-if="!editingReleaseId">来源计划
            <select v-model="releaseForm.planId" required :disabled="busy">
              <option value="" disabled>请选择已启用计划</option>
              <option v-for="plan in plans" :key="plan.id" :value="plan.id" :disabled="plan.status !== 'ACTIVE'">{{ plan.title }} · {{ plan.audience }} · {{ plan.channel }}</option>
            </select>
          </label>
          <label>清单标题<input v-model="releaseForm.title" required maxlength="512" :disabled="busy" /></label>
          <label>开放开始（{{ props.timezone }}）<input v-model="releaseForm.openFrom" type="datetime-local" required :disabled="busy" /></label>
          <label>开放结束（{{ props.timezone }}）<input v-model="releaseForm.openUntil" type="datetime-local" required :disabled="busy" /></label>
          <label class="wide-label">修订说明<input v-model="releaseForm.note" maxlength="2000" :disabled="busy" /></label>
        </div>
        <fieldset v-if="canReadAssets" :disabled="busy">
          <legend>锁定具体资产版本</legend>
          <div class="config-grid">
            <label>资产
              <select v-model="selectedAssetId" @change="onAssetChanged">
                <option value="" disabled>请选择资产</option>
                <option v-for="asset in assets" :key="asset.id" :value="asset.id">{{ asset.title }} · {{ asset.status }}</option>
              </select>
            </label>
            <label>版本
              <select v-model="selectedVersionId" :disabled="!versions.length">
                <option value="" disabled>{{ versions.length ? '请选择已发布版本' : '所选资产暂无版本' }}</option>
                <option v-for="version in versions" :key="version.id" :value="version.id" :disabled="version.status !== 'PUBLISHED'">v{{ version.number }} · {{ version.content.title }} · {{ version.status }}</option>
              </select>
            </label>
          </div>
          <button class="secondary" type="button" :disabled="!selectedVersionId" @click="addSelectedVersion">加入清单</button>
        </fieldset>
        <div class="table-panel" tabindex="0" role="region" aria-label="发布与领取明细，可横向滚动">
          <table>
            <thead><tr><th>内容</th><th>类型</th><th>资产</th><th>版本</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="(item, index) in selectedItems" :key="item.assetVersionId">
                <td>{{ item.title }}</td><td>{{ item.typeCode }}</td><td class="mono">{{ item.assetId }}</td><td class="mono">{{ item.assetVersionId }}</td>
                <td><button class="secondary" type="button" @click="removeSelectedItem(index)">移除</button></td>
              </tr>
              <tr v-if="!selectedItems.length"><td colspan="5" class="empty">尚未锁定版本</td></tr>
            </tbody>
          </table>
        </div>
        <div class="inline-form">
          <button class="primary" type="submit" :disabled="busy">{{ editingReleaseId ? '保存新修订' : '保存草稿' }}</button>
          <button class="secondary" type="button" :disabled="busy" @click="showReleaseForm = false">取消</button>
        </div>
      </form>

      <div v-if="!loading && !error && !releases.length && !showReleaseForm" class="panel empty-state">
        <strong>尚未创建发布清单</strong>
        <span>{{ canManageRelease ? '选择已审核的正式版本，再设置领取范围和开放时间。' : '团队创建的发布清单会显示在这里。' }}</span>
      </div>
      <div v-if="releases.length" class="planning-layout">
        <div class="plan-list">
          <button v-for="release in releases" :key="release.id" class="plan-choice" :class="{ selected: selectedRelease?.id === release.id }" type="button" @click="selectRelease(release.id)">
            <strong>{{ release.revision.title }}</strong>
            <span>{{ releaseStatuses[release.status] }} · r{{ release.currentRevisionNo }}</span>
            <span>{{ local(release.revision.openFrom, release.revision.timezone) }} 开放</span>
          </button>
        </div>
        <div v-if="selectedRelease" class="planning-main">
          <article class="panel release-summary">
            <div class="plan-summary__heading">
              <div>
                <h2>{{ selectedRelease.revision.title }}</h2>
                <p class="muted">{{ selectedRelease.revision.audience }} · {{ selectedRelease.revision.channel }} · {{ selectedRelease.revision.region }} · {{ selectedRelease.revision.purpose }}</p>
              </div>
              <span class="status-tag" :class="{ danger: selectedRelease.status === 'INVALIDATED', pending: selectedRelease.status === 'DRAFT' }">{{ releaseStatuses[selectedRelease.status] }}</span>
            </div>
            <dl class="version-facts">
              <dt>开放窗口</dt><dd>{{ local(selectedRelease.revision.openFrom, selectedRelease.revision.timezone) }} 至 {{ local(selectedRelease.revision.openUntil, selectedRelease.revision.timezone) }}</dd>
              <dt>使用窗口</dt><dd>{{ local(selectedRelease.revision.useFrom, selectedRelease.revision.timezone) }} 至 {{ local(selectedRelease.revision.useUntil, selectedRelease.revision.timezone) }}</dd>
              <dt>清单修订</dt><dd>第 {{ selectedRelease.currentRevisionNo }} 版 · 锁版本 {{ selectedRelease.lockVersion }}</dd>
            </dl>
            <div class="version-actions">
              <button v-if="canManageRelease && selectedRelease.status === 'DRAFT'" class="secondary" type="button" @click="editReleaseRevision">追加修订</button>
              <button v-if="canControlRelease && selectedRelease.status === 'DRAFT'" class="primary" type="button" :disabled="busy" @click="runReleaseAction('lock')">锁定清单</button>
              <button v-if="canControlRelease && selectedRelease.status === 'LOCKED'" class="primary" type="button" :disabled="busy || selectedRelease.openBlockers.length > 0" @click="runReleaseAction('open')">开放领取</button>
              <button v-if="canControlRelease && (selectedRelease.status === 'LOCKED' || selectedRelease.status === 'OPEN')" class="secondary" type="button" :disabled="busy" @click="runReleaseAction('close')">关闭清单</button>
            </div>
            <ul v-if="selectedRelease.openBlockers.length" class="plain-list">
              <li v-for="blocker in selectedRelease.openBlockers" :key="blocker">{{ blocker }}</li>
            </ul>
          </article>

          <div class="panel table-panel" tabindex="0" role="region" aria-label="发布与领取明细，可横向滚动">
            <table>
              <thead><tr><th>锁定内容</th><th>类型</th><th>资产</th><th>版本</th></tr></thead>
              <tbody>
                <tr v-for="item in selectedRelease.items" :key="item.id"><td>{{ item.title }}</td><td>{{ item.typeCode }}</td><td class="mono">{{ item.assetId }}</td><td class="mono">{{ item.assetVersionId }}</td></tr>
              </tbody>
            </table>
          </div>

          <div class="panel table-panel" tabindex="0" role="region" aria-label="发布与领取明细，可横向滚动">
            <table>
              <thead><tr><th>渠道目标</th><th>内容项</th><th>结论</th><th>证据</th><th>核验时间</th></tr></thead>
              <tbody>
                <tr v-for="receipt in selectedRelease.receipts" :key="receipt.id">
                  <td>{{ receipt.targetIdentity }}</td><td class="mono">{{ receipt.releaseItemId }}</td>
                  <td><span class="status-tag" :class="{ danger: receipt.status === 'REJECTED' }">{{ receiptStatuses[receipt.status] }}</span></td>
                  <td class="wrap-cell">{{ receipt.evidence }}<br /><span class="mono">{{ receipt.entryUrl }}</span></td><td>{{ local(receipt.verifiedAt, selectedRelease.revision.timezone) }}</td>
                </tr>
                <tr v-if="!selectedRelease.receipts.length"><td colspan="5" class="empty">尚未录入渠道回执</td></tr>
              </tbody>
            </table>
          </div>

          <form v-if="canControlRelease && selectedRelease.status === 'LOCKED'" class="panel form-stack release-form" @submit.prevent="submitReceipt">
            <h2>录入人工渠道回执</h2>
            <div class="config-grid">
              <label>内容项<select v-model="receiptForm.releaseItemId" required :disabled="busy"><option value="" disabled>请选择内容项</option><option v-for="item in selectedRelease.items" :key="item.id" :value="item.id">{{ item.title }}</option></select></label>
              <label>核验结论<select v-model="receiptForm.status" :disabled="busy"><option value="VERIFIED">已核验通过</option><option value="REJECTED">核验拒绝</option></select></label>
              <label>目标身份<input v-model="receiptForm.targetIdentity" required maxlength="512" :disabled="busy" /></label>
              <label>渠道入口<input v-model="receiptForm.entryUrl" maxlength="2000" :disabled="busy" /></label>
              <label class="wide-label">证据说明<input v-model="receiptForm.evidence" required maxlength="2000" :disabled="busy" /></label>
              <label class="wide-label">补充说明<input v-model="receiptForm.note" maxlength="2000" :disabled="busy" /></label>
            </div>
            <button class="primary" type="submit" :disabled="busy">保存回执</button>
          </form>

          <div v-if="canControlRelease && selectedRelease.status !== 'INVALIDATED' && selectedRelease.status !== 'DRAFT'" class="panel form-stack release-form">
            <h2>撤回清单</h2>
            <p class="muted">撤回后所有有效领取立即失效，已核验渠道目标转为待处置外部副本。</p>
            <label>撤回原因<input v-model="invalidationReason" required maxlength="1000" :disabled="busy" /></label>
            <button class="secondary danger-button" type="button" :disabled="busy || !invalidationReason.trim()" @click="invalidateRelease">撤回清单</button>
          </div>

          <div v-if="selectedRelease.dispositions.length" class="panel table-panel" tabindex="0" role="region" aria-label="发布与领取明细，可横向滚动">
            <table>
              <thead><tr><th>外部目标</th><th>版本</th><th>状态</th><th>处置</th></tr></thead>
              <tbody>
                <tr v-for="item in selectedRelease.dispositions" :key="item.id">
                  <td>{{ item.targetIdentity }}<br /><span class="mono">{{ item.entryUrl }}</span></td><td class="mono">{{ item.assetVersionId }}</td>
                  <td><span class="status-tag" :class="{ danger: item.status === 'PENDING_DISPOSITION' }">{{ dispositionStatuses[item.status] }}</span></td>
                  <td>
                    <span v-if="item.status === 'VERIFIED'">{{ item.note }}</span>
                    <div v-else class="inline-form">
                      <input v-model="dispositionNotes[item.id]" placeholder="核实停用或收回的证据" :disabled="busy || !canControlRelease" />
                      <button v-if="canControlRelease" class="secondary" type="button" :disabled="busy || !dispositionNotes[item.id]?.trim()" @click="resolveDisposition(item.id)">核实完成</button>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </template>

    <template v-else-if="activeTab === 'catalog' && canClaim">
      <div class="distribution-grid">
        <article v-for="release in catalog" :key="release.releaseId" class="panel release-card">
          <header><h2>{{ release.title }}</h2><span class="status-tag">开放中</span></header>
          <p class="muted">{{ release.audience }} · {{ release.channel }}</p>
          <p>开放窗口：{{ local(release.openFrom, release.timezone) }} 至 {{ local(release.openUntil, release.timezone) }}</p>
          <div v-for="item in release.items" :key="item.id" class="catalog-item">
            <div><strong>{{ item.title }}</strong><br /><span class="mono">{{ item.typeCode }} · v {{ item.assetVersionId }}</span></div>
            <button v-if="canUseClaim" class="primary" type="button" :disabled="busy" @click="claimItem(release.releaseId, item.id)">领取</button>
            <span v-else class="muted">当前仅查看</span>
          </div>
        </article>
        <p v-if="!loading && !error && !catalog.length" class="panel empty">当前没有匹配你受众组的开放清单，或尚未到开放窗口。</p>
      </div>
    </template>

    <template v-else-if="activeTab === 'claims' && canClaim">
      <div class="panel table-panel" tabindex="0" role="region" aria-label="发布与领取明细，可横向滚动">
        <table>
          <thead><tr><th>内容</th><th>状态</th><th>领取时间</th><th>清单</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="claim in claims" :key="claim.id">
              <td>{{ claim.title }}<br /><span class="mono">{{ claim.assetId }} / {{ claim.assetVersionId }}</span></td>
              <td><span class="status-tag" :class="{ danger: claim.status === 'INVALIDATED' || !claim.downloadable }">{{ claim.status === 'ACTIVE' ? (claim.downloadable ? '可访问' : '当前不可访问') : '已失效' }}</span></td>
              <td>{{ local(claim.claimedAt) }}</td><td class="mono">{{ claim.releaseId }}</td>
              <td><button class="secondary" type="button" @click="selectClaim(claim.id)">查看详情</button></td>
            </tr>
            <tr v-if="!loading && !error && !claims.length"><td colspan="5" class="empty">尚无领取记录</td></tr>
          </tbody>
        </table>
      </div>
      <article v-if="selectedClaim" class="panel claim-detail">
        <div class="plan-summary__heading">
          <div><h2>{{ selectedClaim.title }}</h2><p class="muted">{{ selectedClaim.audience }} · 领取于 {{ local(selectedClaim.claimedAt) }}</p></div>
          <span class="status-tag" :class="{ danger: selectedClaim.status === 'INVALIDATED' || !selectedClaim.downloadable }">{{ selectedClaim.status === 'INVALIDATED' ? '已失效' : selectedClaim.downloadable ? '可访问' : '受阻' }}</span>
        </div>
        <p v-if="selectedClaim.blockedReason" class="notice">{{ selectedClaim.blockedReason }}</p>
        <div class="version-actions">
          <button v-if="canUseClaim && selectedClaim.status === 'ACTIVE'" class="secondary" type="button" :disabled="busy" @click="recordView">记录查看</button>
          <span v-if="selectedClaim.invalidationReason" class="muted">{{ selectedClaim.invalidationReason }}</span>
        </div>
        <div class="table-panel" tabindex="0" role="region" aria-label="发布与领取明细，可横向滚动">
          <table>
            <thead><tr><th>文件</th><th>大小</th><th>类型</th><th>SHA-256</th><th>下载</th></tr></thead>
            <tbody>
              <tr v-for="file in selectedClaim.files" :key="file.fileId">
                <td>{{ file.originalName }}</td><td>{{ sizeLabel(file.sizeBytes) }}</td><td>{{ file.mimeType }}</td><td class="mono">{{ file.sha256.slice(0, 16) }}…</td>
                <td><button v-if="canUseClaim" class="secondary" type="button" :disabled="busy || !selectedClaim.downloadable" @click="downloadClaimFile(selectedClaim, file.fileId, file.originalName)">下载</button></td>
              </tr>
            </tbody>
          </table>
        </div>
        <form v-if="canUseClaim && selectedClaim.status === 'ACTIVE'" class="inline-form confirm-use" @submit.prevent="confirmUse">
          <input v-model="confirmNote" maxlength="1000" placeholder="确认使用说明（可选）" :disabled="busy" />
          <button class="primary" type="submit" :disabled="busy">确认已使用</button>
        </form>
        <ol class="timeline-list claim-timeline">
          <li v-for="event in selectedClaim.events" :key="event.id">
            <strong>{{ eventLabels[event.eventType] ?? event.eventType }}</strong><span>{{ local(event.occurredAt) }}</span><p>{{ event.detail }}</p>
          </li>
        </ol>
      </article>
    </template>
  </section>
</template>
