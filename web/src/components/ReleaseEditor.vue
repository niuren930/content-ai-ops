<script setup lang="ts">
import ReleasePlanSetup from './ReleasePlanSetup.vue'
import { channelLabel, purposes, typeLabel } from '../constants/contentDictionary'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { errorMessageOf } from '../api/feedback'
import { collectPages } from '../api/pagination'
import { localInWorkspace, utcFromWorkspace } from '../api/time'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetVersion, Plan, ReleaseItem, ReleaseView, WorkspacePermission } from '../types/api'
import { distributionTime, requestKeyForSubmission } from './distribution'
import UiPager from './UiPager.vue'

const props = defineProps<{
  /** 当前登录会话的接口客户端。 */
  api: PlatformApi
  /** 计划、资产和版本必须来自同一空间。 */
  workspaceId: string
  /** 创建时采用工作空间时区。 */
  timezone: string
  /** 计划和资产的读取权限分开判断。 */
  permissions: WorkspacePermission[]
  /** 仅允许修订打开表单时选中的草稿。 */
  draft: ReleaseView | null
  /** 版本详情内的快捷入口只预填该正式版本。 */
  initialVersion?: AssetVersion
}>()
const emit = defineEmits<{
  (event: 'saved', value: ReleaseView): void
  (event: 'cancel'): void
}>()
const busy = defineModel<boolean>('busy', { required: true })
const zone = props.draft?.revision.timezone || props.timezone || 'UTC'
const canReadAssets = computed(() => props.permissions.includes('ASSET_READ'))
/** 预填数据仅在创建时使用，不修改旧清单。 */
const initial = !props.draft && props.initialVersion?.workspaceId === props.workspaceId && props.initialVersion.status === 'PUBLISHED'
  && props.initialVersion.licenseStatus === 'VERIFIED' && props.initialVersion.publication ? props.initialVersion : undefined
const plans = ref<Plan[]>([])
const assets = ref<Asset[]>([])
/** 从可读版本快照提取清单行，不将来源证据带入发布请求。 */
function releaseItem(current: AssetVersion): ReleaseItem {
  return { id: current.id, assetId: current.assetId, assetVersionId: current.id,
    title: current.content.title, typeCode: current.content.typeCode }
}
const selectedItems = ref<ReleaseItem[]>(initial ? [releaseItem(initial)] : [...(props.draft?.items ?? [])])
const selectedAssetId = ref('')
const selectedVersionId = ref('')
const version = ref<AssetVersion>()
const search = ref('')
const page = ref(0)
const size = 20
const more = ref(false)
const searching = ref(false)
const loadingVersion = ref(false)
const assetError = ref('')
const planError = ref('')
/** 列表读取完成前不允许创建，避免迟到的列表覆盖刚启用的计划。 */
const plansLoaded = ref(false)
/** 一次发放只快捷创建一份计划。 */
const prepared = ref(false)
/** 只接收当前空间且匹配正式版的启用计划。 */
function usePreparedPlan(plan: Plan) {
  if (!live || plan.workspaceId !== props.workspaceId || plan.status !== 'ACTIVE' || !matchesPublication(plan)) return
  plans.value = [plan, ...plans.value.filter(item => item.id !== plan.id)]
  releaseForm.planId = plan.id
  prepared.value = true
}
const error = ref('')
const retry = ref(0)
const key = requestKeyForSubmission()
let live = true
onBeforeUnmount(() => { live = false })

/** 编辑保持原开放窗口，创建时从当前分钟起默认开放一周。 */
function local(value: string) {
  return localInWorkspace(value, zone).slice(0, 16)
}
const releaseForm = reactive({
  /** 来源计划在追加修订时保持不变。 */
  planId: props.draft?.planId ?? '',
  /** 展示给领取成员的清单标题。 */
  title: props.draft?.revision.title ?? initial?.content.title ?? '',
  /** 清单时区下的开放开始时间。 */
  openFrom: local(props.draft?.revision.openFrom ?? new Date().toISOString()),
  /** 结束时间不能超出计划使用窗口。 */
  openUntil: local(props.draft?.revision.openUntil ?? new Date(Date.now() + 7 * 86400000).toISOString()),
  /** 随清单修订保存的说明。 */
  note: props.draft?.revision.note ?? '',
})
const source = computed(() => plans.value.find(item => item.id === releaseForm.planId) ?? props.draft?.revision)
/** 正式版快速发放仅列出核准范围覆盖完整计划窗口的启用计划，保存时由服务端再次校验。 */
function matchesPublication(plan: Plan) {
  if (!initial) return true
  const scope = initial.publication
  return scope && plan.audience === scope.audience && plan.channel === scope.channel && plan.region === scope.region
    && plan.purpose === scope.purpose && Date.parse(plan.useFrom) >= Date.parse(scope.from)
    && Date.parse(plan.useUntil) <= Date.parse(scope.until) && Date.parse(plan.useUntil) > Date.now()
}
const duplicate = computed(() => selectedItems.value.some(item => item.assetVersionId === selectedVersionId.value))

/** 仅在编辑时加载范围选项，避免发布人查看回执时也读取全部计划。 */
async function loadPlans() {
  if (!props.permissions.includes('PLAN_READ')) return
  planError.value = ''
  try {
    const result = await collectPages((index, limit) => props.api.listPlans(props.workspaceId, index, limit), plan => plan.id, () => live)
    plans.value = result.filter(plan => plan.workspaceId === props.workspaceId && plan.status === 'ACTIVE' && matchesPublication(plan))
    plansLoaded.value = true
    if (!props.draft) releaseForm.planId = initial && plans.value.length > 1 ? '' : plans.value[0]?.id ?? ''
  } catch (cause) {
    planError.value = errorMessageOf(cause)
  }
}
onMounted(loadPlans)
watch(() => releaseForm.planId, () => {
  if (!props.draft && source.value && releaseForm.openUntil > local(source.value.useUntil)) {
    releaseForm.openUntil = local(source.value.useUntil)
  }
})

/** 标题检索只返回有正式版本的资产。输入或翻页后旧选择即时失效。 */
watch(search, () => { page.value = 0 }, { flush: 'sync' })
watch([search, page, retry], ([title, index], previous, cleanup) => {
  if (!canReadAssets.value || initial) return
  let active = true
  selectedAssetId.value = ''
  assets.value = []
  more.value = false
  searching.value = true
  assetError.value = ''
  /** 返回时核对检索条件，避免旧页面抢占当前选项。 */
  async function query() {
    try {
      const result = await props.api.listAssets(props.workspaceId, index, size, { title: title.trim(), publication: 'PUBLISHED' })
      if (!active) return
      assets.value = result.items.filter(asset => asset.workspaceId === props.workspaceId && asset.status !== 'WITHDRAWN' && asset.currentVersionId)
      more.value = result.hasMore
    } catch (cause) {
      if (active) assetError.value = errorMessageOf(cause)
    } finally {
      if (active) searching.value = false
    }
  }
  const delay = title && previous[0] !== title ? setTimeout(query, 250) : undefined
  if (!delay) void query()
  cleanup(() => { active = false; clearTimeout(delay) })
}, { immediate: true })

/** 只允许锁定当前正式版，不因较新的草稿或旧正式版误选。 */
watch(selectedAssetId, async (assetId, _, cleanup) => {
  let active = true
  cleanup(() => { active = false })
  version.value = undefined
  selectedVersionId.value = ''
  loadingVersion.value = false
  const asset = assets.value.find(item => item.id === assetId)
  if (!asset) return
  assetError.value = ''
  loadingVersion.value = true
  try {
    let index = 0
    while (active) {
      const result = await props.api.listVersions(props.workspaceId, asset.id, index++)
      if (!active) return
      const current = result.items.find(item => item.workspaceId === props.workspaceId && item.assetId === assetId
        && item.id === asset.currentVersionId && item.status === 'PUBLISHED')
      if (current) {
        version.value = current
        selectedVersionId.value = current.id
        return
      }
      if (!result.hasMore || !result.items.length) break
    }
    assetError.value = '当前正式版已变化，请重新查询资产。'
  } catch (cause) {
    if (active) assetError.value = errorMessageOf(cause)
  } finally {
    if (active) loadingVersion.value = false
  }
})

/** 一份清单最多包含 100 个不重复版本。 */
function addSelectedVersion() {
  const current = version.value
  if (!current || current.id !== selectedVersionId.value || duplicate.value || selectedItems.value.length >= 100) return
  selectedItems.value.push(releaseItem(current))
  selectedAssetId.value = ''
  error.value = ''
}

/** 未编辑的时间保留原秒数和偏移，避免仅改标题也改变开放窗口。 */
function instant(value: string, original?: string) {
  return original && local(original) === value ? original : utcFromWorkspace(value, zone)
}

/** 以原草稿锁版本提交修订，新建清单按请求内容幂等重试。 */
async function submitRelease() {
  if (busy.value || !props.permissions.includes('RELEASE_MANAGE')) return
  const draft = props.draft
  if (draft && (draft.workspaceId !== props.workspaceId || draft.status !== 'DRAFT')) return
  error.value = ''
  busy.value = true
  try {
    const openFrom = instant(releaseForm.openFrom, draft?.revision.openFrom)
    const openUntil = instant(releaseForm.openUntil, draft?.revision.openUntil)
    if (!openFrom || !openUntil || Date.parse(openFrom) >= Date.parse(openUntil)) throw new Error('开放结束时间必须晚于开始时间。')
    if (!source.value || !releaseForm.title.trim() || !selectedItems.value.length) throw new Error('请选择计划，填写标题并加入至少一个版本。')
    if (Date.parse(openUntil) > Date.parse(source.value.useUntil)) throw new Error('开放结束时间不能晚于计划使用结束时间。')
    if (initial) {
      const asset = await props.api.getAsset(props.workspaceId, initial.assetId)
      if (!live || !canReadAssets.value || !props.permissions.includes('RELEASE_MANAGE') || !props.permissions.includes('PLAN_READ')) return
      if (asset.workspaceId !== props.workspaceId || asset.id !== initial.assetId || asset.status === 'WITHDRAWN'
        || asset.currentVersionId !== initial.id) throw new Error('当前正式版已变化，请取消后刷新内容，再核对要发放的版本。')
    }
    const payload = {
      title: releaseForm.title.trim(), openFrom, openUntil, timezone: zone, note: releaseForm.note.trim(),
      items: selectedItems.value.map(item => ({ assetId: item.assetId, versionId: item.assetVersionId })),
    }
    const body = { ...payload, planId: releaseForm.planId }
    const result = draft
      ? await props.api.reviseRelease(props.workspaceId, draft.id, draft.lockVersion, payload)
      : await props.api.createRelease(props.workspaceId, key.forBody(body), body)
    if (!live) return
    if (result.workspaceId !== props.workspaceId) throw new Error('返回的清单与当前工作空间不一致。')
    emit('saved', result)
  } catch (cause) {
    error.value = errorMessageOf(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form class="panel form-stack release-form" :aria-busy="busy" @submit.prevent="submitRelease">
    <div class="dist-heading">
      <h2>{{ draft ? '追加清单修订' : '创建发布清单' }}</h2>
      <button class="quiet" type="button" :disabled="busy" @click="emit('cancel')">取消</button>
    </div>
    <div v-if="initial?.publication" class="scope">
      <strong>发放 v{{ initial.number }} · {{ initial.content.title }}</strong>
      <p>{{ purposes[initial.publication.purpose] }} · {{ initial.publication.audience }} · {{ channelLabel(initial.publication.channel) }} · {{ initial.publication.region }}</p>
      <p>仅列出上述范围内的有效计划。保存草稿后，仍须锁定清单、核验渠道并开放领取。</p>
    </div>
    <ReleasePlanSetup v-if="initial?.publication && plansLoaded && !prepared && permissions.includes('PLAN_MANAGE')" v-model:busy="busy"
      :version="initial" :workspace-id="workspaceId" :api="api" :timezone="zone" @ready="usePreparedPlan" />
    <p v-if="prepared" role="status">新计划已启用，请核对清单并保存草稿。</p>
    <h3>领取范围与排期</h3>
    <div class="config-grid">
      <label v-if="!draft">来源计划
        <select v-model="releaseForm.planId" required :disabled="busy">
          <option value="" disabled>请选择已启用计划</option>
          <option v-for="plan in plans" :key="plan.id" :value="plan.id">{{ plan.title }} · {{ plan.audience }} · {{ channelLabel(plan.channel) }}</option>
        </select>
      </label>
      <label>清单标题<input v-model="releaseForm.title" required maxlength="512" :disabled="busy" /></label>
      <label>开放开始（{{ zone }}）<input v-model="releaseForm.openFrom" type="datetime-local" required :disabled="busy" /></label>
      <label>开放结束（{{ zone }}，不含此刻）<input v-model="releaseForm.openUntil" type="datetime-local" required :disabled="busy" /></label>
      <label class="wide-label">修订说明<input v-model="releaseForm.note" maxlength="2000" :disabled="busy" /></label>
    </div>
    <p v-if="planError" role="alert">{{ planError }} <button class="quiet" type="button" @click="loadPlans">重试</button></p>
    <p v-else-if="source" class="scope">{{ source.audience }} · {{ channelLabel(source.channel) }} · {{ source.region }} · 使用至 {{ distributionTime(source.useUntil, zone) }}</p>
    <p v-else-if="initial && plansLoaded && !plans.length" class="muted">没有符合该版本范围的启用计划。{{ permissions.includes('PLAN_MANAGE') ? '请在上方新建计划。' : '请联系运营负责人安排计划。' }}</p>
    <p v-else class="muted">需要可读取的启用计划才能创建清单。</p>
    <fieldset v-if="!initial && canReadAssets" :disabled="busy">
      <legend>选择当前正式版</legend>
      <div class="picker">
        <label>搜索资产<input v-model="search" type="search" placeholder="按资产标题查找" maxlength="512" /></label>
        <label>资产
          <select v-model="selectedAssetId" :disabled="searching">
            <option value="" disabled>{{ searching ? '正在查询…' : assets.length ? '请选择资产' : '没有匹配的已发布资产' }}</option>
            <option v-for="asset in assets" :key="asset.id" :value="asset.id">{{ asset.title }}</option>
          </select>
        </label>
        <label>版本
          <select v-model="selectedVersionId" :disabled="!version">
            <option value="" disabled>{{ loadingVersion ? '读取中…' : '选择资产后自动匹配' }}</option>
            <option v-if="version" :value="version.id">v{{ version.number }} · {{ version.content.title }}</option>
          </select>
        </label>
        <button type="button" class="secondary" :disabled="!selectedVersionId || duplicate || selectedItems.length >= 100" @click="addSelectedVersion">{{ duplicate ? '已加入' : '加入清单' }}</button>
      </div>
      <UiPager v-if="page || more" v-model="page" :has-more="more" :count="assets.length" :size="size" />
      <p v-if="assetError" role="alert">{{ assetError }} <button type="button" class="quiet" @click="retry++">重试</button></p>
    </fieldset>
    <p v-else-if="!initial" class="muted">需要资产读取权限才能添加版本。</p>
    <h3>清单内容 · {{ selectedItems.length }} / 100</h3>
    <div v-if="!selectedItems.length" class="empty-state scope">选择资产后加入清单，锁定后将保留所选版本。</div>
    <div v-for="(item, index) in selectedItems" :key="item.assetVersionId" class="dist-row">
      <div><strong>{{ item.title }}</strong><p class="muted">{{ typeLabel(item.typeCode) }} · 版本 {{ item.assetVersionId.slice(0, 8) }}</p></div>
      <button v-if="!initial" type="button" class="quiet" :disabled="busy" @click="selectedItems.splice(index, 1)">移除</button>
    </div>
    <p v-if="error" class="notice" role="alert">{{ error }}</p>
    <button class="primary" type="submit" :disabled="busy || !selectedItems.length || !releaseForm.planId">{{ draft ? '保存新修订' : '保存草稿' }}</button>
  </form>
</template>

<style scoped>
.release-form { max-width: 980px; overflow-wrap: anywhere; }
.dist-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.config-grid label { min-width: 0; }
h3, legend { font-weight: 600; padding: 0; font-size: 15px; }
fieldset { margin: 0; padding: 0; border: 0; }
.picker { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)) auto; align-items: end; gap: 12px; margin-top: 10px; }
.scope { background: var(--soft); padding: 12px; font-size: 13px; border-radius: 8px; }
.primary { justify-self: start; }
@media(max-width: 960px) { .picker { grid-template-columns: 1fr; } }
</style>
