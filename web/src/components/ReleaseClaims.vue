<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import UsageOverview from './UsageOverview.vue'
import { checkUsage } from './production'
import type { UsageReport, ClaimCount, ClaimView, ReleaseView } from '../types/api'
import { errorMessageOf } from '../api/feedback'
import { distributionTime } from './distribution'
import UiPager from './UiPager.vue'
import ReleaseTargets from './ReleaseTargets.vue'
import RequestFeedback from './RequestFeedback.vue'

const props = defineProps<{
  /** 当前成员有权读取整份清单的应领统计。 */
  showTargets?: boolean
  /** 当前会话的接口。 */
  api: PlatformApi
  /** 由已授权的清单提供内容项名称和时区。 */
  release: ReleaseView
}>()
/** 未领取按内容项计，其余按领取记录计，确认使用后仍可能失效。 */
type Group = 'unclaimed' | 'claimed' | 'confirmed' | 'invalidated'
const expanded = ref(false)
/** 仅有全空间权限时按需展开使用统计，不加载额外人员明细。 */
const usageOpen = ref(false)
/** 本轮清单修订的使用指标。 */
const usage = ref<UsageReport>()
/** 独立展示统计异常，保留原有领取入口。 */
const usageError = ref('')
watch([expanded, () => props.showTargets, () => props.release.id, () => props.release.revision.id], () => { usageOpen.value = false })
watch([usageOpen, expanded, () => props.showTargets, () => props.api, () => props.release], async (_, __, onCleanup) => {
  const job = new AbortController()
  onCleanup(() => job.abort())
  usage.value = undefined
  usageError.value = ''
  if (!usageOpen.value || !props.showTargets || !expanded.value) return
  try {
    const result = await props.api.usageReport(props.release.workspaceId, props.release.id, job.signal)
    if (!job.signal.aborted) usage.value = checkUsage(result, props.release)
  } catch (cause) { if (!job.signal.aborted) usageError.value = errorMessageOf(cause) }
})
const selected = ref<Group>()
const counts = ref<ClaimCount[]>([])
const records = ref<ClaimView[]>([])
const loading = ref(false)
const error = ref('')
const page = ref(0)
const size = 10
const more = ref(false)
const retry = ref(0)
const titles = computed(() => new Map(props.release.items.map(item => [item.id, item.title])))
const unclaimed = computed(() => {
  const claimed = new Set(counts.value.map(item => item.releaseItemId))
  return props.release.items.filter(item => !claimed.has(item.id))
})
const groups = computed(() => {
  const total = (key: keyof Pick<ClaimCount, 'claimed' | 'confirmed' | 'invalidated'>) =>
    counts.value.reduce((sum, item) => sum + item[key], 0)
  return [
    { key: 'unclaimed', label: '未领取内容项', count: unclaimed.value.length },
    { key: 'claimed', label: '已领取', count: total('claimed') },
    { key: 'confirmed', label: '已确认使用', count: total('confirmed') },
    { key: 'invalidated', label: '已失效', count: total('invalidated') },
  ] as const
})

/** 展开时先取汇总，点击某一组才请求该页名单。 */
watch([expanded, selected, page, retry], async (_, __, onCleanup) => {
  let live = true
  onCleanup(() => { live = false })
  records.value = []
  loading.value = false
  more.value = false
  error.value = ''
  if (!expanded.value || selected.value === 'unclaimed') return
  const { workspaceId, id } = props.release
  loading.value = true
  try {
    if (!selected.value) {
      counts.value = []
      const data = await props.api.claimReport(workspaceId, id)
      if (live) counts.value = data.filter(row => titles.value.has(row.releaseItemId))
    } else {
      const data = await props.api.listClaims(workspaceId, id, page.value, size, {
        confirmed: selected.value === 'confirmed', invalidated: selected.value === 'invalidated',
      })
      if (!live) return
      records.value = data.items.filter(row => row.releaseId === id && titles.value.has(row.releaseItemId))
      more.value = data.hasMore
    }
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause)
  } finally {
    if (live) loading.value = false
  }
})
</script>

<template>
  <article class="panel" :aria-busy="loading">
    <div class="dist-heading">
      <h2>领取与使用</h2>
      <button class="secondary" :aria-expanded="expanded" @click="selected = undefined; page = 0; expanded = !expanded">
        {{ expanded ? '收起领取情况' : '查看领取情况' }}
      </button>
    </div>
    <template v-if="expanded">
      <ReleaseTargets v-if="showTargets" :api="api" :release="release" />
      <template v-if="showTargets">
        <button type="button" class="secondary" :aria-expanded="usageOpen" @click="usageOpen = !usageOpen">{{ usageOpen ? '收起使用统计' : '查看使用统计' }}</button>
        <template v-if="usageOpen">
          <p v-if="usageError" role="alert">{{ usageError }}</p>
          <UsageOverview v-else-if="usage" :report="usage" :timezone="release.revision.timezone" />
          <p v-else role="status">正在读取使用指标…</p>
        </template>
      </template>
      <p class="muted">仅统计你可见的记录。未领取表示该内容项没有可见领取记录。已领取包含失效记录，重复确认只计一次。</p>
      <RequestFeedback :error="error" :pending="loading" reload-label="重试查询" @reload="retry++" />
      <div v-if="selected || (!loading && !error)" class="row-actions">
        <button v-for="group in groups" :key="group.key" :aria-pressed="selected === group.key"
          :class="selected === group.key ? 'primary' : 'secondary'" @click="page = 0; selected = group.key">
          {{ group.label }} · {{ group.count }}
        </button>
      </div>
      <p v-if="loading" role="status" class="muted">正在读取领取情况…</p>
      <template v-else-if="selected && !error">
        <template v-if="selected === 'unclaimed'">
          <p v-for="item in unclaimed" :key="item.id">{{ item.title }} · 版本 {{ item.assetVersionId }}</p>
          <p v-if="!unclaimed.length" class="muted">每个内容项都有可见领取记录。</p>
        </template>
        <template v-else>
          <section v-for="row in records" :key="row.id" class="dist-row">
            <div>
              <strong>{{ titles.get(row.releaseItemId) }}</strong>
              <p class="muted">领取人 {{ row.consumerId }} · {{ distributionTime(row.claimedAt, release.revision.timezone) }}</p>
              <p v-if="row.invalidationReason || row.blockedReason">{{ row.invalidationReason || row.blockedReason }}</p>
            </div>
            <span class="status-tag">{{ row.status === 'INVALIDATED' ? '已失效' : row.downloadable ? '可访问' : '当前不可访问' }}</span>
          </section>
          <p v-if="!records.length" class="muted">暂无符合条件的领取记录。</p>
          <UiPager v-if="page || more" v-model="page" :count="records.length" :size="size" :has-more="more" />
        </template>
      </template>
    </template>
  </article>
</template>
