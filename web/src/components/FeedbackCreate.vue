<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import type { ClaimView, FeedbackDetail, WorkspacePermission } from '../types/api'
import { distributionTime, requestKeyForSubmission } from './distribution'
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
  /** 用于识别本人领取记录。 */
  userId?: string
}>()

const busy = defineModel<boolean>('busy', { required: true })
const emit = defineEmits<{ saved: [value: FeedbackDetail]; cancel: [] }>()
const claims = ref<ClaimView[]>([])
const claimId = ref('')
const keyword = ref('')
const error = ref('')
const loadError = ref('')
const loading = ref(false)
const retry = ref(0)
const page = ref(0)
const more = ref(false)
const key = requestKeyForSubmission()
let mounted = true
onBeforeUnmount(() => { mounted = false })
/** 手填标识与领取记录分开保存，取消关联后不沿用领取版本。 */
const manual = reactive({ assetId: '', versionId: '', releaseId: '' })
const scenario = ref('')
const content = ref('')
const selected = computed(() => claims.value.find(row => row.id === claimId.value))
const canRead = computed(() => props.permissions.includes('CLAIM_READ'))
const ready = computed(() => scenario.value.trim() && content.value.trim()
  && (claimId.value ? selected.value : manual.assetId.trim() && manual.versionId.trim()))

/** 新搜索重置页码，按需追加领取记录，普通登记人只查询本人。 */
watch(keyword, () => { page.value = 0 }, { flush: 'sync' })
watch([canRead, retry, keyword, page], async ([read], _, onCleanup) => {
  if (!read) return
  let live = true
  onCleanup(() => { live = false })
  loading.value = true
  loadError.value = ''
  // 首屏搜索失败时只保留当前绑定，防止把上次的搜索结果当作本次匹配。
  if (!page.value) {
    claims.value = selected.value ? [selected.value] : []
    more.value = false
  }
  try {
    const manage = props.permissions.includes('FEEDBACK_MANAGE')
    const result = await props.api.listClaims(props.workspaceId, '', page.value, 20, {
      keyword: keyword.value.trim(), mine: !manage,
    })
    if (!live) return
    const rows = result.items.filter(row => row.consumerId === props.userId || manage)
    claims.value = [...new Map([...claims.value, ...rows].map(row => [row.id, row])).values()]
    more.value = result.hasMore
  } catch (cause) {
    if (live) loadError.value = errorMessageOf(cause)
  } finally {
    if (live) loading.value = false
  }
}, { immediate: true })

/** 一次提交只采用一种绑定来源，网络重试仅对相同内容复用幂等键。 */
async function submit() {
  if (!ready.value || busy.value) return
  const row = selected.value
  const payload = {
    assetId: row?.assetId ?? manual.assetId.trim(),
    versionId: row?.assetVersionId ?? manual.versionId.trim(),
    releaseId: row?.releaseId ?? (manual.releaseId.trim() || null),
    claimId: row?.id ?? null,
    scenario: scenario.value.trim(),
    content: content.value.trim(),
  }
  busy.value = true
  error.value = ''
  try {
    const result = await props.api.createFeedback(props.workspaceId, key.forBody(payload), payload)
    if (mounted) emit('saved', result)
  } catch (cause) {
    error.value = errorMessageOf(cause)
  } finally {
    if (mounted) busy.value = false
  }
}
</script>

<template>
  <form class="panel form-stack feedback-create" @submit.prevent="submit">
    <h2>提交使用反馈</h2>
    <fieldset class="form-stack" :disabled="busy">
      <template v-if="canRead">
        <RequestFeedback :error="loadError" reload-label="重新读取领取记录" @reload="retry++" />
        <input v-model="keyword" :disabled="busy" type="search" aria-label="搜索领取记录" placeholder="搜索标题、版本或清单 ID" />
        <label>从领取记录带入
          <select v-model="claimId" :disabled="loading">
            <option value="">{{ loading ? '正在读取领取记录…' : '不关联领取记录，手动填写版本' }}</option>
            <option v-for="row in claims" :key="row.id" :value="row.id">{{ row.title }} · {{ distributionTime(row.claimedAt, timezone) }} · {{ row.assetVersionId.slice(0,8) }}{{ row.consumerId === userId ? '' : ' · 团队' }}</option>
          </select>
        </label>
        <button v-if="more && !loadError" type="button" class="quiet" :disabled="loading || busy" @click="page++">加载更多领取记录</button>
        <p v-if="!loading && !loadError && !claims.length && !more" class="muted">{{ keyword ? '没有匹配的领取记录' : '暂无领取记录，可直接填写资产和版本。' }}</p>
      </template>
      <div v-if="selected" class="binding">
        <strong>{{ selected.title }}</strong>
        <p class="muted">资产 {{ selected.assetId }}<br />版本 {{ selected.assetVersionId }}<br />清单 {{ selected.releaseId }}</p>
      </div>
      <div v-else class="config-grid">
        <label>资产 ID<input v-model="manual.assetId" required /></label>
        <label>版本 ID<input v-model="manual.versionId" required /></label>
        <label v-if="canRead" class="wide-label">清单 ID（可选）<input v-model="manual.releaseId" /></label>
      </div>
      <label>使用场景<input v-model="scenario" required maxlength="512" placeholder="例如顾问在招生咨询中使用" /></label>
      <label>反馈内容<textarea v-model="content" required maxlength="4000" rows="4" placeholder="描述遇到的问题、影响和期望的改进" /></label>
      <RequestFeedback :error="error" />
      <div class="fb-row">
        <button type="button" class="secondary" @click="emit('cancel')">取消</button>
        <button class="primary" type="submit" :disabled="!ready || busy">{{ busy ? '提交中…' : '提交反馈' }}</button>
      </div>
    </fieldset>
  </form>
</template>

<style scoped>
fieldset { margin: 0; border: 0; padding: 0; grid-template-columns: minmax(0,1fr); }
.binding { background: var(--soft); padding: 12px; border-radius: 8px; }
</style>
