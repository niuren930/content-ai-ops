<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import { ApiError } from '../api/client'
import { errorMessageOf } from '../api/feedback'
import { localInWorkspace, utcFromWorkspace, workspaceTime } from '../api/time'
import { saveBlob } from '../api/download'
import type { PageResult } from '../types/api'
import type { ReportEntry, ReportFeedback, ReportFormat, ReportJob, ReportOption, ReportParameters, ReportShare, ReportView } from '../types/reports'
import { requestKeyForSubmission } from './distribution'
import ReportDocument from './ReportDocument.vue'
import ReportSetup from './ReportSetup.vue'
import UiPager from './UiPager.vue'

/** 工作台在身份、权限和空间变化时销毁整个页面。 */
const props = defineProps<{
  /** 共用当前登录态。 */
  api: PlatformApi
  /** 所属空间。 */
  workspaceId: string
  /** 观察时间及分享截止的展示时区。 */
  timezone: string
  /** 仅用于入口可见性。 */
  canExport: boolean
  /** 来自问答的初始条件。 */
  initial?: ReportParameters
}>()
/** 来源页面独立鉴权。 */
const emit = defineEmits<{ openOrder: [id: string], visit: [target: { page: 'planning' | 'distribution', id: string }] }>()
/** 固定当前组件生命周期的访问范围。 */
const api = props.api.reports(props.workspaceId)
/** 同一未完成提交沿用原命令键。 */
const key = requestKeyForSubmission()
/** 报告中心三个入口。 */
const tabs = { create: '新建报告', mine: '我的报告', inbox: '收到的分享' }
/** 站内作业阶段。 */
const states = { QUEUED: '已排队', RUNNING: '处理中', SUCCEEDED: '已完成', FAILED: '处理失败' }
/** 收件人意见独立于业务内容反馈。 */
const labels = { HELPFUL: '有帮助', CHECK_SCOPE: '范围有误', CHECK_DATA: '请核对数据', RESOLVED: '已处理' }
/** 服务端输出格式。 */
const formats: ReportFormat[] = ['HTML', 'MARKDOWN', 'CSV']
/** 当前目录。 */
const tab = ref<keyof typeof tabs>('create')
/** 授权能力。 */
const options = ref<ReportOption[]>()
/** 新建或重跑的初始参数。 */
const initial = ref(props.initial)
/** 仅在明确重跑时设置。 */
const regenerate = ref<string>()
/** 目录中正在查看历史的报告。 */
const history = ref<string>()
/** 目录或版本分页。 */
const directory = ref<PageResult<ReportEntry>>()
/** 收到或发出的授权页。 */
const shares = ref<PageResult<ReportShare>>()
/** 当前收件人的只读授权。 */
const received = ref<ReportShare>()
/** 本次获准的预览或版本。 */
const view = ref<ReportView>()
/** 生成或导出进度。 */
const job = ref<ReportJob>()
/** 请求期间只允许一项操作。 */
const busy = ref(false)
/** 仅在当前页面展示失败原因。 */
const error = ref('')
/** 站内收件人。 */
const username = ref('')
/** 默认给收件人一天时间，允许修改。 */
const expires = ref(localInWorkspace(new Date(Date.now() + 86400000).toISOString(), props.timezone).slice(0, 16))
/** 只对成功的本人版本开放导出。 */
const owned = computed(() => view.value?.generatedAt && !received.value)
/** 已停用模板保留原版阅读和撤销入口，隐藏新任务与新分享入口。 */
const templateActive = computed(() => !view.value?.document.exports || options.value?.some(item => item.key === view.value?.document.parameters.template))
/** 离开页面后禁止迟到的下载或后续请求。 */
let active = true
onBeforeUnmount(() => { active = false })
/** 鉴权失败时清理旧的内容。 */
async function run(action: () => Promise<void>) {
  if (busy.value || !active) return
  busy.value = true
  error.value = ''
  try { await action() }
  catch (cause) {
    if (cause instanceof ApiError && [401, 403, 404].includes(cause.status)) {
      view.value = undefined
      shares.value = received.value = undefined
    }
    error.value = errorMessageOf(cause)
  } finally { busy.value = false }
}
/** 进入其他入口时丢弃上个版本及收件人。 */
function clear() {
  view.value = job.value = directory.value = shares.value = received.value = undefined
  username.value = ''
  key.clear()
}
/** 目录按报告去重，历史按版本展示。 */
function browse(next: keyof typeof tabs, page = 0, report?: string) {
  return run(async () => {
    clear()
    tab.value = next
    history.value = report
    regenerate.value = undefined
    initial.value = undefined
    if (!options.value) options.value = await api.templates()
    if (next === 'mine') directory.value = await api.directory(page, report)
    if (next === 'inbox') shares.value = await api.shares(page)
  })
}
onMounted(() => run(async () => { options.value = await api.templates() }))
/** 只有显式预览才获取冻结数据。 */
function preview(params: ReportParameters) {
  return run(async () => {
    initial.value = params
    view.value = await api.preview(params, regenerate.value)
  })
}
/** 查看指定版本，同时加载可撤销的分享。 */
async function openVersion(id: string) {
  clear()
  tab.value = 'mine'
  view.value = await api.version(id)
  if (active) shares.value = await api.shares(0, id)
}
/** 返回设置始终需要重新预览。 */
function edit() {
  if (view.value?.generatedAt) regenerate.value = view.value.reportId
  initial.value = view.value?.document.parameters
  clear()
  tab.value = 'create'
}
/** 收件人只读取定向授权，不能改用版本接口。 */
function openShare(row: ReportShare) {
  return run(async () => {
    clear()
    view.value = await api.shared(row.id)
    received.value = row
  })
}
/** 至多自动等待三十秒，可主动刷新；同一作业绝不二次提交。 */
async function track(current: ReportJob) {
  job.value = current
  for (let count = 0; active && count < 30 && ['QUEUED', 'RUNNING'].includes(job.value.status); count++) {
    await new Promise(resolve => setTimeout(resolve, 1000))
    if (!active) return
    job.value = await api.job(current.id)
  }
  if (active && job.value.status === 'SUCCEEDED' && current.kind === 'GENERATE') await openVersion(current.versionId)
}
/** 用户确认只提交预览令牌。 */
function confirm(view: ReportView) {
  return run(async () => {
    const result = await api.confirm(view.versionId, key.forBody({ token: view.versionId }), regenerate.value)
    clear()
    tab.value = 'mine'
    await track(result)
  })
}
/** 恢复之前中断的进度，失败重试需另行点击。 */
function progress(id: string, retry = false) {
  return run(async () => {
    directory.value = undefined
    await track(await (retry ? api.retry(id) : api.job(id)))
  })
}
/** 为指定版本生成一种格式的独立文件。 */
function prepareFile(id: string, format: ReportFormat) {
  return run(async () => {
    const result = await api.export(id, format, key.forBody({ id, format }))
    key.clear()
    await track(result)
  })
}
/** 下载时由服务端重新检查范围。 */
function download(item: ReportJob) {
  return run(async () => {
    const data = await api.download(item.id)
    if (active) saveBlob(data, 'report-' + item.versionId + '.' + (item.kind === 'MARKDOWN' ? 'md' : item.kind.toLowerCase()))
  })
}
/** 刷新发出的授权页。 */
async function loadShares(id: string, page = 0) { shares.value = await api.shares(page, id) }
/** 只发送到站内指定账号。 */
function send(id: string) {
  return run(async () => {
    const until = utcFromWorkspace(expires.value, props.timezone)
    if (!until || Date.parse(until) <= Date.now()) throw new Error('请选择未来的截止时间。')
    await api.send(id, username.value, until, key.forBody({ id, username: username.value, until }))
    key.clear()
    username.value = ''
    if (active) await loadShares(id)
  })
}
/** 撤销与问题处理仅针对指定授权。 */
function update(row: ReportShare, feedback?: ReportFeedback) {
  return run(async () => {
    if (feedback) {
      const changed = await api.feedback(row.id, feedback)
      if (received.value) { received.value = changed; return }
    } else await api.revoke(row.id)
    if (active) await loadShares(row.versionId, shares.value?.page)
  })
}
</script>

<template>
  <section class="page-section center" :aria-busy="busy">
    <div class="page-heading"><div><h1>报告中心</h1><p class="muted">按观察时刻保留数字和依据，重新生成会保留历史版本。</p></div></div>
    <nav class="subnav-tabs" aria-label="报告中心">
      <button v-for="(label, name) in tabs" :key="name" :class="{active: tab === name}" :aria-pressed="tab === name" :disabled="busy" @click="browse(name)">{{ label }}</button>
    </nav>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="busy && !job" role="status">正在读取报告信息…</p>
    <ReportSetup v-if="tab === 'create' && options && !view" :api="props.api" :workspace-id="workspaceId" :options="options" :initial="initial" :regenerate="!!regenerate" :busy="busy" @preview="preview" />
    <section v-if="directory" class="panel" aria-label="报告目录">
      <div class="line"><h2>{{ history ? '版本历史' : '我的报告' }}</h2><button class="quiet" :disabled="busy" @click="browse('mine', history ? 0 : directory.page)">{{ history ? '返回目录' : '刷新目录' }}</button></div>
      <p v-if="!directory.items.length">尚无已确认的报告。</p>
      <div v-for="row in directory.items" :key="row.versionId" class="line record">
        <div><strong>{{ options?.find(o => o.key === row.template)?.title ?? row.template }} · 第 {{ row.versionNo }} 版</strong>
          <small>{{ states[row.status] }} · {{ workspaceTime(row.createdAt, timezone) }} · {{ row.reportId.slice(0, 8) }}</small></div>
        <div class="actions"><button class="secondary" v-if="!history" :disabled="busy" @click="browse('mine', 0, row.reportId)">版本历史</button>
          <button v-if="row.status === 'SUCCEEDED'" class="primary" :disabled="busy" @click="run(() => openVersion(row.versionId))">打开版本</button>
          <button v-else class="primary" :disabled="busy" @click="progress(row.jobId)">查看进度</button></div>
      </div>
      <UiPager v-if="directory.page || directory.hasMore" :model-value="directory.page" :count="directory.items.length" :size="directory.size" :has-more="directory.hasMore" @update:model-value="browse('mine', $event, history)" />
    </section>
    <div v-if="job" class="panel line" role="status">
      <strong>{{ job.kind === 'GENERATE' ? '生成报告' : '导出 ' + job.kind }} · {{ states[job.status] }}</strong>
      <template v-if="job.status === 'FAILED'"><span>请核对当前权限后按原版本重试。</span><button class="secondary" :disabled="busy" @click="progress(job.id, true)">重试作业</button></template>
      <button class="primary" v-else-if="job.status === 'SUCCEEDED' && job.kind !== 'GENERATE'" :disabled="busy" @click="download(job)">下载 {{ job.kind }}</button>
      <button class="quiet" v-else-if="!busy" @click="progress(job.id)">刷新进度</button>
    </div>
    <template v-if="view">
      <div v-if="view.expiresAt" class="panel line">
        <span>请在 {{ workspaceTime(view.expiresAt, timezone) }} 前确认。确认后将按本次预览生成。</span>
        <div class="actions"><button class="secondary" :disabled="busy" @click="edit">修改条件</button>
          <button class="primary" :disabled="busy" @click="confirm(view)">{{ regenerate ? '确认生成新版' : '确认生成报告' }}</button></div>
      </div>
      <div v-if="owned" class="actions">
        <button class="secondary" :disabled="busy" @click="browse('mine', 0, view.reportId)">版本历史</button>
        <button v-if="templateActive" class="secondary" :disabled="busy" @click="edit">重新生成</button>
        <span v-else>当前模板不可用，仅可查阅原版或撤销分享。</span>
        <template v-if="canExport && templateActive"><button v-for="kind in (view.document.exports ?? formats)" :key="kind" class="secondary" :disabled="busy" @click="prepareFile(view.versionId, kind)">导出 {{ kind }}</button></template>
      </div>
      <ReportDocument :key="view.versionId" :view="view" :timezone="timezone" @open-order="emit('openOrder', $event)" @visit="emit('visit', $event)" />
      <section v-if="received" class="panel actions" aria-label="报告反馈">
        <strong>{{ received.feedback ? labels[received.feedback] : '这份报告对你有用吗？' }}</strong>
        <button v-for="flag in (['HELPFUL', 'CHECK_SCOPE', 'CHECK_DATA'] as const)" :key="flag" class="secondary" :disabled="busy || received.feedback === flag" @click="update(received, flag)">{{ labels[flag] }}</button>
      </section>
      <form v-if="owned && canExport && templateActive" class="panel" @submit.prevent="send(view.versionId)">
        <h2>分享此版本</h2><p>仅指定的空间成员可在报告中心查看。双方都须保留相应权限。撤销分享无法收回已导出的文件。</p>
        <div class="actions"><label>收件人账号<input v-model.trim="username" required maxlength="128" autocomplete="off" /></label>
          <label>截止时间（{{ timezone }}）<input type="datetime-local" v-model="expires" required /></label>
          <button class="primary" :disabled="busy || !username">确认分享</button></div>
      </form>
    </template>
    <section v-if="shares && (tab === 'inbox' || shares.items.length || shares.page)" class="panel" aria-label="分享记录">
      <h2>{{ owned ? '已发出的分享' : '收到的分享' }}</h2>
      <p v-if="!shares.items.length">暂无有效分享。</p>
      <div v-for="row in shares.items" :key="row.id" class="line record">
        <div><strong>{{ owned ? row.recipient : '报告版本 ' + row.versionId.slice(0, 8) }}{{ row.feedback ? ' · ' + labels[row.feedback] : '' }}</strong>
          <small>{{ row.revokedAt ? '已撤销' : '截止 ' + workspaceTime(row.expiresAt, timezone) }}</small></div>
        <button v-if="!owned" class="secondary" :disabled="busy" @click="openShare(row)">查看分享</button>
        <div class="actions" v-else-if="!row.revokedAt">
          <button v-if="row.feedback === 'CHECK_SCOPE' || row.feedback === 'CHECK_DATA'" class="secondary" :disabled="busy" @click="update(row, 'RESOLVED')">标记已处理</button>
          <button class="quiet" :disabled="busy" @click="update(row)">撤销分享</button>
        </div>
      </div>
      <UiPager v-if="shares.page || shares.hasMore" :model-value="shares.page" :count="shares.items.length" :size="shares.size" :has-more="shares.hasMore" @update:model-value="page => view ? run(() => loadShares(view!.versionId, page)) : browse('inbox', page)" />
    </section>
  </section>
</template>

<style scoped>
.center { min-width: 0; overflow-wrap: anywhere; }
.center > .panel, .center > .actions { margin-top: 16px; }
.center h2 { font-size: 18px; margin: 0; }
.actions, .line { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.line { justify-content: space-between; }
.record { margin-top: 14px; padding-top: 14px; border-top: 1px solid var(--line); }
.record small { display: block; color: var(--muted); margin-top: 6px; }
form .actions { align-items: end; }
form label { flex: 1 1 220px; min-width: 0; }
input { width: 100%; min-width: 0; max-width: 100%; }
[role=alert] { color: var(--danger); }
.subnav-tabs { flex-wrap: wrap; }
</style>
