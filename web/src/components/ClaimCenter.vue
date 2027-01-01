<script setup lang="ts">
import { channelLabel, typeLabel } from '../constants/contentDictionary'
import { workspaceTime } from '../api/time'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { saveBlob } from '../api/download'
import { errorMessageOf } from '../api/feedback'
import { collectPages, pageSize } from '../api/pagination'
import type { PlatformApi } from '../api/platform'
import type { CatalogView, ClaimView, NoticeTarget } from '../types/api'
import { distributionTime, matchesText, requestKeyForSubmission } from './distribution'
import { formatBytes } from './uploadFiles'
import UiPager from './UiPager.vue'
import RequestFeedback from './RequestFeedback.vue'

const props = defineProps<{
  /** 当前会话的接口。 */
  api: PlatformApi
  /** 目录、领取记录与实际文件必须使用同一个工作空间。 */
  workspaceId: string
  /** 本人身份来自登录会话。 */
  userId?: string
  /** 记录时间按工作空间时区展示。 */
  timezone: string
  /** 团队记录可读不代表可以代他人使用。 */
  canUse: boolean
  /** 在目录和记录间切换时保留两组筛选。 */
  section: 'catalog' | 'claims'
  /** 只传递服务端返回的本人消息标识，详情和目录仍重新查询。 */
  initialNotice?: NoticeTarget
}>()
const emit = defineEmits<{ (event: 'records'): void }>()
const busy = defineModel<boolean>('busy', { required: true })
const catalog = ref<CatalogView[]>([])
const claims = ref<ClaimView[]>([])
const detail = ref<ClaimView>()
const detailPanel = ref<HTMLElement>()
const keyword = ref('')
const query = ref('')
const channel = ref('')
const scope = ref('')
const available = ref(false)
/** 从待领取提醒进入时，只展示匹配的清单及内容项，可显式返回全部。 */
const requested = ref(props.initialNotice?.kind === 'CLAIM_COLLECT' ? props.initialNotice : undefined)
const note = ref('')
const loading = ref(false)
const reading = ref(false)
const error = ref('')
const notice = ref('')
const key = requestKeyForSubmission()
const eventLabels = { CLAIMED: '领取', VIEWED: '查看', DOWNLOADED: '下载', CONFIRMED_USE: '确认使用' }
let live = true
let sequence = 0
onBeforeUnmount(() => { live = false })

const channels = computed(() => [...new Set(catalog.value.map(row => row.channel))])
/** 已领取标志来自目录的本人映射，不依赖历史列表翻到了哪一页。 */
const mine = computed(() => new Map(catalog.value.flatMap(row => Object.entries(row.myClaims))))
const titles = computed(() => new Map(catalog.value.flatMap(row => row.items.map(item => [item.id, item.title] as const))))
const matches = computed(() => catalog.value.filter(row => (!requested.value || row.releaseId === requested.value.targetId) && (!channel.value || row.channel === channel.value))
  .map(row => ({ ...row, items: row.items.filter(item =>
    (!requested.value || item.id === requested.value.detailId) && matchesText(keyword.value, item.title, row.title, row.audience) && (!available.value || !mine.value.has(item.id))) }))
  .filter(row => row.items.length))
const page = ref(0)
const size = 12
const more = ref(false)
const listing = ref(false)
const listError = ref('')
const retry = ref(0)
const records = computed(() => claims.value.filter(row => {
  if (scope.value === 'mine') return row.consumerId === props.userId
  if (scope.value === '已确认使用' || !scope.value) return true
  return state(row) === scope.value
}))

/** 普通查询直接分页，实时访问资格需逐条计算，只补读到能判断下一页为止。 */
async function history(current: () => boolean) {
  const filter = {
    keyword: query.value.trim(), mine: scope.value === 'mine', invalidated: scope.value === '已失效',
    confirmed: scope.value === '已确认使用',
  }
  if (scope.value !== '可访问' && scope.value !== '当前不可访问') {
    return props.api.listClaims(props.workspaceId, '', page.value, size, filter)
  }
  const matches: ClaimView[] = []
  const seen = new Set<string>()
  const offset = page.value * size
  let index = 0
  while (current() && matches.length <= offset + size) {
    const batch = await props.api.listClaims(props.workspaceId, '', index++, size, filter)
    const previous = seen.size
    for (const row of batch.items) {
      if (seen.has(row.id)) continue
      seen.add(row.id)
      if (state(row) === scope.value) matches.push(row)
    }
    if (!batch.hasMore) break
    if (seen.size === previous) throw new Error('领取分页没有返回新记录，请刷新后重试。')
  }
  return { items: matches.slice(offset, offset + size), hasMore: matches.length > offset + size }
}

/** 条件改变后回到首页，避免沿用上一条记录的确认说明。 */
watch([scope, query], () => { page.value = 0 }, { flush: 'sync' })
watch([page, scope, query, retry], () => {
  if (props.section !== 'claims') return
  sequence++
  reading.value = false
  detail.value = undefined
  note.value = notice.value = error.value = ''
}, { flush: 'sync' })

/** 目录不请求团队领取历史，切换、撤权和新查询会丢弃旧分页响应。 */
watch([() => props.section, page, scope, query, retry], async (_, __, onCleanup) => {
  let current = true
  onCleanup(() => { current = false })
  listing.value = false
  listError.value = ''
  claims.value = []
  more.value = false
  if (props.section !== 'claims') return
  listing.value = true
  try {
    const data = await history(() => current)
    if (!current) return
    claims.value = data.items
    more.value = data.hasMore
    if (!data.items.length && page.value > 0) page.value = 0
  } catch (cause) {
    if (current) listError.value = errorMessageOf(cause)
  } finally {
    if (current) listing.value = false
  }
}, { immediate: true })

/** 已失效优先于下载标志，避免把撤回记录标成可用。 */
function state(row: ClaimView) {
  return row.status === 'INVALIDATED' ? '已失效' : row.downloadable ? '可访问' : '当前不可访问'
}

/** 记录操作仅限本人且服务端仍允许访问。 */
function usable(row: ClaimView) {
  return !!props.userId && props.userId === row.consumerId && props.canUse && row.status === 'ACTIVE' && row.downloadable
}

/** 单独读取受众可见的目录与本人领取标记。 */
async function refresh() {
  const request = ++sequence
  const current = () => live && sequence === request
  loading.value = true
  reading.value = false
  detail.value = undefined
  error.value = notice.value = note.value = ''
  try {
    const items = await collectPages((page, size) => props.api.listClaimCatalog(props.workspaceId, page, size), row => row.releaseId, current)
    if (!current()) return
    catalog.value = items.filter(row => row.status === 'OPEN')
  } catch (cause) {
    if (current()) {
      catalog.value = []
      error.value = errorMessageOf(cause)
    }
  } finally {
    if (current()) loading.value = false
  }
}
onMounted(() => {
  const row = props.initialNotice
  if (props.section === 'claims' && row && ['CLAIM_WITHDRAWN','CLAIM_CONFIRM'].includes(row.kind)) void select(row.targetId)
  else void refresh()
})
watch(() => props.section, section => {
  if (section === 'catalog') {
    void refresh()
  }
})

/** 以服务端结果替换当前记录和列表行，不在本地模拟查看或下载事件。 */
function display(row: ClaimView, focus = false) {
  detail.value = row
  const index = claims.value.findIndex(item => item.id === row.id)
  if (index >= 0) claims.value[index] = row
  if (focus) void nextTick(() => detailPanel.value?.focus())
}

/** 查详情时移除旧按钮，丢弃迟到响应。超过首屏的时间线按需补读。 */
async function select(id: string, keepNote = false) {
  const request = ++sequence
  const current = () => live && sequence === request
  detail.value = undefined
  if (!keepNote) note.value = ''
  reading.value = true
  error.value = notice.value = ''
  emit('records')
  try {
    const result = await props.api.getClaim(props.workspaceId, id)
    if (!current()) return
    if (result.id !== id) throw new Error('领取记录与当前选择不一致。')
    if (result.events.length === pageSize) {
      result.events = await collectPages((page, size) => props.api.listClaimEvents(props.workspaceId, id, page, size),
        row => row.id, current, result.events)
    }
    if (current()) display(result, !keepNote)
  } catch (cause) {
    if (current()) error.value = errorMessageOf(cause)
  } finally {
    if (current()) reading.value = false
  }
}

/** 领取锁定的内容项，超时重试沿用原请求键。 */
async function claim(releaseId: string, itemId: string) {
  if (busy.value || !props.canUse || mine.value.has(itemId)) return
  busy.value = true
  error.value = notice.value = note.value = ''
  try {
    const result = await props.api.createClaim(props.workspaceId, releaseId, itemId, key.forBody({ releaseId, itemId }))
    if (!live) return
    key.clear()
    query.value = scope.value = ''
    page.value = 0
    display(result, true)
    emit('records')
    notice.value = '领取成功，可在清单开放且版本有效时访问文件。'
  } catch (cause) {
    error.value = errorMessageOf(cause)
  } finally {
    busy.value = false
  }
}

/** 文件下载始终重新鉴权，权限变化时重读记录并保留失败提示。 */
async function use(action: 'view' | 'confirm' | 'download', fileId?: string) {
  const row = detail.value
  if (!row || busy.value || !usable(row)) return
  busy.value = true
  error.value = notice.value = ''
  try {
    if (action === 'download') {
      const file = row.files.find(item => item.fileId === fileId)
      if (!file) return
      const blob = await props.api.downloadClaimFile(props.workspaceId, row.id, file.fileId)
      if (!live) return
      saveBlob(blob, file.originalName)
      await select(row.id, true)
    } else {
      const result = action === 'view'
        ? await props.api.recordClaimView(props.workspaceId, row.id)
        : await props.api.confirmClaimUse(props.workspaceId, row.id, note.value.trim())
      if (!live || result.id !== row.id) return
      display(result)
      if (action === 'confirm') note.value = ''
      notice.value = action === 'view' ? '已记录查看行为' : '已确认使用'
    }
  } catch (cause) {
    if (!live) return
    await select(row.id, true)
    error.value = errorMessageOf(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="form-stack" :aria-busy="loading || listing || reading || busy">
    <RequestFeedback :error="error || listError" :notice="notice" :pending="loading || busy || listing" reload-label="刷新领取中心" @reload="section === 'catalog' ? refresh() : retry++" />
    <p v-if="loading" role="status" class="muted">正在读取领取中心…</p>
    <template v-else-if="section === 'catalog'">
      <p v-if="requested" class="muted">{{ matches.length ? '已定位到提醒中的资料。' : '该资料已不可见或不符合筛选条件。' }} <button type="button" class="quiet" @click="requested = undefined; keyword = channel = ''; available = false">查看全部目录</button></p>
      <div class="dist-filters">
        <input v-model="keyword" type="search" aria-label="搜索目录" placeholder="搜索清单、内容或受众" />
        <select v-model="channel" aria-label="领取渠道"><option value="">全部渠道</option><option v-for="name in channels" :key="name" :value="name">{{ channelLabel(name) }}</option></select>
        <label v-if="canUse" class="unclaimed"><input v-model="available" type="checkbox" />仅看未领取</label>
        <button class="secondary" :disabled="busy" @click="refresh">刷新</button>
      </div>
      <div v-if="matches.length" class="distribution-grid">
        <article v-for="row in matches" :key="row.releaseId" class="panel release-card">
          <header>
            <div><h2>{{ row.title }}</h2><p class="muted">{{ channelLabel(row.channel) }} · {{ row.audience }}</p></div>
            <span class="status-tag info">{{ row.items.length }} 项</span>
          </header>
          <p class="muted">{{ workspaceTime(row.openFrom, row.timezone) }} 至 {{ workspaceTime(row.openUntil, row.timezone) }}（不含结束时刻） · {{ row.timezone }}</p>
          <div v-for="item in row.items" :key="item.id" class="catalog-item">
            <div><strong>{{ item.title }}</strong><p class="muted">{{ typeLabel(item.typeCode) }} · 版本 {{ item.assetVersionId.slice(0, 8) }}</p></div>
            <button v-if="mine.has(item.id)" class="secondary" :disabled="busy" @click="select(mine.get(item.id)!)">已领取 · 查看</button>
            <button v-else-if="canUse" class="primary" :disabled="busy" @click="claim(row.releaseId, item.id)">领取</button>
          </div>
        </article>
      </div>
      <div v-else-if="!error" class="panel empty-state">
        <p>{{ catalog.length ? '没有符合筛选条件的内容' : '当前没有匹配你受众组的开放清单，或尚未到开放窗口。' }}</p>
        <button v-if="catalog.length" class="quiet" @click="requested = undefined; keyword = channel = ''; available = false">清空筛选</button>
      </div>
    </template>
    <template v-else>
      <div class="dist-filters">
        <input v-model="query" :disabled="busy" type="search" aria-label="搜索领取记录" placeholder="搜索清单、内容、版本或领取人" />
        <select v-model="scope" :disabled="busy" aria-label="筛选领取记录">
          <option value="">全部记录</option><option value="mine">我的领取</option>
          <option>已确认使用</option><option>可访问</option><option>当前不可访问</option><option>已失效</option>
        </select>
        <button class="secondary" :disabled="busy || listing" @click="retry++">刷新</button>
      </div>
      <p v-if="listing" class="muted" role="status">正在读取领取记录…</p>
      <p v-if="reading" class="muted" role="status">正在读取领取详情…</p>
      <article v-if="detail" ref="detailPanel" tabindex="-1" class="panel claim-detail">
        <div class="dist-heading">
          <div>
            <h2>{{ titles.get(detail.releaseItemId) || detail.title }}</h2>
            <p class="muted">{{ detail.title }} · {{ detail.audience }} · 领取于 {{ distributionTime(detail.claimedAt, timezone) }}</p>
          </div>
          <span class="status-tag" :class="{ danger: state(detail) !== '可访问' }">{{ state(detail) }}</span>
          <button class="quiet" :disabled="busy" @click="detail = undefined; note = ''; notice = ''">收起详情</button>
        </div>
        <p v-if="detail.blockedReason || detail.invalidationReason" class="notice">{{ detail.blockedReason || detail.invalidationReason }}</p>
        <p v-if="detail.consumerId !== userId" class="muted">团队记录，仅领取人可下载或确认使用。</p>
        <details>
          <summary>查看领取版本</summary>
          <p class="muted">清单 {{ detail.releaseId }} · 资产 {{ detail.assetId }} · 版本 {{ detail.assetVersionId }}</p>
        </details>
        <div v-for="file in detail.files" :key="file.fileId" class="dist-row">
          <div>
            <strong>{{ file.originalName }}</strong>
            <p class="muted">{{ formatBytes(file.sizeBytes) }} · {{ file.mimeType }}</p>
            <details><summary>SHA-256</summary>{{ file.sha256 }}</details>
          </div>
          <button v-if="usable(detail)" class="secondary" :disabled="busy" @click="use('download', file.fileId)">下载</button>
        </div>
        <form v-if="usable(detail)" class="dist-filters" @submit.prevent="use('confirm')">
          <button type="button" class="secondary" :disabled="busy" @click="use('view')">记录查看</button>
          <input v-model="note" maxlength="1000" aria-label="确认使用说明" placeholder="确认使用说明（可选）" :disabled="busy" />
          <button class="primary" :disabled="busy">确认已使用</button>
        </form>
        <h3>使用记录</h3>
        <p v-if="!detail.events?.length" class="muted">暂无使用记录</p>
        <ol v-else class="timeline-list claim-timeline">
          <li v-for="event in detail.events" :key="event.id">
            <strong>{{ eventLabels[event.eventType] }}</strong><span>{{ distributionTime(event.occurredAt, timezone) }}</span><p>{{ event.detail }}</p>
          </li>
        </ol>
      </article>
      <div class="panel table-panel" tabindex="0" role="region" aria-label="领取记录">
        <table role="table">
          <thead role="rowgroup"><tr role="row"><th>内容与清单</th><th>状态</th><th>领取人</th><th>领取时间</th><th>操作</th></tr></thead>
          <tbody role="rowgroup">
            <tr v-for="row in records" role="row" :key="row.id" :class="{ selected: row.id === detail?.id }">
              <td role="cell"><strong>{{ titles.get(row.releaseItemId) || row.title }}</strong><p class="muted">{{ titles.has(row.releaseItemId) ? row.title + ' · ' : '' }}版本 {{ row.assetVersionId?.slice(0, 8) }}</p></td>
              <td role="cell"><span class="status-tag" :class="{ danger: state(row) !== '可访问' }">{{ state(row) }}</span></td>
              <td role="cell" :title="row.consumerId">{{ row.consumerId === userId ? '我' : row.consumerId?.slice(0, 8) }}</td>
              <td role="cell">{{ distributionTime(row.claimedAt, timezone) }}</td>
              <td role="cell"><button class="secondary" :disabled="busy" @click="select(row.id)">查看详情</button></td>
            </tr>
          </tbody>
        </table>
        <p v-if="!records.length && !error && !listError && !listing" class="empty-state">{{ scope || query ? '没有符合筛选条件的领取记录' : '尚无领取记录' }}</p>
      </div>
      <UiPager v-if="page || more" v-model="page" :count="records.length" :size="size" :has-more="more" :inert="listing || busy" />
    </template>
  </div>
</template>

<style scoped>
.unclaimed { display: flex; align-items: center; gap: 6px; padding: 0 8px; }
.unclaimed input { width: auto; }
.distribution-grid { align-items: start; }
.catalog-item { padding-bottom: 2px; }
.catalog-item > div { flex: 1 1 120px; min-width: 0; }
.claim-detail { margin: 0; scroll-margin: 20px; }
.claim-detail:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
.claim-timeline { margin: 0; max-height: 260px; overflow: auto; }
.selected { background: var(--tint); }
@media(max-width:720px) {
  .table-panel table { min-width: 0; }
  thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  tbody,tr { display: grid; }
  tr { grid-template-columns: 1fr auto; align-items: center; padding: 14px; gap: 8px; border-bottom: 1px solid var(--line); }
  td { padding: 0; border: 0; white-space: normal; min-width: 0; }
  td:nth-child(even),td:last-child { text-align: right; }
  td:nth-child(3)::before { content: '领取人 '; }
  td:last-child { grid-column: span 2; }
}
</style>
