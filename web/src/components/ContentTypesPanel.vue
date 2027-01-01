<script setup lang="ts">
import { computed, inject, onBeforeUnmount, ref } from 'vue'
import { contentCatalogKey } from '../composables/useContentTypes'
import { errorMessageOf } from '../api/feedback'
import { saveBlob } from '../api/download'
import type { PlatformApi } from '../api/platform'
import type { ContentField, ContentTypeRule } from '../types/api'
import { maxBusinessFields } from './businessFields'
import commerce from '../templates/content-types/commerce.json'
import education from '../templates/content-types/education.json'
import retail from '../templates/content-types/retail.json'
import manufacturing from '../templates/content-types/manufacturing.json'

/** 内置示例和文件导入共用同一份定义，均须管理员预览并确认。 */
const examples = [commerce, education, retail, manufacturing] as Pick<ContentTypeRule, 'code' | 'name' | 'fields' | 'checks'>[]

/** 管理员按空间维护类型和审核项，编辑副本不会影响正在使用的配置。 */
const props = defineProps<{
  /** 当前会话。 */
  api: PlatformApi
  /** 仅允许写入当前设置所属空间。 */
  workspaceId: string
}>()
/** 复用空间级目录，写入后立即更新其他表单。 */
const directory = inject(contentCatalogKey)!
/** 类型定义的可用控件。 */
const kinds = { TEXT: '文本', NUMBER: '数字', DATE: '日期', BOOLEAN: '是或否', SINGLE: '单选', MULTI: '多选' }
/** 附加审核项为预设检查保留三项容量。 */
const maxChecks = 7
/** 便携定义不包含当前空间、用户、授权或模板生效状态。 */
const format = 'content-ai-ops.content-type.v1'
/** 仅接受小型 JSON 配置文件，避免将业务文件误作模板读取。 */
const maxBytes = 256 * 1024
/** 每次只编辑一个类型，切换空间后由外层重新挂载。 */
const draft = ref<ContentTypeRule>()
/** 正在保存时禁止提交第二次。 */
const busy = ref(false)
/** 业务拒绝与成功回执分开播报。 */
const error = ref('')
/** 最近一次已确认的保存结果。 */
const notice = ref('')
/** 导入或切换编辑对象后让迟到的文件读取失效。 */
let sequence = 0
onBeforeUnmount(() => { sequence++ })
/** 编辑中的类型已被修改时保留输入，要求主动重读。 */
const conflict = computed(() => draft.value && (directory.rules.value.find(row => row.code === draft.value!.code)?.revision ?? 0) !== draft.value.revision)
/** 复制字段和选项，防止取消前意外修改已保存的规则。 */
function edit(rule?: ContentTypeRule) {
  sequence++
  error.value = notice.value = ''
  draft.value = rule ? JSON.parse(JSON.stringify(rule)) : { code: '', name: '', revision: 0, enabled: true, fields: [], checks: [] }
}
/** 选择类型切换为普通类型时清除无效候选。 */
function adjust(field: ContentField) {
  if (!['SINGLE', 'MULTI'].includes(field.kind)) field.options = []
}
/** 最后一次显式输入为准，提交前才规范化空白。 */
function options(field: ContentField, event: Event) {
  field.options = (event.target as HTMLInputElement).value.split(/[;；]/)
}
/** 规范化编辑表单并拒绝重复项，防止错误地替换已有定义。 */
function definition(rule: ContentTypeRule): ContentTypeRule {
  const fields = rule.fields.map(field => ({ ...field, name: field.name.trim(), options: field.options.map(option => option.trim()) }))
  const checks = rule.checks.map(check => ({ code: check.code.trim(), label: check.label.trim() }))
  if (!/^[a-zA-Z0-9._-]{1,64}$/.test(rule.code) || !rule.name.trim()) throw new Error('请填写名称和 1 至 64 位类型编码，可用英文字母、数字、点、下划线或短横线。')
  if (fields.length > maxBusinessFields || new Set(fields.map(row => row.name)).size !== fields.length || fields.some(row => !row.name)) throw new Error('字段名不能留空或重复，最多 20 项。')
  for (const field of fields) {
    const choice = ['SINGLE', 'MULTI'].includes(field.kind)
    if (choice !== !!field.options.length || field.options.length > 30 || field.options.some(item => !item || [...item].length > 64 || /[;；]/.test(item)) || new Set(field.options).size !== field.options.length) {
      throw new Error('请核对「' + field.name + '」的选项。单选和多选需 1 至 30 个不同选项，每项最多 64 字。')
    }
  }
  if (checks.length > maxChecks || new Set(checks.map(row => row.code)).size !== checks.length || new Set(checks.map(row => row.label)).size !== checks.length
    || checks.some(row => !row.label || !/^[A-Z0-9_]{1,40}$/.test(row.code) || ['CONTENT_CORRECT','FORMAT_READABLE','PURPOSE_MATCH','FEEDBACK_ADDRESSED'].includes(row.code))) {
    throw new Error('请填写不重复的检查要求和编码，不能使用内置编码。编码限大写字母、数字和下划线，最多 40 位。')
  }
  return { ...rule, name: rule.name.trim(), fields, checks }
}
/** 保存前复查当前编辑对象，提交原始版本号，冲突时保留所有输入。 */
async function save() {
  if (!draft.value || conflict.value || busy.value || directory.loading.value || directory.error.value) return
  error.value = ''
  busy.value = true
  const current = ++sequence
  const workspace = props.workspaceId
  try {
    const result = await props.api.saveContentType(workspace, definition(draft.value))
    if (current !== sequence || workspace !== props.workspaceId) return
    directory.saved(workspace, result)
    draft.value = undefined
    notice.value = '已保存「' + result.name + '」第 ' + result.revision + ' 版。历史内容和已派任务保持不变。'
  } catch (cause) {
    if (current === sequence) error.value = errorMessageOf(cause)
  } finally { busy.value = false }
}
/** 导出单个可复用的字段与审核模板，不携带账号、实际字段值、空间或修订号。 */
function download(rule: ContentTypeRule) {
  const { code, name, fields, checks } = rule
  saveBlob(new Blob([JSON.stringify({ format, code, name, fields, checks }, null, 2)], { type: 'application/json' }), code + '.json')
}
/** 预览时复制字段和选项，切换空间或取消后不污染示例。 */
function preview(data: Pick<ContentTypeRule, 'code' | 'name' | 'fields' | 'checks'>) {
  edit(definition({ code: data.code, name: data.name, fields: data.fields, checks: data.checks, revision: 0, enabled: true }))
  notice.value = '已读取模板，请核对后保存。尚未写入当前空间。'
}
/** 只接受完整的白名单配置，导入始终作为新类型预览，重名时要求另选编码。 */
async function load(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || busy.value || draft.value) return
  error.value = notice.value = ''
  const current = ++sequence
  try {
    if (file.size > maxBytes) throw new Error('类型模板最大 256 KiB。')
    const data = JSON.parse(await file.text())
    if (current !== sequence) return
    if (data?.format !== format || typeof data.code !== 'string' || typeof data.name !== 'string'
        || Object.keys(data).some(key => !['format','code','name','fields','checks'].includes(key))
        || !Array.isArray(data.fields) || data.fields.some((field: ContentField) => !field || typeof field.name !== 'string' || typeof field.required !== 'boolean'
          || typeof field.kind !== 'string' || !Object.hasOwn(kinds, field.kind) || Object.keys(field).some(key => !['name','kind','required','options'].includes(key))
          || !Array.isArray(field.options) || field.options.some(option => typeof option !== 'string'))
        || !Array.isArray(data.checks) || data.checks.some((check: ContentTypeRule['checks'][number]) => !check || typeof check.code !== 'string' || typeof check.label !== 'string' || Object.keys(check).length !== 2)) {
      throw new Error('格式无效，请选择由资料类型页面导出的模板。')
    }
    preview(data)
  } catch (cause) {
    if (current === sequence) error.value = cause instanceof SyntaxError ? '模板不是有效的 JSON 文件。' : errorMessageOf(cause)
  }
}
</script>

<template>
  <div class="types panel form-stack">
    <div class="policy-heading">
      <h2>资料类型与审核</h2>
      <button type="button" class="quiet" :disabled="busy || directory.loading.value" @click="directory.reload">刷新目录</button>
    </div>
    <p class="muted">用资料类型约定团队要填的字段和审核要求。成员可以查看配置，修改只影响之后的登记和需求修订。未配置的编码仍可使用通用文本字段。</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert" class="notice">{{ error }}</p>
    <template v-if="!draft">
      <div class="policy-heading">
        <button class="primary" type="button" @click="edit()">新建资料类型</button>
        <label>导入类型模板<input type="file" accept="application/json,.json" @change="load" /></label>
      </div>
      <section class="examples" aria-label="行业示例">
        <h3>从行业示例开始</h3>
        <p class="muted">选择示例预览字段和审核项，修改后再保存到当前空间。</p>
        <div class="example-list">
          <button v-for="item in examples" :key="item.code" type="button" class="secondary" @click="preview(item)">{{ item.name }}</button>
        </div>
      </section>
      <p v-if="directory.loading.value">正在读取配置…</p>
      <p v-else-if="!directory.error.value && !directory.rules.value.length" class="empty">还没有自定义类型。可从商品主图、培训讲义或操作说明书开始。</p>
      <article v-for="rule in directory.rules.value" :key="rule.code" class="entry">
        <div><strong>{{ rule.name }} · {{ rule.code }}</strong><p class="muted">第 {{ rule.revision }} 版 · {{ rule.enabled ? '使用中' : '已停用' }} · {{ rule.fields.length }} 个字段 · {{ rule.checks.length }} 个附加必检项</p></div>
        <p v-if="rule.industry" class="muted">由 {{ rule.industry.module }} 管理 · 规则 v{{ rule.industry.behavior }} · 请在行业能力中调整</p>
        <button v-if="!rule.industry" class="secondary" type="button" :aria-label="'编辑 ' + rule.name" @click="edit(rule)">编辑</button>
        <button v-if="!rule.industry" class="quiet" type="button" :aria-label="'导出 ' + rule.name" @click="download(rule)">导出</button>
      </article>
    </template>
    <form v-else class="form-stack" @submit.prevent="save">
      <fieldset :disabled="busy" class="form-stack">
        <legend>{{ draft.revision ? '编辑第 ' + draft.revision + ' 版' : '配置新类型' }}</legend>
        <div class="config-grid">
          <label>类型名称<input v-model="draft.name" required maxlength="64" placeholder="例如 商品主图" /></label>
          <label>类型编码<input v-model="draft.code" required maxlength="64" :disabled="!!draft.revision" placeholder="例如 main_image" /></label>
        </div>
        <label class="checkbox-label"><input v-model="draft.enabled" type="checkbox" />允许登记新内容和新需求</label>
        <p v-if="conflict" role="alert" class="notice">{{ draft.revision ? '该类型已被修改，请取消编辑后重新核对最新配置。' : '类型编码已存在，请使用其他编码。' }}</p>
        <div class="policy-heading"><h3>业务字段</h3><button class="secondary" type="button" :disabled="draft.fields.length >= maxBusinessFields" @click="draft.fields.push({name:'', kind:'TEXT', required:false, options:[]})">添加字段</button></div>
        <p class="muted">配置后只接受下列字段，必填要求同时用于版本、CSV 和计划需求。编号保留前导零时请选择文本。</p>
        <div v-for="(field, i) in draft.fields" :key="i" class="field-config">
          <label>字段名<input v-model="field.name" :aria-label="'字段名 ' + (i+1)" required maxlength="64" /></label>
          <label>字段类型<select v-model="field.kind" :aria-label="'字段类型 ' + (i+1)" @change="adjust(field)"><option v-for="(name, key) in kinds" :key="key" :value="key">{{ name }}</option></select></label>
          <label class="checkbox-label"><input v-model="field.required" :aria-label="'必填 ' + (i+1)" type="checkbox" />必填</label>
          <button class="quiet" type="button" :aria-label="'移除字段 ' + (i+1)" @click="draft.fields.splice(i,1)">移除</button>
          <label v-if="['SINGLE','MULTI'].includes(field.kind)" class="wide-label">可选值（分号分隔）<input :value="field.options.join(';')" :aria-label="'可选值 ' + (i+1)" required placeholder="红色;蓝色" @input="options(field, $event)" /></label>
        </div>
        <div class="policy-heading"><h3>附加审核项</h3><button type="button" class="secondary" :disabled="draft.checks.length >= maxChecks" @click="draft.checks.push({code:'', label:''})">添加审核项</button></div>
        <p class="muted">每项都须审核通过。已有基础检查保留，修改要求后，旧版可能无法满足新的需求。</p>
        <div v-for="(check, i) in draft.checks" :key="i" class="field-config">
          <label>检查要求<input v-model="check.label" :aria-label="'检查要求 ' + (i+1)" maxlength="64" required placeholder="例如 核对商品价格" /></label>
          <label>检查编码<input v-model="check.code" :aria-label="'检查编码 ' + (i+1)" required maxlength="40" placeholder="例如 PRICE" /></label>
          <button class="quiet" type="button" :aria-label="'移除审核项 ' + (i+1)" @click="draft.checks.splice(i,1)">移除</button>
        </div>
      </fieldset>
      <div class="actions"><button class="primary" :disabled="busy || conflict || directory.loading.value || !!directory.error.value">保存类型</button>
        <button type="button" class="secondary" :disabled="busy" @click="draft = undefined; error = notice = ''">取消编辑</button></div>
    </form>
  </div>
</template>

<style scoped>
.types { max-width: 980px; }
.examples { padding: 16px; background: var(--soft); border-radius: 10px; }
.example-list { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
.entry, .field-config { display: grid; align-items: center; gap: 14px; grid-template-columns: minmax(0,1fr) auto auto; padding: 14px 0; border-top: 1px solid var(--line); }
.field-config { grid-template-columns: minmax(0,1fr) minmax(0,1fr) auto auto; align-items: end; padding: 14px; border: 0; border-radius: 10px; background: var(--soft); }
.field-config .checkbox-label { min-height: 41px; }
fieldset { padding: 0; margin: 0; border: 0; min-width: 0; }
legend { font-weight: 600; margin-bottom: 12px; }
label, .config-grid, .field-config { min-width: 0; }
h2,h3,p { margin: 0; }
@media(max-width: 650px) {
  .entry, .field-config { grid-template-columns: minmax(0,1fr) auto; }
  .field-config label:not(.checkbox-label), .entry div { grid-column: 1 / -1; }
}
</style>
