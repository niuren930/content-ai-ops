<script setup lang="ts">
import { contentCatalogKey } from '../composables/useContentTypes'
import { inject, onBeforeUnmount, ref, watch } from 'vue'
import { ApiError } from '../api/client'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import { workspaceTime } from '../api/time'
import type { Workspace } from '../types/api'
import type { IndustryAction, IndustryModule, IndustryPreview } from '../types/industry'
import { requestKeyForSubmission } from './distribution'

/** 工作空间只可选择当前部署已安装的规则。 */
const props = defineProps<{
  /** 当前会话。 */
  api: PlatformApi
  /** 受影响的唯一空间。 */
  workspace: Workspace
}>()
/** 启停时同步刷新当前空间的类型目录。 */
const directory = inject(contentCatalogKey, null)
/** 宿主报告的四种状态。 */
const states = { ENABLED: '已启用', DISABLED: '未启用', MISSING: '未安装', INCOMPATIBLE: '依赖或版本异常' }
/** 预检与确认共用同一动作标签。 */
const actions = { ENABLE: '启用', DISABLE: '停用', CONFIGURE: '切换版本' }
/** 管理员有权查看的能力列表。 */
const modules = ref<IndustryModule[]>([])
/** 可修改的目标版本，按模块键区分。 */
const selection = ref<Record<string, number>>({})
/** 每次只保留一个待确认操作。 */
const preview = ref<IndustryPreview>()
/** 复用同一预检的请求键。 */
const request = requestKeyForSubmission()
/** 操作进行中冻结控件。 */
const busy = ref(false)
/** 错误和成功反馈独立。 */
const error = ref('')
/** 成功回执保留用户可核查的记录标识。 */
const notice = ref('')
/** 空间切换后丢弃迟到的响应。 */
let generation = 0
onBeforeUnmount(() => { generation++ })
/** 取消确认后清理键，重新预检才可继续。 */
function cancel() { preview.value = undefined; request.clear() }
/** 数据重新读取后不能使用旧的预检。 */
async function load() {
  const turn = ++generation
  cancel()
  error.value = ''
  modules.value = []
  busy.value = true
  try {
    const data = await props.api.industryModules(props.workspace.id)
    if (turn !== generation) return
    modules.value = data
    selection.value = Object.fromEntries(data.map(row => [row.key, row.behavior ?? row.behaviors[0]]))
  } catch (cause) { if (turn === generation) error.value = errorMessageOf(cause) }
  finally { if (turn === generation) busy.value = false }
}
watch([() => props.workspace.id, () => props.workspace.lockVersion, () => props.api], () => {
  notice.value = ''
  void load()
}, { immediate: true })
/** 预检不会直接更改业务状态，停用时只发送当前版本。 */
async function inspect(row: IndustryModule, action: IndustryAction) {
  if (busy.value) return
  const turn = ++generation
  cancel()
  error.value = notice.value = ''
  busy.value = true
  const behavior = action === 'DISABLE' ? row.behavior! : selection.value[row.key]
  try {
    const plan = await props.api.previewIndustry(props.workspace.id, row.key, { action, behavior, epoch: row.epoch })
    if (turn !== generation) return
    if (plan.key !== row.key || plan.action !== action || plan.behavior !== behavior || plan.epoch !== row.epoch) throw new Error('预检与所选规则不一致，请刷新后核对。')
    preview.value = plan
  } catch (cause) { if (turn === generation) error.value = errorMessageOf(cause) }
  finally { if (turn === generation) busy.value = false }
}
/** 明确确认后才应用变更。失效时提示刷新，网络中断允许同键重试。 */
async function apply() {
  const plan = preview.value
  if (!plan || busy.value || plan.blockers.length) return
  const turn = ++generation
  busy.value = true
  error.value = ''
  try {
    const result = await props.api.confirmIndustry(props.workspace.id, plan, request.forBody(plan))
    if (turn !== generation) return
    notice.value = actions[plan.action] + '成功 · 配置第 ' + result.epoch + ' 版 · 审计对象 ' + result.previewId
    await Promise.all([load(), directory?.reload()])
  } catch (cause) {
    if (turn !== generation) return
    if (cause instanceof ApiError && [400, 401, 403, 404, 409, 412, 428].includes(cause.status)) {
      cancel()
      if ([401, 403].includes(cause.status)) modules.value = []
    }
    error.value = errorMessageOf(cause)
  } finally { if (turn === generation) busy.value = false }
}
</script>

<template>
  <section class="panel modules" aria-label="行业能力设置" :aria-busy="busy">
    <div class="policy-heading"><h2>行业能力</h2><button class="secondary" :disabled="busy" @click="load">刷新配置</button></div>
    <p>规则在平台核验许可和文件状态后继续筛选资料。每次只改变本空间，原有成员权限不变。</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="!busy && !modules.length && !error" class="rule">当前部署未安装行业扩展。自定义字段和审核项可在「资料类型与审核」中配置。需要专业判断时，请由部署维护者装配对应模块。</p>
    <article v-for="row in modules" :key="row.key" class="rule">
      <div class="policy-heading"><h3>{{ row.name }}</h3><strong>{{ states[row.status] }}</strong></div>
      <p>{{ row.key }} · 代码 v{{ row.version }}<template v-if="row.behavior"> · 规则 v{{ row.behavior }} · 配置第 {{ row.epoch }} 版</template></p>
      <p v-if="row.changedAt">最近变更 {{ workspaceTime(row.changedAt, workspace.timezone) }} · {{ workspace.timezone }}</p>
      <p v-if="row.types.length">需求类型 · {{ row.types.join('、') }}</p>
      <p v-if="row.qualityRule">随模块启停行业表单和专业检查。送审、批准和入库均会检查，审核人需独立核对。切换版本只影响后续登记和修订。</p>
      <p v-if="row.fields.length">可读取字段 · {{ row.fields.join('、') }}</p>
      <p v-if="row.metrics?.length">行业指标 · {{ row.metrics.join('、') }}</p>
      <p v-if="row.tools?.length">只读查询 · {{ row.tools.join('、') }}</p>
      <p v-if="row.reports?.length">报告模板 · {{ row.reports.join('、') }}</p>
      <p v-if="row.dependencies.length">依赖模块 · {{ row.dependencies.join('、') }}</p>
      <p v-if="row.status === 'MISSING' || row.status === 'INCOMPATIBLE'" role="alert">请由部署维护者恢复原规则及依赖，历史批次仍可查看。</p>
      <div v-else class="actions">
        <label>默认规则<select v-model="selection[row.key]" :disabled="busy" @change="cancel"><option v-for="v in row.behaviors" :key="v" :value="v">版本 {{ v }}</option></select></label>
        <button class="secondary" v-if="row.status === 'DISABLED'" :disabled="busy" @click="inspect(row, 'ENABLE')">预检启用</button>
        <template v-else>
          <button v-if="row.behaviors.length > 1" class="secondary" :disabled="busy || row.behavior === selection[row.key]" @click="inspect(row, 'CONFIGURE')">预检切换版本</button>
          <button class="secondary" :disabled="busy" @click="inspect(row, 'DISABLE')">预检停用</button>
        </template>
      </div>
      <section v-if="preview && preview.key === row.key" class="impact" aria-label="变更影响">
        <h4>{{ actions[preview.action] }} · {{ row.name }} v{{ preview.behavior }}</h4>
        <p>涉及 {{ preview.requirements }} 项需求、{{ preview.orders }} 张在途制作单、{{ preview.releases }} 份开放或待开放清单。</p>
        <p v-if="preview.action === 'DISABLE'" class="warning">停用后行业资料暂停登记、送审、批准和入库，相关需求不能重算，相关制作单不能继续交付，清单暂停开放和领取。仍可撤回、取消和查看历史。</p>
        <p v-else>新建和修订需求时采用该版本，已有需求与已开放清单保留原绑定。</p>
        <p v-for="reason in preview.blockers" :key="reason" role="alert">{{ reason }}</p>
        <p>请在 {{ workspaceTime(preview.expiresAt, workspace.timezone) }}（{{ workspace.timezone }}）前确认。</p>
        <div class="actions"><button class="secondary" :disabled="busy" @click="cancel">取消</button>
          <button class="primary" :disabled="busy || !!preview.blockers.length" @click="apply">确认{{ actions[preview.action] }}</button>
        </div>
      </section>
    </article>
  </section>
</template>

<style scoped>
.modules { display: grid; gap: 16px; min-width: 0; overflow-wrap: anywhere; line-height: 1.65; }
.modules h2, h3, h4 { margin: 0; }
.modules p { font-size: 14px; }
.policy-heading strong { color: var(--accent); }
.actions { margin-top: 14px; flex-wrap: wrap; }
.actions select { width: auto; }
.impact { margin-top: 16px; background: var(--paper); border: 1px solid var(--line); padding: 14px; border-radius: 8px; }
[role=alert] { color: var(--danger); }
</style>
