<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { errorMessageOf } from '../api/feedback'
import { workspaceTime } from '../api/time'
import type { PlatformApi } from '../api/platform'
import type { InboxFilter, InboxNotice, NoticeKind, NoticeTarget } from '../types/api'
import UiIcon from './UiIcon.vue'
import UiPager from './UiPager.vue'

/** 消息只保留在当前空间的组件内，退出和切换身份时销毁。 */
const props = defineProps<{
  /** 当前会话。 */
  api: PlatformApi
  /** 父级已核对的工作空间。 */
  workspaceId: string
  /** 展示空间名便于核对。 */
  name: string
  /** 所有时间统一显示为空间时区。 */
  timezone: string
  /** 正文正提交业务变更时不从消息跳走。 */
  busy: boolean
}>()
/** 跳转只使用服务端返回的对象标识。 */
const emit = defineEmits<{ visit: [target: NoticeTarget] }>()
/** 每个动作描述本人可以核对的下一步。 */
const actions: Record<NoticeKind, string> = {
  ORDER_ASSIGN: '分派制作人', ORDER_ACCEPT: '接收制作单', ORDER_DELIVER: '提交制作成果', ORDER_REVISE: '修改退回稿件',
  ORDER_REVIEW: '审核制作成果', ORDER_PUBLISH: '制作成果入库', VERSION_REVIEW: '审核版本', VERSION_REVISE: '修订退回版本',
  VERSION_LICENSE: '核验来源许可', VERSION_PUBLISH: '版本入库', VERSION_EXPIRY: '核对正式版使用期限',
  RELEASE_LOCK: '锁定发放清单', RELEASE_OPEN: '核验回执并开放', RELEASE_DISPOSE: '处置外部副本',
  CLAIM_COLLECT: '领取资料', CLAIM_CONFIRM: '确认使用', CLAIM_WITHDRAWN: '停止使用已撤回资料',
  FEEDBACK_HANDLE: '跟进反馈', FEEDBACK_RESULT: '查看反馈结果',
}
/** 紧急包括撤回、逾期和未来 48 小时内到期。 */
const filters: Record<InboxFilter, string> = { ALL: '全部', UNREAD: '未读', URGENT: '紧急' }
/** 不同时效阶段具有独立的已读回执。 */
const phases = { NORMAL: '', SOON: '48 小时内到期', LATE: '已到期', WITHDRAWN: '已撤回' }
/** 每次只请求一页消息。 */
const size = 10
/** 页面可见时每分钟复核一次，无需外部消息服务。 */
const refreshMs = 60_000
/** 原生模态对话框支持键盘焦点隔离和 Esc 关闭。 */
const dialog = ref<HTMLDialogElement>()
/** 收起后只请求数量。 */
const expanded = ref(false)
/** 服务端未读数，错误时不伪报为零。 */
const count = ref<number>()
/** 当前列表条件。 */
const filter = ref<InboxFilter>('ALL')
/** 零基页码。 */
const page = ref(0)
/** 当前页从服务端重新授权的提醒。 */
const rows = ref<InboxNotice[]>([])
/** 只提交当前页上未读的消息。 */
const unread = computed(() => rows.value.filter(row => !row.read))
/** 服务端决定能否翻页。 */
const more = ref(false)
/** 网络读取期间防止重复翻页。 */
const loading = ref(false)
/** 已读请求完成前禁止重复提交。 */
const saving = ref(false)
/** 当前页故障不影响其他业务入口。 */
const error = ref('')
/** 后台请求与人工刷新共用代次，旧身份返回的结果必须丢弃。 */
let sequence = 0
/** 仅在页面挂载期间持有计时器。 */
let timer: ReturnType<typeof setInterval>
/** 后台复核不抢占正在阅读的焦点，读取失败则清空旧标题。 */
async function refresh(background = false) {
  if (saving.value || (background && (loading.value || document.hidden))) return
  const current = ++sequence
  const { api, workspaceId } = props
  const show = expanded.value
  loading.value = true
  error.value = ''
  if (!background) rows.value = []
  try {
    const [total, result] = await Promise.all([api.unreadNotices(workspaceId), show ? api.inbox(workspaceId, filter.value, page.value, size) : null])
    if (current !== sequence || document.hidden) return
    count.value = total
    if (result) {
      if (page.value && !result.items.length) { page.value = 0; return }
      rows.value = result.items
      more.value = result.hasMore
    }
  } catch (cause) {
    if (current !== sequence) return
    count.value = undefined
    rows.value = []
    more.value = false
    error.value = errorMessageOf(cause, '读取消息失败')
  } finally { if (current === sequence) loading.value = false }
}
/** 用户主动切换条件时从第一页开始。 */
function change(value: InboxFilter) { filter.value = value; page.value = 0 }
watch([page, filter], () => { if (expanded.value) void refresh() })
/** 打开时重查授权，避免展示后台的旧结果。 */
async function show() {
  expanded.value = true
  void refresh()
  await nextTick()
  dialog.value?.showModal()
}
/** 收起立即释放业务标题，未完成的写入仍可完成并更新数量。 */
function close() {
  expanded.value = false
  rows.value = []
  more.value = false
  if (!saving.value) { sequence++; loading.value = false }
}
/** 已读是单独操作，查看消息不会隐式确认使用、签收或审核。 */
async function mark(items: InboxNotice[]) {
  if (!items.length || saving.value || loading.value) return
  const current = ++sequence
  saving.value = true
  error.value = ''
  try {
    await props.api.readNotices(props.workspaceId, items.map(row => row.key))
    if (current !== sequence) return
    saving.value = false
    await refresh()
  } catch (cause) {
    if (current !== sequence) return
    saving.value = false
    rows.value = []
    count.value = undefined
    error.value = errorMessageOf(cause, '标记结果未确认，请刷新核对。')
  }
}
/** 跳转交给原业务页面重新读取，已读状态由本人主动标记。 */
function visit(row: InboxNotice) {
  if (props.busy || saving.value) return
  dialog.value?.close?.()
  emit('visit', { kind: row.kind, targetId: row.targetId, detailId: row.detailId })
}
/** 后台标签不保留已展开的旧标题，回到前台后重新读取。 */
function visibility() {
  if (!document.hidden) { void refresh(); return }
  rows.value = []
  count.value = undefined
  if (!saving.value) { sequence++; loading.value = false }
}
onMounted(() => {
  void refresh(true)
  timer = setInterval(() => { void refresh(true) }, refreshMs)
  document.addEventListener('visibilitychange', visibility)
})
onBeforeUnmount(() => {
  sequence++
  clearInterval(timer)
  document.removeEventListener('visibilitychange', visibility)
  dialog.value?.close?.()
})
</script>

<template>
  <button type="button" class="inbox-button quiet" aria-label="消息中心" aria-haspopup="dialog" :disabled="saving" :title="count == null ? '消息中心' : '未读 ' + count + ' 条'" @click="show">
    <UiIcon name="inbox" /><span class="caption">消息</span><span v-if="count" class="badge" :aria-label="count + ' 条未读'">{{ count > 99 ? '99+' : count }}</span>
  </button>
  <Teleport to="body">
  <dialog ref="dialog" aria-label="消息中心" @close="close">
    <template v-if="expanded">
    <header><div><h2>消息中心<span v-if="count != null"> · {{ count }} 条未读</span></h2><p>{{ name }} · {{ timezone }}</p></div>
      <button type="button" class="quiet" aria-label="关闭消息中心" autofocus @click="dialog?.close()"><UiIcon name="close" /></button>
    </header>
    <div class="controls">
      <button v-for="(label, key) in filters" :key="key" type="button" class="secondary" :aria-pressed="filter === key" :disabled="saving" @click="change(key)">{{ label }}</button>
      <button type="button" class="quiet reload" :disabled="saving || loading" @click="refresh()"><UiIcon name="refresh" />刷新消息</button>
    </div>
    <p class="hint">{{ filter === 'URGENT' ? '包含撤回、已到期和未来 48 小时内到期的事项。' : '标为已读只改变提醒状态，业务操作需打开详情完成。' }}</p>
    <div class="messages" :aria-busy="expanded && (loading || saving)">
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-else-if="loading && !rows.length" role="status">正在读取消息…</p>
      <p v-else-if="!rows.length" class="empty">{{ filter === 'UNREAD' ? '暂无未读消息' : filter === 'URGENT' ? '暂无紧急事项' : '暂无消息' }}</p>
      <article v-for="row in rows" :key="row.key">
        <button class="visit" type="button" :disabled="busy || saving" @click="visit(row)">
          <span class="meta"><strong>{{ actions[row.kind] }}</strong><span v-if="row.urgency !== 'NORMAL'" :class="row.urgency">{{ phases[row.urgency] }}</span></span>
          <span class="subject">{{ row.title }}</span>
          <small v-if="row.dueAt">{{ row.kind === 'VERSION_EXPIRY' ? '批准使用至' : '截止' }} {{ workspaceTime(row.dueAt, timezone) }}</small>
        </button>
        <span v-if="row.read" class="read">已读</span>
        <button v-else type="button" class="quiet mark" :disabled="loading || saving" :aria-label="'标为已读 ' + row.title" @click="mark([row])">标为已读</button>
      </article>
    </div>
    <footer><button type="button" class="quiet mark" :disabled="!unread.length || loading || saving" @click="mark(unread)">本页标为已读</button>
      <UiPager v-if="!loading && !saving && !error && (page || more)" v-model="page" :count="rows.length" :size="size" :has-more="more" />
    </footer>
    </template>
  </dialog>
  </Teleport>
</template>

<style scoped>
.inbox-button { position: relative; flex: none; }
.badge { color: white; background: #ae392a; border: 2px solid var(--paper); font-size: 11px; line-height: 16px; border-radius: 12px; min-width: 20px; padding-inline: 3px; }
dialog { width: min(540px, calc(100vw - 20px)); max-width: none; padding: 0; border: 0; border-radius: 16px; color: var(--ink); background: var(--paper); box-shadow: 0 18px 72px #11142f38; overflow-wrap: anywhere; }
dialog[open] { display: flex; flex-direction: column; max-height: min(82dvh,780px); }
dialog::backdrop { background: #151a314a; }
header, footer, .controls, .meta { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
header, footer { justify-content: space-between; padding: 16px 20px; }
header > div { flex: 1; min-width: 0; }
header h2 { margin: 0; font-size: 18px; font-weight: 650; }
header h2 span { font-size: 14px; color: var(--muted); font-weight: 400; }
p { margin: 0; font-size: 13px; color: var(--muted); }
.controls { padding: 0 20px; }
.controls button, .mark, .visit { font-size: 13px; }
.controls [aria-pressed=true] { color: var(--accent); background: var(--tint); border-color: var(--accent); }
.reload { margin-left: auto; }
.hint { padding: 12px 20px; }
.messages { min-height: 110px; overflow: auto; overscroll-behavior: contain; border-block: 1px solid var(--line); }
.empty, [role=alert] { text-align: center; padding: 34px 16px; }
[role=alert], .WITHDRAWN, .LATE { color: #a2372a; }
.SOON { color: #865005; }
article { display: grid; grid-template-columns: minmax(0,1fr) auto; align-items: center; gap: 6px; padding: 12px 20px; }
article + article { border-top: 1px solid var(--line); }
.visit { display: grid; text-align: left; align-content: start; justify-items: start; min-width: 0; padding: 6px 0; gap: 5px; border: 0; background: transparent; white-space: normal; color: inherit; overflow-wrap: anywhere; }
.visit:hover .subject, .mark, strong { color: var(--accent); }
.subject { font-size: 15px; font-weight: 550; }
small, .read { color: var(--muted); font-size: 12px; }
footer :deep(.pager) { padding-top: 0; }
@media (max-width: 660px) {
  .caption { display: none; }
  .badge { position: absolute; top: -3px; right: -4px; }
  header, footer, article { padding: 12px; }
  .controls, .hint { padding-inline: 12px; }
  .controls { gap: 5px; }
  .controls button, .mark { padding-inline: 7px; }
}
</style>
