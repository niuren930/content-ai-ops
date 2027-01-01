<script setup lang="ts">
import { saveBlob } from '../api/download'
import { computed, ref, watch } from 'vue'
import { features, preset, requiresPlanning, toggleFeature } from '../constants/workspaceModes'
import type { TemplateRole, WorkspaceFeature, WorkspaceMode, WorkspaceOptions, WorkspaceTemplate } from '../types/api'
import WorkspaceModePicker from './WorkspaceModePicker.vue'
import WorkspaceTimezone from './WorkspaceTimezone.vue'
import { browserTimezone } from '../api/time'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 目录来自当前服务，离线时保留通用模式。 */
  templates: WorkspaceTemplate[]
  /** 仅按当前账号读取本机保存的组合。 */
  userId?: string
  /** 创建中不可修改。 */
  busy: boolean
}>()
const emit = defineEmits<{ create: [name: string, options: WorkspaceOptions] }>()

/** 只保留配置，不复制空间名称、成员、个人授权和示例选项。 */
interface Recipe {
  /** 由用户指定的本机名称。 */
  label: string
  /** 空串代表从空白空间配置。 */
  code: string
  /** 作为后续设置的模式起点。 */
  mode: WorkspaceMode
  /** 模块组合。 */
  enabled: WorkspaceFeature[]
  /** 当前行业允许的角色原型子集。 */
  roles: TemplateRole['preset'][]
}

/** 跨设备导入只接受本版本的功能组合，不导入授权、示例或成员。 */
const recipeFormat = 'content-ai-ops.workspace.v1'
/** 组合只包含短名称和枚举，限制浏览器读取的本地文件大小。 */
const maxRecipeBytes = 16 * 1024
/** 预览中的组合不会覆盖本机记录，用户确认后才作用于新建表单。 */
const previewRecipe = ref<Recipe>()
/** 旧文件读取完成时不得替换用户新选择的组合。 */
let importSequence = 0
/** 自定义组合从用户任务开始，不替用户分配任何身份。 */
const workflows: { name: string, features: WorkspaceFeature[] }[] = [
  { name: '整理和共享文件', features: [] },
  { name: '安排制作与审核', features: ['PLANNING', 'WORK_ORDERS'] },
  { name: '定向发放和跟进', features: ['PLANNING', 'DISTRIBUTION', 'FEEDBACK'] },
  { name: '完整内容协作', features: preset('TEAM') },
]

/** 空间名称在切换方案时保留。 */
const name = ref('')
/** 时区不随行业模板复制，切换账号时重新取本机默认值。 */
const timezone = ref(browserTimezone())
/** 未选行业时默认沿用原有协作模式选择器。 */
const scene = ref('')
/** 从空白组合开始时无需先选模式。 */
const blank = ref(false)
/** 当前使用的服务端模板，未找到时禁止按该代码创建。 */
const template = computed(() => props.templates.find(item => item.code === scene.value))
/** 通用团队沿用原来的三档预设，行业按团队协作起步。 */
const mode = ref<WorkspaceMode>('TEAM')
/** 用户调整的功能和预设角色，均与模板目录隔离。 */
const enabled = ref<WorkspaceFeature[]>(preset('TEAM'))
/** 选择中的角色原型，以服务端目录为准。 */
const selected = ref<TemplateRole['preset'][]>([])
/** 按统一的模块顺序展示启用项。 */
const preview = computed(() => features.filter(item => enabled.value.includes(item.key)).map(item => item.name))
/** 预览与提交共用角色子集。 */
const roles = computed(() => template.value?.roles.filter(item => selected.value.includes(item.preset)) ?? [])
/** 两个敏感选项必须分别确认，每次换场景重新选择。 */
const producer = ref(false)
/** 示例草稿只在主动选择时生成。 */
const samples = ref(false)
watch(producer, value => { if (!value) samples.value = false })

/** 返回通用模式或独立复制一份场景配置。 */
function choose(item?: WorkspaceTemplate, custom = false) {
  importSequence++
  previewRecipe.value = undefined
  label.value = ''
  scene.value = item?.code ?? ''
  blank.value = custom
  mode.value = custom ? 'SIMPLE' : 'TEAM'
  enabled.value = item ? [...item.features] : preset(mode.value)
  selected.value = item?.roles.map(role => role.preset) ?? []
  samples.value = producer.value = false
  notice.value = ''
}

/** 校验本机记录，服务下架的模板和角色不能从缓存恢复。 */
function available(item: Recipe) {
  const base = props.templates.find(row => row.code === item?.code)
  return item && typeof item.label === 'string' && item.label.trim() && item.label.length <= 40
    && typeof item.code === 'string' && typeof item.mode === 'string' && ['SIMPLE', 'TEAM', 'ENTERPRISE'].includes(item.mode) && (item.code === '' || base)
    && Array.isArray(item.enabled) && new Set(item.enabled).size === item.enabled.length && item.enabled.every(key => features.some(row => row.key === key))
    && (!requiresPlanning(item.enabled) || item.enabled.includes('PLANNING'))
    && Array.isArray(item.roles) && new Set(item.roles).size === item.roles.length && item.roles.every(key => base?.roles.some(role => role.preset === key))
}

/** 只在本机存储用户选定的组合。 */
const storageKey = computed(() => 'workspace-recipes.v1.' + props.userId)
/** 本机已保存的组合，使用时重新核对服务端目录。 */
const records = ref<Recipe[]>([])
/** 仅展示当前仍可套用的组合。 */
const saved = computed(() => records.value.filter(available))
/** 另存的显示名称。 */
const label = ref('')
/** 保存、删除和套用结果。 */
const notice = ref('')
watch(storageKey, () => {
  records.value = []
  choose()
  name.value = ''
  timezone.value = browserTimezone()
  if (!props.userId) return
  try {
    const value = JSON.parse(localStorage.getItem(storageKey.value) ?? '[]')
    if (Array.isArray(value)) records.value = value.filter(item => item && typeof item.label === 'string')
  } catch { notice.value = '无法读取本机模板，仍可直接创建。' }
}, { immediate: true })

/** 先持久化成功再更新列表，避免显示未保存的模板。 */
function storeRecipes(next: Recipe[], message: string) {
  try {
    localStorage.setItem(storageKey.value, JSON.stringify(next))
    records.value = next
    notice.value = message
    label.value = ''
  } catch { notice.value = '本机存储不可用，未更改已存模板。' }
}

/** 另存组合，避免同名覆盖。 */
function save() {
  const title = label.value.trim()
  if (!title || !props.userId || props.busy) return
  if (records.value.some(item => item.label === title)) {
    notice.value = '这个名称已存在，请换一个名称。'
    return
  }
  storeRecipes([...records.value, { label: title, code: scene.value, mode: mode.value,
    enabled: [...enabled.value], roles: [...selected.value] }], '已保存在当前浏览器。')
}

/** 从副本开始编辑，原记录不受影响。 */
function reuse(item: Recipe) {
  choose(props.templates.find(row => row.code === item.code), !item.code)
  mode.value = item.mode
  enabled.value = [...item.enabled]
  selected.value = [...item.roles]
  notice.value = '已套用「' + item.label + '」，可继续调整。'
}

/** 只导出白名单字段，即便本机记录被修改也不能夹带其他账号信息。 */
function exportRecipe(item: Recipe) {
  const { label, code, mode, enabled, roles } = item
  const data = JSON.stringify({ format: recipeFormat, label, code, mode, enabled, roles }, null, 2)
  saveBlob(new Blob([data], { type: 'application/json' }), 'workspace-template.json')
}

/** 导入只在本机读取，校验格式版本、角色原型和功能依赖，保留当前未保存表单。 */
async function importRecipe(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || props.busy) return
  const sequence = ++importSequence
  previewRecipe.value = undefined
  notice.value = ''
  try {
    if (file.size > maxRecipeBytes) throw new Error('模板文件不能超过 16 KiB。')
    const item = JSON.parse(await file.text())
    if (sequence !== importSequence || props.busy) return
    if (item?.format !== recipeFormat || Object.keys(item).some(key => !['format', 'label', 'code', 'mode', 'enabled', 'roles'].includes(key))) {
      throw new Error('模板格式不受支持，或包含成员、授权等额外字段。')
    }
    if (!available(item)) throw new Error('请核对模板名称、模块依赖和当前可用的行业角色。')
    previewRecipe.value = item
  } catch (cause) {
    if (sequence !== importSequence) return
    notice.value = cause instanceof SyntaxError ? '无法解析模板，请选择有效的 JSON 文件。'
      : cause instanceof Error && cause.name === 'Error' ? cause.message : '读取失败，请检查文件。'
  }
}

/** 预览始终从当前服务端目录读取角色名称，文件不能指定权限。 */
const importScene = computed(() => props.templates.find(row => row.code === previewRecipe.value?.code))
/** 仅展示本次选择的预设，成员分配仍须单独操作。 */
const importRoles = computed(() => importScene.value?.roles.filter(row => previewRecipe.value?.roles.includes(row.preset)).map(row => row.name))

/** 确认后只更新草稿，名称重复时仍由用户决定是否另存。 */
function applyImport(item: Recipe) {
  if (props.busy || !available(item)) return
  reuse(item)
  label.value = item.label.trim()
}

/** 通用模式保持原有请求格式，显式定制时提交完整功能和角色集合。 */
function submit() {
  if (props.busy || !name.value.trim() || (scene.value && !template.value)) return
  const options: WorkspaceOptions = { mode: mode.value, joinAsProducer: producer.value, timezone: timezone.value }
  if (template.value || blank.value) options.enabledFeatures = [...enabled.value]
  if (template.value) {
    options.templateCode = template.value.code
    options.templateRoles = roles.value.map(role => role.preset)
    options.includeSamples = producer.value && samples.value
  }
  emit('create', name.value.trim(), options)
}
</script>

<template>
  <fieldset class="creation-fields" :disabled="busy">
    <div class="scenes" role="group" aria-label="选择使用场景">
      <button type="button" :aria-pressed="!scene && !blank" @click="(scene || blank) && choose()">通用团队</button>
      <button v-for="row in templates" :key="row.code" type="button" :aria-pressed="scene === row.code" @click="scene !== row.code && choose(row)">{{ row.name }}</button>
      <button type="button" :aria-pressed="blank" @click="!blank && choose(undefined, true)">自定义</button>
    </div>
    <div v-if="saved.length" class="copies">
      <span>本机模板</span>
      <span v-for="item in saved" :key="item.label">
        <button type="button" class="quiet" @click="reuse(item)">{{ item.label }}</button>
        <button type="button" class="quiet" :aria-label="'导出本机模板 ' + item.label" @click="exportRecipe(item)">导出</button>
        <button type="button" class="quiet" :aria-label="'删除本机模板 ' + item.label" @click="storeRecipes(records.filter(row => row.label !== item.label), '已移除本机模板。')">×</button>
      </span>
    </div>
    <label class="title">工作空间名称
      <input v-model="name" :disabled="busy" :placeholder="template ? '例如，' + template.name + '内容组' : '工作空间名称，例如品牌内容组'" aria-label="工作空间名称" maxlength="160" @keyup.enter="submit" />
    </label>
    <WorkspaceTimezone v-model="timezone" />
    <WorkspaceModePicker v-if="!template && !blank" v-model="mode" :disabled="busy" />
    <section v-else class="preview">
      <div v-if="blank" class="choices" role="group" aria-label="按团队任务选择功能">
        <button v-for="flow in workflows" :key="flow.name" type="button" class="secondary" @click="enabled = [...flow.features]">{{ flow.name }}</button>
      </div>
      <h2>{{ template?.summary ?? '从基础内容库开始，自由组合团队需要的功能。' }}</h2>
      <dl>
        <dt>启用功能</dt><dd>{{ ['内容库', ...preview].join(' · ') }}</dd>
        <template v-if="template">
          <template v-if="template.folders?.length"><dt>团队目录</dt><dd>{{ template.folders.map(item => item.name).join('、') }}</dd></template>
          <dt>预设角色</dt><dd>{{ roles.map(role => role.name).join('、') || '仅内置角色' }}</dd>
          <template v-if="template.audiences.length"><dt>分组建议</dt><dd>{{ template.audiences.join('、') }}（可在成员管理中设置）</dd></template>
        </template>
      </dl>
      <p v-if="enabled.includes('DISTRIBUTION')" class="muted">创建后可在首页检查团队分工。分发需要运营和发布权限，领取人还需要加入对应受众组。</p>
      <details :key="scene" :open="blank">
        <summary>{{ template ? '调整功能和角色' : '选择功能' }}</summary>
        <div class="choices">
          <label v-for="feature in features" :key="feature.key" :title="feature.hint">
            <input type="checkbox" :checked="enabled.includes(feature.key)" :disabled="feature.key === 'PLANNING' && requiresPlanning(enabled)" @change="enabled = toggleFeature(enabled, feature.key)" />
            {{ feature.name }}
          </label>
        </div>
        <small>制作与审核、发布与领取依赖计划与缺口。创建后仍可在设置中调整。</small>
        <template v-if="template?.roles.length">
          <p>仅创建角色，邀请成员时再分配。关闭模块会暂时停用相关权限。</p>
          <label v-for="role in template.roles" :key="role.preset" class="role">
            <input v-model="selected" type="checkbox" :value="role.preset" />
            <span>{{ role.name }}<small>{{ role.description }} · {{ role.scope === 'RELATED' ? '本人相关' : '整个空间' }}</small></span>
          </label>
        </template>
      </details>
    </section>
    <div class="consent">
      <label><input v-model="producer" type="checkbox" />
        <span>我也要上传和制作内容<small>为自己添加制作人角色。未勾选时仅管理空间。</small></span>
      </label>
      <label v-if="template?.samples.length"><input v-model="samples" type="checkbox" :disabled="!producer" />
        <span>添加 {{ template.samples.length }} 份示例草稿<small>{{ producer ? '仅创建标题，未发布。' : '需先勾选制作人。' }}{{ template.samples.join('、') }}</small></span>
      </label>
    </div>
    <div :key="scene" class="actions">
      <button class="primary" type="button" :disabled="busy || !name.trim()" @click="submit"><UiIcon name="plus" />创建</button>
      <details v-if="userId && (template || blank)">
        <summary>另存为本机模板</summary>
        <div class="copy-form">
          <input v-model="label" maxlength="40" aria-label="本机模板名称" placeholder="模板名称" @keyup.enter="save" />
          <button type="button" class="secondary" :disabled="!label.trim()" @click="save">保存</button>
        </div>
        <small>只保存功能和预设角色，不保存个人授权与示例选项。</small>
      </details>
    </div>
    <details v-if="userId" class="import-recipe">
      <summary>导入团队模板</summary>
      <p>选择从本机模板导出的 JSON 文件，最大 16 KiB。只读取功能和预设角色，不上传文件。确认套用后需重新选择个人权限与示例。</p>
      <input type="file" accept=".json,application/json" aria-label="选择团队模板文件" @change="importRecipe" />
      <div v-if="previewRecipe" class="preview">
        <strong>{{ previewRecipe.label }} · {{ importScene?.name || '自定义' }}</strong>
        <p>功能 · {{ ['内容库', ...features.filter(row => previewRecipe?.enabled.includes(row.key)).map(row => row.name)].join('、') }}</p>
        <p>预设角色 · {{ importRoles?.join('、') || '仅内置角色' }}</p>
        <button type="button" class="secondary" @click="applyImport(previewRecipe)">确认套用</button>
        <button type="button" class="quiet" @click="previewRecipe = undefined">取消导入</button>
      </div>
    </details>
    <small v-if="notice" role="status">{{ notice }}</small>
  </fieldset>
</template>

<style scoped>
.creation-fields { border: 0; padding: 4px 0; margin: 0; display: grid; grid-template-columns: minmax(0, 1fr); gap: 20px; max-width: 880px; min-width: 0; }
.scenes, .choices, .actions, .copies, .copy-form { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.scenes button { border-radius: 8px; border: 1px solid var(--line); color: var(--ink); background: white; padding: 9px 15px; }
.scenes button:hover, .scenes [aria-pressed=true] { border-color: var(--accent); color: var(--accent); background: #f2f2ff; }
.title input { margin-top: 6px; width: 100%; }
.preview { padding: 20px 22px; background: #f7f8fc; border-radius: 14px; }
h2 { font-size: 15px; line-height: 1.55; }
dl { display: grid; grid-template-columns: auto 1fr; gap: 8px 16px; margin: 14px 0; font-size: 14px; line-height: 1.6; }
dd { margin: 0; }
dt, small, p, .copies { color: var(--muted); font-size: 13px; font-weight: 400; }
small { display: block; margin-top: 4px; line-height: 1.6; }
summary { cursor: pointer; color: var(--accent); font-size: 14px; }
.choices { gap: 12px 22px; padding: 16px 0 6px; }
label:not(.title, .workspace-zone) { display: flex; align-items: flex-start; gap: 9px; line-height: 1.55; }
input[type=checkbox] { margin-top: 3px; flex: none; }
.role { margin: 12px 0 0; }
.import-recipe { min-width: 0; overflow-wrap: anywhere; }
.import-recipe p, .import-recipe .preview { margin: 12px 0; }
.preview p { border-top: 1px solid var(--line); padding-top: 14px; margin: 16px 0 0; }
.consent { display: grid; gap: 14px; grid-template-columns: repeat(auto-fit,minmax(min(100%,290px),1fr)); }
.actions { align-items: flex-start; gap: 18px; }
.actions .primary { min-width: 120px; }
.actions summary { padding: 10px 0; }
.copy-form input { flex: 1; min-width: 110px; }
.copies button { padding: 3px 6px; overflow-wrap: anywhere; white-space: normal; }
.copies span { max-width: 100%; }
@media(max-width:600px) {
  .scenes { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); }
  .scenes button { padding: 9px 0; font-size: 13px; }
  .preview { padding: 16px; }
  dl { gap: 10px; font-size: 13px; }
}
</style>
