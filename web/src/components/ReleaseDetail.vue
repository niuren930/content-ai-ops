<script setup lang="ts">
import { channelLabel, purposes, typeLabel } from '../constants/contentDictionary'
import { workspaceTime } from '../api/time'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import type { ExternalCopyDisposition, ReceiptStatus, ReleaseView } from '../types/api'
import { channelItems, distributionTime, receiptLabels, requestKeyForSubmission } from './distribution'
import RequestFeedback from './RequestFeedback.vue'
import ReleaseClaims from './ReleaseClaims.vue'

const props = defineProps<{
  /** 当前成员有权读取整份清单的应领统计。 */
  showTargets?: boolean
  /** 按空间鉴权的接口。 */
  api: PlatformApi
  /** 已校验空间和清单标识的详情。 */
  release: ReleaseView
  /** 当前状态的中文名称。 */
  status: string
  /** 从渠道管理选中的内容项。 */
  target: string
  /** 能否修订草稿。 */
  manage: boolean
  /** 能否变更状态、核验渠道和处置副本。 */
  control: boolean
  /** 读取清单不自动获得领取名单权限。 */
  canClaim: boolean
}>()
const emit = defineEmits<{
  (event: 'saved', row: ReleaseView, message: string): void
  (event: 'edit' | 'reload'): void
}>()
const busy = defineModel<boolean>('busy', { required: true })
const revision = computed(() => props.release.revision)
const rows = computed(() => channelItems(props.release))
const verified = computed(() => rows.value.filter(row => row.status === 'VERIFIED').length)
/** 未核实的外部副本独立于平台内的失效领取。 */
const pendingCopies = computed(() => props.release.dispositions.filter(copy => copy.status === 'PENDING_DISPOSITION'))
const onlyPending = ref(false)
const uncertain = ref(false)
const ready = computed(() => !uncertain.value && rows.value.length > 0 && verified.value === rows.value.length && !props.release.openBlockers.length)
const recordable = computed(() => props.control && props.release.status === 'LOCKED')
const error = ref('')
const confirmed = ref(false)
const reason = ref('')
const notes = reactive<Record<string, string>>({})
const key = requestKeyForSubmission()
const form = ref<HTMLFormElement>()
const receiptForm = reactive({
  /** 操作绑定到单个清单项，默认选择尚未通过的项。 */
  releaseItemId: props.target || nextItem(),
  /** 必须由核验人主动选择结论。 */
  status: '' as ReceiptStatus | '',
  /** 实际投放的渠道账号或目标。 */
  targetIdentity: '',
  /** 入口按纯文本保存和展示。 */
  entryUrl: '',
  /** 本次核验的依据。 */
  evidence: '',
  /** 可选的核验说明。 */
  note: '',
})
let live = true
onBeforeUnmount(() => { live = false })
const valid = computed(() => receiptForm.status && receiptForm.targetIdentity.trim() && receiptForm.evidence.trim()
  && rows.value.some(row => row.item.id === receiptForm.releaseItemId))

/** 根据最新结论选择下一项，全部通过时保留手动选择入口。 */
function nextItem() {
  return rows.value.find(row => row.status !== 'VERIFIED')?.item.id ?? ''
}
/** 不将上一个目标的证据带到其他内容。 */
function clearReceipt() {
  receiptForm.targetIdentity = ''
  receiptForm.entryUrl = ''
  receiptForm.evidence = ''
  receiptForm.note = ''
  receiptForm.status = ''
}
watch(() => receiptForm.releaseItemId, clearReceipt)

/** 渠道跳转后将所选内容带入表单，已开放或只读时直接查看对应记录。 */
function focusItem(id: string) {
  receiptForm.releaseItemId = id
  const element = form.value ?? document.getElementById('release-item-' + id)
  element?.scrollIntoView?.({ block: 'nearest' })
  form.value?.querySelector<HTMLSelectElement>('[name="verdict"]')?.focus()
}
onMounted(() => { if (props.target) focusItem(props.target) })

/** 同一时刻只处理当前清单的一次操作，失败保留用户填写的证据。 */
async function save(command: () => Promise<ReleaseView>, message: string) {
  if (busy.value || !props.control) return
  busy.value = true
  error.value = ''
  try {
    const result = await command()
    if (!live) return
    if (result.id !== props.release.id || result.workspaceId !== props.release.workspaceId) throw new Error('返回的清单与当前选择不符。')
    emit('saved', result, message)
    confirmed.value = false
    reason.value = ''
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause)
  } finally {
    if (live) busy.value = false
  }
}

/** 开放同时依赖服务端校验与每项的最新回执。 */
function change(action: 'lock' | 'open' | 'close') {
  const { workspaceId, id, lockVersion } = props.release
  if (action === 'open' && !ready.value) return
  void save(() => props.api.releaseAction(workspaceId, id, action, lockVersion),
    { lock: '清单已锁定', open: '清单已开放领取', close: '清单已关闭' }[action])
}

/** 回执写入成功后重新查询服务端的开放条件，重读失败时禁止沿用此前的通过状态。 */
const stale = ref(false)
async function submitReceipt() {
  const { workspaceId, id } = props.release
  const status = receiptForm.status
  if (!valid.value || !status || !recordable.value || stale.value || busy.value) return
  const body = {
    releaseItemId: receiptForm.releaseItemId, status, targetIdentity: receiptForm.targetIdentity.trim(),
    entryUrl: receiptForm.entryUrl.trim(), evidence: receiptForm.evidence.trim(), note: receiptForm.note.trim(),
  }
  await save(async () => {
    uncertain.value = true
    await props.api.recordReceipt(workspaceId, id, key.forBody(body), body)
    key.clear()
    clearReceipt()
    stale.value = true
    return props.api.getRelease(workspaceId, id)
  }, '已保存渠道回执')
  if (live && !error.value) {
    await nextTick()
    stale.value = uncertain.value = false
    receiptForm.releaseItemId = nextItem()
  }
}

/** 撤回影响全部有效领取，需说明原因并明确确认。 */
function invalidate() {
  const { workspaceId, id, lockVersion } = props.release
  if (!reason.value.trim() || !confirmed.value) return
  void save(() => props.api.invalidateRelease(workspaceId, id, lockVersion, reason.value.trim()), '清单已撤回，请核实外部副本的处置结果。')
}

/** 核实后只更新对应副本，其余待处置说明仍可继续填写。 */
function resolve(copy: ExternalCopyDisposition) {
  const note = notes[copy.id]?.trim()
  if (!note || copy.releaseId !== props.release.id) return
  void save(async () => {
    const updated = await props.api.resolveDisposition(props.release.workspaceId, copy.id, copy.lockVersion, note)
    return { ...props.release, dispositions: props.release.dispositions.map(row => row.id === updated.id ? updated : row) }
  }, '外部副本已核实')
}
</script>

<template>
  <div class="planning-main">
    <RequestFeedback :error="stale && error ? '回执已保存，请重读清单核对最新状态。' + error : error" :pending="busy" reload-label="重读清单" @reload="emit('reload')" />
    <article class="panel release-summary">
      <div class="dist-heading">
        <div>
          <h2>{{ revision.title }}</h2>
          <p class="muted">{{ channelLabel(revision.channel) }} · {{ revision.audience }} · {{ revision.region }} · {{ purposes[revision.purpose] }}</p>
        </div>
        <span class="status-tag" :class="{ pending: release.status === 'DRAFT', danger: release.status === 'INVALIDATED', info: release.status === 'LOCKED' || release.status === 'CLOSED' }">{{ status }}</span>
      </div>
      <dl class="version-facts">
        <dt>开放窗口</dt><dd>{{ workspaceTime(revision.openFrom, revision.timezone) }} 至 {{ workspaceTime(revision.openUntil, revision.timezone) }}（不含结束时刻） · {{ revision.timezone }}</dd>
        <dt>使用窗口</dt><dd>{{ distributionTime(revision.useFrom, revision.timezone) }} 至 {{ distributionTime(revision.useUntil, revision.timezone) }}</dd>
        <dt>清单修订</dt><dd>第 {{ release.currentRevisionNo }} 版 {{ revision.note }}</dd>
      </dl>
      <div v-if="release.status === 'LOCKED' || release.status === 'OPEN'" class="meter">
        <span>渠道核验</span><progress :value="verified" :max="rows.length || 1" aria-label="渠道核验进度" /><strong>{{ verified }} / {{ rows.length }}</strong>
      </div>
      <ul v-if="release.openBlockers.length" class="notice blockers">
        <li v-for="blocker in release.openBlockers" :key="blocker">{{ blocker }}</li>
      </ul>
      <div v-if="!stale" class="row-actions">
        <button v-if="manage && release.status === 'DRAFT'" class="secondary" :disabled="busy" @click="emit('edit')">追加修订</button>
        <button v-if="control && release.status === 'DRAFT'" class="primary" :disabled="busy" @click="change('lock')">锁定清单</button>
        <button v-if="recordable" class="primary" :disabled="busy || !ready" @click="change('open')">开放领取</button>
        <button v-if="control && ['LOCKED','OPEN'].includes(release.status)" class="secondary" :disabled="busy" @click="change('close')">关闭清单</button>
      </div>
    </article>

    <ReleaseClaims :show-targets="showTargets" v-if="canClaim && ['OPEN', 'CLOSED', 'INVALIDATED'].includes(release.status)"
      :key="[release.workspaceId, release.id, release.lockVersion].join('/')" :api="api" :release="release" />
    <article v-if="release.dispositions.length" class="panel">
      <h2>外部副本处置 · 待处置 {{ pendingCopies.length }} / {{ release.dispositions.length }}</h2>
      <p class="muted">撤回会停止平台内的访问。外部副本仍需人工停用或收回，并登记核实证据。</p>
      <label v-if="pendingCopies.length" class="confirmation"><input v-model="onlyPending" type="checkbox" />仅看待处置</label>
      <section v-for="copy in onlyPending && pendingCopies.length ? pendingCopies : release.dispositions" :key="copy.id" class="dist-row">
        <div>
          <strong>{{ copy.targetIdentity }}</strong>
          <p class="muted">{{ copy.entryUrl }} · 版本 {{ copy.assetVersionId }}</p>
          <p v-if="copy.note">{{ copy.note }}</p>
        </div>
        <span class="status-tag" :class="{ danger: copy.status !== 'VERIFIED' }">{{ copy.status === 'VERIFIED' ? '已核实' : '待处置' }}</span>
        <form v-if="control && copy.status === 'PENDING_DISPOSITION'" class="dist-filters" @submit.prevent="resolve(copy)">
          <input v-model="notes[copy.id]" aria-label="处置证据" placeholder="核实停用或收回的证据" maxlength="2000" :disabled="busy" />
          <button class="secondary" :disabled="busy || !notes[copy.id]?.trim()">核实完成</button>
        </form>
      </section>
    </article>

    <article class="panel items">
      <h2>清单内容 · {{ rows.length }}</h2>
      <section v-for="row in rows" :id="'release-item-' + row.item.id" :key="row.item.id" class="dist-row">
        <div>
          <strong>{{ row.item.title }}</strong>
          <p class="muted">{{ typeLabel(row.item.typeCode) }} · {{ row.latest?.targetIdentity || '版本 ' + row.item.assetVersionId.slice(0, 8) }}</p>
        </div>
        <div v-if="release.status !== 'DRAFT'" class="row-actions">
          <span class="status-tag" :class="{ pending: !row.latest, danger: row.status === 'REJECTED' }">{{ receiptLabels[row.status] }}</span>
          <button v-if="recordable" class="quiet" :disabled="busy || stale" @click="focusItem(row.item.id)">{{ row.latest ? '重新核验' : '录入回执' }}</button>
        </div>
        <details :open="target === row.item.id && !recordable">
          <summary>版本与回执记录（{{ row.records.length }}）</summary>
          <p class="muted">资产 {{ row.item.assetId }} · 版本 {{ row.item.assetVersionId }}</p>
          <div v-for="receipt in row.records" :key="receipt.id" class="history">
            <strong>{{ receiptLabels[receipt.status] }} · {{ receipt.targetIdentity }}</strong>
            <p>{{ receipt.evidence }}</p>
            <p class="muted">{{ distributionTime(receipt.verifiedAt, revision.timezone) }} · {{ receipt.entryUrl }} {{ receipt.note }}</p>
          </div>
        </details>
      </section>
    </article>
    <form v-if="recordable && !stale" ref="form" class="panel release-form" @submit.prevent="submitReceipt">
      <h2>人工登记渠道回执</h2>
      <p class="muted">请先在目标渠道完成投放和核验，再登记回执。保存回执不会自动上传或投放内容。</p>
      <div class="config-grid">
        <label>内容项<select v-model="receiptForm.releaseItemId" required :disabled="busy"><option value="" disabled>请选择内容项</option><option v-for="item in release.items" :key="item.id" :value="item.id">{{ item.title }}</option></select></label>
        <label>核验结论<select v-model="receiptForm.status" name="verdict" required :disabled="busy"><option value="" disabled>请选择结论</option><option value="VERIFIED">已核验通过</option><option value="REJECTED">核验拒绝</option></select></label>
        <label>目标身份<input v-model="receiptForm.targetIdentity" required maxlength="512" :disabled="busy" /></label>
        <label>渠道入口<input v-model="receiptForm.entryUrl" maxlength="2000" :disabled="busy" /></label>
        <label class="wide-label">证据说明<input v-model="receiptForm.evidence" required maxlength="2000" :disabled="busy" /></label>
        <label class="wide-label">补充说明<input v-model="receiptForm.note" maxlength="2000" :disabled="busy" /></label>
      </div>
      <p v-if="uncertain && error" class="notice">尚未确认本次保存结果，请重读清单核对或重试原回执。</p>
      <button type="submit" class="primary" :disabled="busy || !valid">保存回执</button>
    </form>
    <details v-if="control && !stale && !['INVALIDATED','DRAFT'].includes(release.status)" class="panel">
      <summary>撤回清单</summary>
      <form class="form-stack" @submit.prevent="invalidate">
        <label>撤回原因<input v-model="reason" maxlength="1000" required :disabled="busy" /></label>
        <label class="confirmation"><input v-model="confirmed" type="checkbox" :disabled="busy" />我确认撤回，所有有效领取将失效，已核验渠道目标转为待处置副本。</label>
        <button class="secondary danger-button" :disabled="busy || !reason.trim() || !confirmed">撤回清单</button>
      </form>
    </details>
  </div>
</template>

<style scoped>
.release-summary,.release-form { margin: 0; }
.meter { display: flex; align-items: center; gap: 14px; margin: 16px 0; font-size: 13px; }
progress { border: 0; height: 7px; flex: 1; min-width: 24px; background: var(--tint); border-radius: 6px; overflow: hidden; }
progress::-webkit-progress-bar { background: var(--tint); }
progress::-webkit-progress-value { background: var(--accent); border-radius: 6px; }
.blockers { padding-left: 28px; max-height: 138px; overflow: auto; }
h2 + section,details form { margin-top: 14px; }
.dist-row:last-child { padding-bottom: 0; }
.dist-row > :is(details,form) { flex-basis: 100%; min-width: 0; }
.history { border-left: 2px solid var(--tint); margin-top: 8px; padding-left: 12px; }
form button { justify-self: start; }
.confirmation { display: flex; align-items: center; gap: 8px; }
.confirmation input { width: auto; }
</style>
