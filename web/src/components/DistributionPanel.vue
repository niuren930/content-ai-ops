<script setup lang="ts">
import { channelLabel } from '../constants/contentDictionary'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { collectPages, pageSize } from '../api/pagination'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import type { NoticeTarget, ReleaseStatus, ReleaseView, WorkspacePermission } from '../types/api'
import { channelItems, matchesText, receiptLabels } from './distribution'
import ClaimCenter from './ClaimCenter.vue'
import ReleaseDetail from './ReleaseDetail.vue'
import ReleaseEditor from './ReleaseEditor.vue'
import RequestFeedback from './RequestFeedback.vue'

const props = defineProps<{
  /** 当前成员有权读取整份清单的应领统计。 */
  showTargets?: boolean
  /** 消息目标只用于首次定位，不能替代读权限与受众校验。 */
  initialNotice?: NoticeTarget
  /** 问答打开的清单，继续通过原详情接口重新核验。 */
  initialReleaseId?: string
  /** 当前会话的发布与领取接口。 */
  api: PlatformApi
  /** 切换空间由工作区容器重新挂载本页。 */
  workspaceId: string
  /** 仅本人可使用领取文件。 */
  userId?: string
  /** 创建清单及展示领取时间所用时区。 */
  timezone: string
  /** 读取、修订、开放和领取动作各自授权。 */
  permissions: WorkspacePermission[]
}>()
const canRead = computed(() => props.permissions.includes('RELEASE_READ'))
const canManage = computed(() => props.permissions.includes('RELEASE_MANAGE'))
const canClaim = computed(() => props.permissions.includes('CLAIM_READ'))
const statuses: Record<ReleaseStatus, string> = {
  DRAFT: '草稿', LOCKED: '已锁定', OPEN: '已开放', CLOSED: '已关闭', INVALIDATED: '已失效',
}
/** 领取角色默认进入目录，不读取内部清单。 */
type Section = 'releases' | 'channels' | 'catalog' | 'claims'
/** 只将本人领取类消息交给受众入口。 */
const claimEntry = canClaim.value && props.initialNotice?.kind.startsWith('CLAIM_') ? props.initialNotice : undefined
const tab = ref<Section>(claimEntry ? (claimEntry.kind === 'CLAIM_COLLECT' ? 'catalog' : 'claims') : canRead.value ? 'releases' : 'catalog')
const internal = computed(() => tab.value === 'releases' || tab.value === 'channels')
const releases = ref<ReleaseView[]>([])
const keyword = ref('')
const status = ref<ReleaseStatus | ''>('')
/** 首次从发放提醒进入时若目标已经消失，不能自动选择另一份清单。 */
let requestedRelease = props.initialReleaseId || (props.initialNotice?.kind.startsWith('RELEASE_') ? props.initialNotice.targetId : '')
const selected = ref('')
const targetItem = ref('')
const detail = ref<ReleaseView>()
const editing = ref(false)
const draft = ref<ReleaseView | null>(null)
const busy = ref(false)
const loading = ref(false)
const reading = ref(false)
const error = ref('')
const notice = ref('')
let generation = 0
let live = true
onBeforeUnmount(() => { live = false })

const visible = computed(() => releases.value.filter(({ revision, status: state }) =>
  (!status.value || state === status.value) && matchesText(keyword.value, revision.title, channelLabel(revision.channel), revision.audience)))
const channel = ref('')
const query = ref('')
const verdict = ref('')
const queue = computed(() => releases.value
  .filter(row => row.status === 'LOCKED' || row.status === 'OPEN')
  .flatMap(row => channelItems(row).map(item => ({ ...item, release: row }))))
const channels = computed(() => [...new Set(queue.value.map(row => row.release.revision.channel))])
const matches = computed(() => queue.value.filter(({ release, item, latest, status }) =>
  (!channel.value || release.revision.channel === channel.value) && (!verdict.value || verdict.value === status)
  && matchesText(query.value, release.revision.title, item.title, latest?.targetIdentity ?? '')))

/** 更新列表内的对应清单，保留其他清单的顺序与筛选。 */
function replace(row: ReleaseView) {
  const index = releases.value.findIndex(item => item.id === row.id)
  if (index < 0) releases.value.unshift(row)
  else releases.value[index] = row
}

/** 详情含外部副本，切换清单或离开后丢弃上次请求。 */
async function select(id: string, itemId = '') {
  const request = ++generation
  const current = () => live && request === generation && canRead.value
  selected.value = id
  targetItem.value = itemId
  detail.value = undefined
  error.value = ''
  notice.value = ''
  reading.value = !!id
  if (!id) return
  try {
    const result = await props.api.getRelease(props.workspaceId, id)
    if (!current()) return
    if (result.workspaceId !== props.workspaceId || result.id !== id) throw new Error('清单与当前工作空间或选择不一致。')
    if (result.dispositions.length === pageSize) {
      result.dispositions = await collectPages((page, size) => props.api.listDispositions(props.workspaceId, id, page, size),
        row => row.id, current, result.dispositions)
    }
    if (!current()) return
    detail.value = result
    replace(result)
  } catch (cause) {
    if (current()) error.value = errorMessageOf(cause)
  } finally {
    if (current()) reading.value = false
  }
}

/** 拉取全部清单供跨页筛选。渠道页只使用列表中的回执摘要。 */
async function refresh() {
  const request = ++generation
  const current = () => live && request === generation && canRead.value
  loading.value = true
  reading.value = false
  detail.value = undefined
  error.value = ''
  notice.value = ''
  try {
    const rows = await collectPages((page, size) => props.api.listReleases(props.workspaceId, '', page, size), row => row.id, current)
    if (current()) releases.value = rows.filter(row => row.workspaceId === props.workspaceId)
  } catch (cause) {
    if (current()) {
      releases.value = []
      error.value = errorMessageOf(cause)
    }
  } finally {
    if (current()) loading.value = false
  }
  if (current() && !error.value && tab.value === 'releases') {
    if (requestedRelease) {
      const id = requestedRelease
      requestedRelease = ''
      await select(id)
      return
    }
    await select(visible.value.find(row => row.id === selected.value)?.id ?? visible.value[0]?.id ?? '')
  }
}
watch(canRead, allowed => {
  if (allowed) {
    if (!canClaim.value) tab.value = 'releases'
    void refresh()
  } else {
    generation++
    loading.value = reading.value = false
    releases.value = []
    detail.value = undefined
    editing.value = false
    if (tab.value !== 'claims') tab.value = 'catalog'
  }
}, { immediate: true })
/** 在渠道页刷新后按原选择恢复，避免对渠道页本身发起详情请求。 */
watch(tab, section => {
  if (section !== 'releases') notice.value = ''
  if (section === 'releases' && !loading.value && !reading.value && !detail.value && !error.value && visible.value.length) {
    void select(visible.value.find(row => row.id === selected.value)?.id ?? visible.value[0]!.id)
  }
})
watch([keyword, status], () => {
  if (!loading.value && !visible.value.some(row => row.id === selected.value)) void select(visible.value[0]?.id ?? '')
})

/** 打开渠道行时定位具体内容项，避免在清单里二次寻找。 */
function openItem(id: string, itemId: string) {
  tab.value = 'releases'
  keyword.value = status.value = ''
  void select(id, itemId)
}

/** 状态变更后保留刚处理的清单，避免当前筛选把结果隐藏。 */
function saved(row: ReleaseView, message: string) {
  if (!live || row.workspaceId !== props.workspaceId || !canRead.value) return
  if (editing.value) targetItem.value = ''
  editing.value = false
  selected.value = row.id
  detail.value = row
  replace(row)
  if (!visible.value.some(item => item.id === row.id)) keyword.value = status.value = ''
  notice.value = message
  error.value = ''
}

/** 只在进入编辑器后查询计划与资产。 */
function edit(row: ReleaseView | null) {
  draft.value = row
  editing.value = true
  error.value = notice.value = ''
}
</script>

<template>
  <section class="page-section distribution-page" :aria-busy="busy || loading || reading">
    <div class="page-heading">
      <div>
        <h1>{{ canRead ? '内容分发' : '领取中心' }}</h1>
        <p class="muted">{{ internal ? '锁定正式版本，逐项核验渠道回执后开放领取。' : '领取向你开放的内容，查看文件和使用记录。' }}</p>
      </div>
      <button v-if="canRead && canManage && internal && !editing" type="button" class="primary" :disabled="busy || loading || reading" @click="edit(null)">创建发布清单</button>
    </div>
    <ReleaseEditor v-if="editing && canManage && canRead" v-model:busy="busy" v-bind="{ api, workspaceId, timezone, permissions, draft }"
      @cancel="editing = false" @saved="tab = 'releases'; saved($event, draft ? '已保存新修订' : '清单草稿已保存')" />
    <template v-else>
      <nav class="subnav-tabs" aria-label="发布与领取">
        <button v-if="canRead" :disabled="busy" :class="{ active: tab === 'releases' }" :aria-pressed="tab === 'releases'" @click="tab = 'releases'">发布清单</button>
        <button v-if="canRead" :disabled="busy" :class="{ active: tab === 'channels' }" :aria-pressed="tab === 'channels'" @click="tab = 'channels'">渠道管理</button>
        <button v-if="canClaim" :disabled="busy" :class="{ active: tab === 'catalog' }" :aria-pressed="tab === 'catalog'" @click="tab = 'catalog'">领取目录</button>
        <button v-if="canClaim" :disabled="busy" :class="{ active: tab === 'claims' }" :aria-pressed="tab === 'claims'" @click="tab = 'claims'">领取记录</button>
      </nav>
      <template v-if="internal && canRead">
        <RequestFeedback :error="error" :notice="notice" :pending="busy || loading" reload-label="重新读取当前状态" @reload="refresh" />
        <p v-if="loading" role="status" class="muted">正在读取发布清单…</p>
        <section v-else-if="tab === 'channels'" class="panel form-stack channel-queue">
          <div class="dist-heading">
            <div><h2>渠道核验</h2><p class="muted">已锁定和已开放的清单 · 当前匹配 {{ matches.length }} 项</p></div>
            <button class="secondary" @click="refresh">刷新</button>
          </div>
          <div class="dist-filters">
            <input v-model="query" type="search" aria-label="搜索渠道内容" placeholder="搜索清单、内容或目标身份" />
            <select v-model="channel" aria-label="发布渠道"><option value="">全部渠道</option><option v-for="name in channels" :key="name" :value="name">{{ channelLabel(name) }}</option></select>
            <select v-model="verdict" aria-label="筛选核验状态"><option value="">全部核验状态</option><option v-for="(label, key) in receiptLabels" :key="key" :value="key">{{ label }}</option></select>
          </div>
          <div v-for="row in matches" :key="row.item.id" class="dist-row">
            <div><strong>{{ row.item.title }}</strong><p class="muted">{{ channelLabel(row.release.revision.channel) }} · {{ row.release.revision.title }} · {{ row.latest?.targetIdentity || '未录入目标' }}</p></div>
            <div class="row-actions">
              <span class="status-tag" :class="{ pending: !row.latest, danger: row.status === 'REJECTED' }">{{ receiptLabels[row.status] }}</span>
              <button class="quiet" @click="openItem(row.release.id, row.item.id)">查看清单</button>
            </div>
          </div>
          <div v-if="!matches.length" class="empty-state">
            <strong>暂无匹配的渠道内容</strong>
            <button v-if="query || channel || verdict" class="quiet" @click="query = channel = verdict = ''">清空筛选</button>
          </div>
        </section>
        <div v-else class="planning-layout">
          <aside class="plan-list">
            <div class="dist-heading">
              <h2>清单 · {{ visible.length }}</h2><button class="quiet" :disabled="busy" @click="refresh">刷新</button>
            </div>
            <input v-model="keyword" type="search" aria-label="搜索清单" placeholder="搜索标题、渠道或受众" :disabled="busy" />
            <select v-model="status" aria-label="清单状态" :disabled="busy">
              <option value="">全部状态</option><option v-for="(label, key) in statuses" :key="key" :value="key">{{ label }}</option>
            </select>
            <div class="choices">
              <button v-for="row in visible" :key="row.id" class="plan-choice" :class="{ selected: selected === row.id }" :aria-pressed="selected === row.id" :disabled="busy" @click="select(row.id)">
                <strong>{{ row.revision.title }}</strong>
                <span>{{ statuses[row.status] }} · {{ channelLabel(row.revision.channel) }} · {{ row.items.length }} 项</span>
              </button>
            </div>
          </aside>
          <p v-if="reading" class="empty-state" role="status">正在读取清单详情…</p>
          <ReleaseDetail v-else-if="detail" :show-targets="showTargets" :key="[detail.id, userId, ...permissions].join('/')" v-model:busy="busy" :release="detail" :status="statuses[detail.status]" :target="targetItem"
            :api="api" :can-claim="canClaim" :manage="canManage" :control="permissions.includes('RELEASE_CONTROL')" @edit="edit(detail)" @saved="saved" @reload="select(selected)" />
          <div v-else-if="!error" class="panel empty-state">
            <strong>{{ releases.length ? '没有匹配的清单' : '暂无发布清单' }}</strong>
            <button v-if="keyword || status" class="quiet" @click="keyword = status = ''">清空筛选</button>
            <p v-else-if="canManage">创建清单并加入正式版，开始准备发布。</p>
          </div>
        </div>
      </template>
      <ClaimCenter :key="[workspaceId, userId, ...permissions].join('/')" v-else-if="canClaim && (tab === 'catalog' || tab === 'claims')" :initial-notice="claimEntry" v-model:busy="busy" :section="tab"
        v-bind="{ api, workspaceId, timezone, userId }" :can-use="permissions.includes('CLAIM_USE')" @records="tab = 'claims'" />
    </template>
  </section>
</template>

<style>
.distribution-page { overflow-wrap: anywhere; }
.distribution-page :is(.dist-heading,.dist-row) { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.distribution-page :is(.dist-heading,.dist-row) > div:first-child { min-width: 0; flex: 1 1 180px; }
.distribution-page .dist-row { border-top: 1px solid var(--line); padding: 14px 0; }
.distribution-page :is(.row-actions,.dist-filters) { display: flex; align-items: center; gap: 9px; flex-wrap: wrap; }
.distribution-page .dist-filters > input { flex: 2 1 240px; }
.distribution-page .dist-filters > select { flex: 1 1 135px; }
.distribution-page .panel p { margin-bottom: 0; }
.distribution-page .panel .muted { font-size: 13px; }
.distribution-page .choices { display: grid; gap: 8px; max-height: 60vh; overflow-y: auto; }
.distribution-page .channel-queue .dist-row + .dist-row { margin-top: -16px; }
.distribution-page .plan-list { min-width: 0; }
.distribution-page .plan-choice:hover { border-color: var(--accent); }
.distribution-page summary { color: var(--muted); font-size: 13px; }
@media(max-width:960px) {
  .distribution-page .choices { max-height: 158px; }
  .distribution-page .planning-layout { grid-template-columns: minmax(0,1fr); }
}
@media(max-width:540px) {
  .distribution-page .subnav-tabs { gap: 0; }
  .distribution-page .subnav-tabs button { flex: 1; font-size: 13px; padding: 10px 2px; }
}
</style>
