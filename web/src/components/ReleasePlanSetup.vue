<script setup lang="ts">
import { fieldSummary } from './businessFields'
import { computed, onBeforeUnmount, ref } from 'vue'
import { errorMessageOf } from '../api/feedback'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { PlatformApi, PlanPayload } from '../api/platform'
import type { AssetVersion, Plan } from '../types/api'
import { channelLabel, purposes, typeLabel } from '../constants/contentDictionary'
import { requestKeyForSubmission } from './distribution'

/** 只在正式版入口按需创建单项计划。计划启用后仍须由用户单独保存清单。 */
const props = defineProps<{
  /** 复用已有计划、需求和启用接口。 */
  api: PlatformApi
  /** 限定请求所属空间。 */
  workspaceId: string
  /** 已核对的当前版本，发布范围不能在此扩大。 */
  version: AssetVersion
  /** 所有可编辑时间均用当前空间时区。 */
  timezone: string
}>()
const emit = defineEmits<{ ready: [plan: Plan] }>()
/** 提交期间冻结外层清单，阻止并行修改。 */
const busy = defineModel<boolean>('busy', { required: true })
/** 展开预览不发起任何写入。 */
const expanded = ref(false)
/** 取自版本的批准范围，缺少批准信息时不允许创建计划。 */
const scope = computed(() => props.version.publication)
/** 发放快捷入口仅带入原版本允许作为条件的字段，内部证据不可随需求外传。 */
const policy = computed(() => props.version.content.typeRule?.industry)
/** 预览与创建使用同一组条件。 */
const matching = computed(() => Object.fromEntries(Object.entries(props.version.content.businessFields ?? {})
  .filter(([key]) => !policy.value || policy.value.searchable.includes(key))))
/** 每分钟的毫秒数，时间输入精确到分钟。 */
const minute = 60_000
/** 计划开始和截止均采用可读的墙上时间，提交时再检查夏令时歧义。 */
const start = ref(scope.value ? localInWorkspace(new Date(Math.ceil(Math.max(Date.now(), Date.parse(scope.value.from)) / minute) * minute).toISOString(), props.timezone).slice(0, 16) : '')
/** 默认使用至已批准的最后一个完整分钟。 */
const end = ref(localInWorkspace(scope.value?.until, props.timezone).slice(0, 16))
/** 计划标题独立于领取清单，可在首次提交前编辑。 */
const title = ref(props.version.content.title)
/** 跨请求保留幂等键和已确认的草稿标识。 */
const request = requestKeyForSubmission()
/** 保存计划后重试只处理后续步骤，防止重复创建。 */
const created = ref<Plan>()
/** 记录已成功写入的需求，重试启用时只重新核对计划。 */
const requirementSaved = ref(false)
/** 可能已写入的中间状态必须明确告知用户。 */
const error = ref('')
/** 离开当前空间或被撤权后，不继续发起下一步请求。 */
let live = true
onBeforeUnmount(() => { live = false })

/** 每一步复核空间、计划身份与锁版本。只启用本次创建且仅含一项需求的草稿。 */
async function prepare() {
  const { api, workspaceId, version, timezone } = props
  const publication = scope.value
  if (!publication || busy.value || workspaceId !== version.workspaceId || version.status !== 'PUBLISHED' || version.licenseStatus !== 'VERIFIED') return
  error.value = ''
  busy.value = true
  try {
    const useFrom = utcFromWorkspace(start.value, timezone)
    const useUntil = utcFromWorkspace(end.value, timezone)
    if (!title.value.trim() || !useFrom || !useUntil || Date.parse(useUntil) <= Math.max(Date.now(), Date.parse(useFrom))
      || Date.parse(useFrom) < Date.parse(publication.from) || Date.parse(useUntil) > Date.parse(publication.until)) {
      throw new Error('请填写计划标题，并在批准的期限内选择尚未结束的使用时段。')
    }
    const asset = await api.getAsset(workspaceId, version.assetId)
    if (!live) return
    if (asset.workspaceId !== workspaceId || asset.id !== version.assetId || asset.status === 'WITHDRAWN' || asset.currentVersionId !== version.id) {
      throw new Error('正式版已变化，请返回内容库核对。')
    }
    if (policy.value && !requirementSaved.value) {
      const choices = await api.industryChoices(workspaceId)
      if (!live) return
      if (!choices.some(row => row.key === policy.value?.module && row.epoch === policy.value.epoch && row.types.includes(version.content.typeCode))) {
        throw new Error('行业配置已变化，请在内容计划中按当前规则核对字段后创建需求。')
      }
    }
    const { audience, region, channel, purpose } = publication
    const payload: PlanPayload = { title: title.value.trim(), audience, region, channel, purpose, timezone,
      useFrom, useUntil, preparationDeadline: useFrom }
    const plan = created.value ?? await api.createPlan(workspaceId, request.forBody(payload), payload)
    if (!live) return
    if (plan.workspaceId !== workspaceId || !plan.id) throw new Error('计划与当前空间不一致，请重新核对。')
    created.value = plan
    const conflict = '计划已发生变化，请前往内容计划核对，避免启用未经确认的修改。'
    if (!requirementSaved.value) {
      // 计划响应丢失后复用原键。草稿若已被别人修改，不能继续追加或代为启用。
      if (plan.revisionNo !== 1 || plan.status !== 'DRAFT') throw new Error(conflict)
      const requirement = await api.createRequirement(workspaceId, plan.id, {
        stableKey: version.id, title: version.content.title, typeCode: version.content.typeCode,
        matchFields: matching.value,
        ...(policy.value ? { bindingEpoch: policy.value.epoch } : {}),
        quantity: 1, required: true, deadlineAt: useFrom, acceptanceItems: version.content.acceptanceItems ?? [],
        changeReason: '根据已确认的正式版创建发放需求',
      })
      if (!live) return
      if (requirement.workspaceId !== workspaceId || requirement.planId !== plan.id || requirement.stableKey !== version.id) throw new Error(conflict)
      requirementSaved.value = true
    }
    const latest = await api.getPlan(workspaceId, plan.id)
    if (!live) return
    if (latest.workspaceId !== workspaceId || latest.id !== plan.id || latest.revisionNo !== plan.revisionNo + 1) throw new Error(conflict)
    const active = latest.status === 'DRAFT' ? await api.activatePlan(workspaceId, plan.id, latest.lockVersion) : latest
    if (!live) return
    if (active.workspaceId !== workspaceId || active.id !== plan.id || active.status !== 'ACTIVE') throw new Error(conflict)
    emit('ready', active)
    expanded.value = false
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="scope" class="setup">
    <button type="button" class="quiet" :aria-expanded="expanded" :disabled="busy" @click="expanded = !expanded">
      {{ expanded ? '收起计划设置' : '按此版本新建计划' }}
    </button>
    <div v-if="expanded">
      <p>{{ purposes[scope.purpose] }} · {{ scope.audience }} · {{ channelLabel(scope.channel) }} · {{ scope.region }}</p>
      <p>将创建并启用一项计划，需 1 份{{ typeLabel(version.content.typeCode, version.content.typeRule) }}，准备和交付截止均为使用开始时间。取消清单会保留计划。</p>
      <p v-if="fieldSummary(matching, version.content.typeRule)">匹配条件 · {{ fieldSummary(matching, version.content.typeRule) }}</p>
      <div class="config-grid">
        <label class="wide-label">新计划标题<input v-model="title" maxlength="512" :disabled="busy || !!created" /></label>
        <label>计划使用开始（{{ timezone }}）<input v-model="start" type="datetime-local" :disabled="busy || !!created" /></label>
        <label>计划使用结束（不含）<input v-model="end" type="datetime-local" :disabled="busy || !!created" /></label>
      </div>
      <p v-if="error" role="alert">{{ error }} {{ created ? '计划已保存，请核对当前进度后再继续。' : '' }}</p>
      <button type="button" class="secondary" :disabled="busy" @click="prepare">{{ created ? '继续核对并启用计划' : '确认创建并启用计划' }}</button>
    </div>
  </div>
</template>

<style scoped>
.setup { padding: 8px 12px; background: var(--soft); border-radius: 10px; }
.setup p { line-height: 1.7; margin-bottom: 10px; }
.setup label { min-width: 0; }
.setup .secondary { margin-top: 12px; }
[role=alert] { color: #a43929; }
</style>
