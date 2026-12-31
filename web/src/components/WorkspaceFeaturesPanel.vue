<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import { features, preset, sameFeatures } from '../constants/workspaceModes'
import type { Workspace, WorkspaceFeature, WorkspaceMode } from '../types/api'
import WorkspaceModePicker from './WorkspaceModePicker.vue'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 已鉴权的当前会话。 */
  api: PlatformApi
  /** 进入设置时的空间快照。 */
  workspace: Workspace
}>()
const emit = defineEmits<{ changed: [workspace: Workspace] }>()
/** 成功写入后才更新基准版本，失败保留全部修改。 */
const original = ref(props.workspace)
const mode = ref<WorkspaceMode>(props.workspace.mode ?? 'ENTERPRISE')
const enabled = ref<WorkspaceFeature[]>([...(props.workspace.enabledFeatures ?? preset(mode.value))])
/** 提交期间冻结整份草稿。 */
const saving = ref(false)
/** 仅在最后一次保存成功且未继续编辑时展示回执。 */
const saved = ref(false)
/** 当前空间最近一次保存的失败信息。 */
const error = ref('')
/** 退出空间后不处理延迟回执。 */
let live = true
onBeforeUnmount(() => { live = false })

/** 依赖计划的功能开启时要求先明确关闭它们，避免级联停用。 */
const needsPlan = computed(() => enabled.value.includes('WORK_ORDERS') || enabled.value.includes('DISTRIBUTION'))
/** 手动调整后允许一键恢复当前预设。 */
const custom = computed(() => !sameFeatures(enabled.value, preset(mode.value)))
/** 保存前提示将受影响的模块。 */
const removed = computed(() => features.filter(row => original.value.enabledFeatures?.includes(row.key) && !enabled.value.includes(row.key)))
/** 对比已保存版本，禁止重复提交。 */
const dirty = computed(() => original.value.mode !== mode.value || !sameFeatures(enabled.value, original.value.enabledFeatures ?? []))

/** 切换预设只影响草稿，点击同一预设不会意外覆盖自定义配置。 */
function choose(value: WorkspaceMode) {
  mode.value = value
  enabled.value = preset(value)
  saved.value = false
}

/** 开启制作或分发时补齐计划依赖。 */
function toggle(key: WorkspaceFeature) {
  if (saving.value || (key === 'PLANNING' && needsPlan.value)) return
  saved.value = false
  if (enabled.value.includes(key)) enabled.value = enabled.value.filter(item => item !== key)
  else {
    if ((key === 'WORK_ORDERS' || key === 'DISTRIBUTION') && !enabled.value.includes('PLANNING')) enabled.value.push('PLANNING')
    enabled.value.push(key)
  }
}

/** 按版本提交完整组合。切换空间时丢弃旧回执，禁止自动覆盖并发修改。 */
async function save() {
  if (!dirty.value || saving.value || original.value.lockVersion == null) return
  saving.value = true
  error.value = ''
  try {
    const result = await props.api.updateWorkspaceFeatures(props.workspace.id, {
      mode: mode.value, enabledFeatures: features.filter(row => enabled.value.includes(row.key)).map(row => row.key),
      lockVersion: original.value.lockVersion,
    })
    if (!live) return
    if (result.id !== props.workspace.id || !result.mode || !result.enabledFeatures || result.lockVersion == null) {
      throw new Error('空间配置返回异常，请刷新工作空间。')
    }
    original.value = result
    mode.value = result.mode
    enabled.value = [...result.enabledFeatures]
    saved.value = true
    emit('changed', result)
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause)
  } finally {
    if (live) saving.value = false
  }
}
</script>

<template>
  <form class="features-form" @submit.prevent="save">
    <WorkspaceModePicker :model-value="mode" :disabled="saving" @update:model-value="choose" />
    <section>
      <div class="policy-heading">
        <h2>可选功能 <small>{{ enabled.length }} / {{ features.length }}{{ custom ? ' · 已自定义' : '' }}</small></h2>
        <button type="button" class="quiet" :disabled="saving || !custom" @click="choose(mode)">恢复当前预设</button>
      </div>
      <p class="muted">内容资产、上传、成员管理和审计始终按角色授权。启用模块不会额外授予角色。</p>
      <div class="feature-list">
        <label v-for="row in features" :key="row.key">
          <UiIcon :name="row.icon" />
          <span><strong>{{ row.name }}</strong><small>{{ row.hint }}</small>
            <small v-if="row.key === 'PLANNING' && needsPlan">制作与审核、发布与领取依赖计划。</small>
          </span>
          <input type="checkbox" role="switch" :aria-label="row.name" :checked="enabled.includes(row.key)"
            :disabled="saving || (row.key === 'PLANNING' && needsPlan)" @change="toggle(row.key)" />
        </label>
      </div>
    </section>
    <p v-if="removed.length" class="rule impact" role="status">将对全体成员停用{{ removed.map(row => row.name).join('、') }}。已有记录保留，重新开启后可继续处理。</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="original.lockVersion == null" role="alert">缺少当前配置版本，请刷新工作空间。</p>
    <div class="actions">
      <button class="primary" :disabled="!dirty || saving || original.lockVersion == null">{{ saving ? '保存中…' : '保存空间设置' }}</button>
      <span class="muted" role="status">{{ dirty ? '尚未保存，当前配置仍然有效' : saved ? '已保存空间设置' : '设置对当前空间的所有成员生效' }}</span>
    </div>
  </form>
</template>

<style scoped>
.features-form { max-width: 960px; display: grid; }
.feature-list { margin-top: 12px; }
.feature-list label { padding: 14px 0; display: flex; align-items: center; gap: 14px; border-top: 1px solid var(--line); cursor: pointer; }
.feature-list label > span { flex: 1; }
.feature-list .ui-icon { color: var(--muted); }
.feature-list strong { color: var(--ink); font-size: 14px; }
.features-form small { color: var(--muted); font-weight: 400; font-size: 13px; }
.feature-list small { display: block; margin-top: 2px; }
.feature-list input[role=switch] { appearance: none; flex: none; width: 38px; height: 22px; padding: 3px; border: 0; border-radius: 20px; background: #9a9fad; cursor: pointer; }
.feature-list input::before { content: ''; display: block; width: 16px; height: 16px; border-radius: 50%; background: white; }
.feature-list input:checked { background: var(--accent); }
.feature-list input:checked::before { transform: translateX(16px); }
.features-form .impact { color: #874812; background: #fff7e9; }
.features-form [role=alert] { color: #a03526; }
</style>
