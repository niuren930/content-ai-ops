<script setup lang="ts">
import { workspaceTime } from '../api/time'
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf } from '../api/feedback'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { FileLifecycleStatus, FileLifecycleView, WorkspacePermission } from '../types/api'
const props = defineProps<{
  /** 保留期使用空间时区，避免误判物理清理时间。 */
  timezone?: string
  api: PlatformApi; workspaceId: string; permissions: WorkspacePermission[] }>()
const emit = defineEmits<{ (event: 'changed'): void }>()
const rows = ref<FileLifecycleView[]>([])
const selected = ref<FileLifecycleView | null>(null)
const status = ref<FileLifecycleStatus | ''>('')
const page = ref(0)
const hasMore = ref(false)
const loading = ref(false)
const busy = ref(false)
const message = ref('')
/** 成功结果独立播报，不能将保存冲突展示为成功。 */
const notice = ref('')
const reason = ref('')
const confirmation = ref('')
const checkingPurge = ref(false)
const labels: Record<FileLifecycleStatus, string> = { ACTIVE: '可用', ARCHIVED: '已归档', DELETED: '已物理清理' }
const references: Record<string, string> = {
  ASSET_VERSION: '不可变资产版本引用', DELIVERABLE: '制作稿件引用', RELEASE: '发放清单引用', FEEDBACK: '反馈引用',
  ASSET_LINK: '资产附件关联', UPLOAD_JOB: '上传历史引用', IMPORT_ROW: '导入行引用', CLAIM_ACCESS: '领取访问记录',
  AUDIT: '审计引用', PROCESSING_TASK: '文件处理任务', OUTBOX: '事件历史引用',
  PHYSICAL_DELETION_DISABLED: '空间尚未开放物理清理', RETENTION_PERIOD: '最少保留期尚未届满',
}
let live = true
let requestSequence = 0
let detailSequence = 0
onBeforeUnmount(() => { live = false; requestSequence += 1; detailSequence += 1 })
onMounted(() => { void load() })
const administrator = computed(() => props.permissions.includes('WORKSPACE_MANAGE_MEMBERS') && props.permissions.includes('FILE_WRITE'))
/** 页面当前权限与最新对象范围必须同时允许写入，旧详情不能恢复已撤销的按钮。 */
const canManageSelected = computed(() => props.permissions.includes('FILE_WRITE') && selected.value?.canManage === true)
watch(() => props.permissions, () => { if (!props.permissions.includes('FILE_WRITE')) resetDetail() })
/** 列表刷新、筛选和翻页都结束旧详情核对，并清除旧的二次确认内容。 */
function resetDetail() {
  detailSequence += 1
  selected.value = null
  reason.value = ''
  confirmation.value = ''
  checkingPurge.value = false
}
/** 每次列表请求只更新当前页，旧空间或旧筛选响应不能覆盖新列表。 */
async function load() {
  if (busy.value) return
  resetDetail()
  const requestId = ++requestSequence
  loading.value = true
  message.value = ''; notice.value = ''
  try {
    const result = await props.api.listFiles(props.workspaceId, status.value, page.value, 20)
    if (!live || requestId !== requestSequence) return
    rows.value = result.items
    hasMore.value = result.hasMore
  } catch (error) { if (live && requestId === requestSequence) message.value = errorMessageOf(error, '文件列表加载失败') }
  finally { if (live && requestId === requestSequence) loading.value = false }
}
/** 切换筛选条件时从第一页查询，结束旧详情核对。 */
function filter() { if (busy.value) return; page.value = 0; void load() }
/** 分页不触发任何写入。 */
function movePage(delta: number) { if (busy.value || loading.value) return; page.value += delta; void load() }
/** 首次核对始终读取最新权限、文件版本和保护原因。 */
async function inspect(file: FileLifecycleView) {
  if (busy.value || loading.value) return
  const requestId = ++detailSequence
  selected.value = null
  checkingPurge.value = false
  confirmation.value = ''
  reason.value = ''
  message.value = ''; notice.value = ''
  try {
    const latest = await props.api.fileLifecycle(props.workspaceId, file.fileId)
    if (live && requestId === detailSequence) selected.value = latest
  } catch (error) { if (live && requestId === detailSequence) message.value = errorMessageOf(error, '文件检查失败') }
}
/** 生命周期修改绑定已核对的对象和版本；失败保留详情和原因以便刷新。 */
async function change(action: 'archive' | 'restore' | 'purge') {
  const file = selected.value
  if (!file || busy.value || loading.value || !canManageSelected.value || !reason.value.trim()) return
  if (action === 'purge' && (!administrator.value || !file.canPurge || confirmation.value !== `DELETE ${file.fileId}`)) return
  busy.value = true
  requestSequence += 1
  detailSequence += 1
  message.value = ''; notice.value = ''
  try {
    const updated = action === 'purge'
      ? await props.api.purgeFile(props.workspaceId, file.fileId, { lockVersion: file.lockVersion, sha256: file.sha256, confirmation: confirmation.value, reason: reason.value.trim() })
      : action === 'archive'
        ? await props.api.archiveFile(props.workspaceId, file.fileId, file.lockVersion, reason.value.trim())
        : await props.api.restoreFile(props.workspaceId, file.fileId, file.lockVersion, reason.value.trim())
    if (!live) return
    selected.value = updated
    rows.value = rows.value.map(row => row.fileId === updated.fileId ? updated : row).filter(row => !status.value || row.lifecycleStatus === status.value)
    checkingPurge.value = false
    confirmation.value = ''
    notice.value = action === 'archive' ? '文件已业务归档，字节和历史引用保留。' : action === 'restore' ? '文件已恢复，安全扫描与许可限制继续生效。' : '文件字节已物理清理，历史元数据保留。'
    emit('changed')
  } catch (error) { if (live) message.value = errorMessageOf(error, '文件操作失败，原状态保留') }
  finally { if (live) { busy.value = false; loading.value = false } }
}
/** 将稳定保护代码显示为中文，不暴露其他成员的具体对象。 */
function blockers(values: string[]) { return values.map(value => references[value] ?? value).join('、') || '无' }
</script>
<template>
  <section class="panel table-panel" tabindex="0" role="region" aria-label="文件生命周期，可横向滚动">
    <h2>文件归档与保留</h2>
    <p class="muted">默认删除仅做业务归档。冻结版本、稿件、清单和反馈引用受到保护；归档文件继续占用存储配额。物理清理仅针对没有任何历史引用的遗留文件。</p>
    <div class="inline-form">
      <label>文件生命周期<select v-model="status" :disabled="busy" @change="filter"><option value="">全部</option><option v-for="(label, value) in labels" :key="value" :value="value">{{ label }}</option></select></label>
      <button type="button" class="secondary" :disabled="busy || loading" @click="load()">刷新文件状态</button>
    </div>
    <RequestFeedback :error="message" :notice="notice" :pending="busy || loading" reload-label="重新读取当前状态" @reload="load()" />
    <p v-if="loading" role="status">正在加载文件状态…</p>
    <table><thead><tr><th>文件名</th><th>生命周期</th><th>安全状态</th><th>最早可清理时间</th><th>操作</th></tr></thead>
      <tbody><tr v-for="file in rows" :key="file.fileId"><td>{{ file.originalName }}</td><td>{{ labels[file.lifecycleStatus] }}</td><td>{{ file.securityStatus }}</td><td>{{ workspaceTime(file.retainedUntil, timezone) }} · {{ timezone ?? 'UTC' }}</td><td><button type="button" class="secondary" :disabled="busy || loading" @click="inspect(file)">检查文件</button></td></tr>
        <tr v-if="!loading && !message && !rows.length"><td colspan="5">当前范围没有文件</td></tr></tbody></table>
    <div class="inline-form"><button class="secondary" type="button" :disabled="busy || loading || page === 0" @click="movePage(-1)">上一页</button><span>第 {{ page + 1 }} 页</span><button class="secondary" type="button" :disabled="busy || loading || !hasMore" @click="movePage(1)">下一页</button></div>
    <form v-if="selected" class="form-stack" @submit.prevent>
      <h3>{{ selected.originalName }} · {{ labels[selected.lifecycleStatus] }}</h3>
      <p class="mono">文件 {{ selected.fileId }}；SHA-256 {{ selected.sha256 }}</p>
      <p>归档保护：{{ blockers(selected.archiveBlockers) }}。物理清理保护：{{ blockers(selected.deletionBlockers) }}。</p>
      <label v-if="canManageSelected && selected.lifecycleStatus !== 'DELETED'">操作原因<input v-model="reason" aria-label="文件操作原因" maxlength="1000" required :disabled="busy" /></label>
      <div class="inline-form">
        <button v-if="canManageSelected && selected.lifecycleStatus === 'ACTIVE'" type="button" class="secondary" :disabled="busy || loading || !reason.trim() || selected.archiveBlockers.length > 0" @click="change('archive')">业务归档</button>
        <button v-if="canManageSelected && selected.lifecycleStatus === 'ARCHIVED'" type="button" class="primary" :disabled="busy || loading || !reason.trim()" @click="change('restore')">恢复文件</button>
        <button v-if="canManageSelected && administrator && selected.lifecycleStatus !== 'DELETED'" type="button" class="secondary" :disabled="busy" @click="checkingPurge = true">检查物理删除</button>
      </div>
      <template v-if="checkingPurge">
        <p>物理清理不可恢复。请核对完整文件标识、摘要和保护原因，再输入 DELETE 加空格及文件标识。</p>
        <label>二次确认<input v-model="confirmation" aria-label="物理删除二次确认" autocomplete="off" :disabled="busy || loading || !selected.canPurge" :placeholder="`DELETE ${selected.fileId}`" /></label>
        <button type="button" class="secondary" :disabled="busy || loading || !selected.canPurge || !reason.trim() || confirmation !== `DELETE ${selected.fileId}`" @click="change('purge')">确认物理删除</button>
      </template>
    </form>
  </section>
</template>
