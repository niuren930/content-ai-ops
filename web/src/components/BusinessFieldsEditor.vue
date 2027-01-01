<script setup lang="ts">
import { useContentType } from '../composables/useContentTypes'
import type { ContentField, ContentTypeRule } from '../types/api'
import { computed, useId } from 'vue'
import { invalidFieldValue, maxBusinessFields, type FieldRow } from './businessFields'

/** 版本元数据和需求条件使用同一套手动录入与可选建议。 */
const props = defineProps<{
  /** 所用资料类型编码，仅匹配当前空间已启用的定义。 */
  code: string
  /** 需求侧显示匹配和复用语义，版本侧只登记实际属性。 */
  matching?: boolean
  /** 提交期间冻结当前编辑行。 */
  disabled: boolean
  /** 制作单沿用派单时冻结的字段和审核项。 */
  frozenRule?: ContentTypeRule
  /** 需求中已经指定的字段不可更改。 */
  locked?: string[]
}>()
/** 避免把相同名称的输入提前合并为对象。 */
const rows = defineModel<FieldRow[]>({ required: true })
/** 候选名称仅用于输入，不自动增加任何条件。 */
const names = ['SKU', '颜色', '课程编号', '教材版次', '产品型号', '活动编号', '区域']
/** 每个编辑器单独关联名称建议。 */
const id = useId()
/** 字段定义按编码实时切换。保留重名字段，其他旧输入明确提示后再移除。 */
const current = useContentType(() => props.code)
/** 历史稿件的字段不随目录切换。 */
const rule = computed(() => props.frozenRule ?? current.value)
/** 匹配条件不得使用行业内部证据。 */
const fields = computed(() => rule.value?.fields.filter(field => !props.matching || !rule.value?.industry || rule.value.industry.searchable.includes(field.name)) ?? [])
/** 不允许静默丢掉旧稿或上一个类型中的额外字段。 */
const unexpected = computed(() => rows.value.filter(row => !fields.value.some(field => field.name === row.name)))
/** 页面使用修订时确认的名称，表单始终提交原编码。 */
function label(name: string) {
  return rule.value?.industry?.labels?.[name] ?? name
}
/** 返回当前字段的原始文本。 */
function read(name: string) {
  return rows.value.find(row => row.name === name)?.value ?? ''
}
/** 可选字段清空即删除，避免把空值误认为有效条件。 */
function set(name: string, value: string) {
  if (props.locked?.includes(name)) return
  const next = rows.value.filter(row => row.name !== name)
  if (value) next.push({ name, value })
  rows.value = next
}
/** 多选保留旧选项直到用户主动修正，提交时仍由服务端复核。 */
function choices(field: ContentField) {
  const value = read(field.name)
  return value ? value.split(/[;；]/).map(item => item.trim()) : []
}
/** 多项以分号分隔，未勾选时按空值处理。 */
function toggle(field: ContentField, option: string, checked: boolean) {
  const selected = new Set(choices(field))
  if (checked) selected.add(option)
  else selected.delete(option)
  set(field.name, [...selected].join(';'))
}
</script>

<template>
  <fieldset class="business-fields" :disabled="disabled">
    <legend>{{ matching ? '业务匹配条件' : '业务字段' }}{{ rule ? ' · ' + rule.name + ' · 第 ' + rule.revision + ' 版' : '（可选）' }}</legend>
    <template v-if="rule">
      <p v-if="!rule.enabled" role="alert">该资料类型已停用，请选择其他类型。历史版本仍按原有规则显示。</p>
      <p v-else class="muted">{{ matching ? '所有已填写的条件都须精确匹配，多选须整组一致。' : '带星号的字段必须填写。可读版本的成员可以看到这些信息。' }}</p>
      <template v-if="rule.industry && !matching">
        <p>行业规则 v{{ rule.industry.behavior }} · 配置第 {{ rule.industry.epoch }} 版。登记后字段随版本冻结，补填需另交新稿。</p>
        <p v-if="locked?.length">派单时指定的字段已锁定。</p>
      </template>
      <div class="typed-grid">
        <div v-for="field in fields" :key="field.name">
          <fieldset v-if="field.kind === 'MULTI'" class="multi">
            <legend>{{ label(field.name) }}{{ field.required ? ' *' : '' }}</legend>
            <label v-for="option in [...new Set([...field.options, ...choices(field)])]" :key="option">
              <input type="checkbox" :checked="choices(field).includes(option)" @change="toggle(field, option, ($event.target as HTMLInputElement).checked)" />
              {{ option }}{{ field.options.includes(option) ? '' : '（已移除，请取消）' }}
            </label>
          </fieldset>
          <label v-else>
            <span>{{ label(field.name) }}{{ field.required ? ' *' : '' }}
              <small v-if="!matching && rule.industry?.submitRequired.includes(field.name)">送审必填</small>
              <small v-else-if="!matching && rule.industry?.publishRequired.includes(field.name)">入库必填</small>
            </span>
            <select v-if="field.kind === 'BOOLEAN' || field.kind === 'SINGLE'" :aria-label="label(field.name)" :disabled="locked?.includes(field.name)" :required="field.required" :value="read(field.name)" @change="set(field.name, ($event.target as HTMLSelectElement).value)">
              <option value="">请选择</option>
              <template v-if="field.kind === 'BOOLEAN'"><option value="true">是</option><option value="false">否</option></template>
              <option v-for="option in field.options" :key="option" :value="option">{{ option }}</option>
            </select>
            <input v-else :aria-label="label(field.name)" :type="field.kind === 'NUMBER' ? 'number' : field.kind === 'DATE' ? 'date' : 'text'" :step="field.kind === 'NUMBER' ? 'any' : undefined"
              :disabled="locked?.includes(field.name)" :required="field.required" :value="read(field.name)" @input="set(field.name, ($event.target as HTMLInputElement).value)" />
          </label>
          <p v-if="invalidFieldValue(field, read(field.name))" role="alert">「{{ read(field.name) }}」不符合当前字段格式或选项，请修改或
            <button type="button" class="quiet" @click="set(field.name, '')">清空{{ field.name }}</button>
          </p>
        </div>
      </div>
      <p v-for="row in unexpected" :key="row.name" class="muted">当前类型不含「{{ row.name }}」 <button type="button" class="quiet" @click="set(row.name, '')">移除该字段</button></p>
      <p v-if="rule.checks.length" class="muted">附加必检项 · {{ rule.checks.map(check => check.label).join('、') }}</p>
    </template>
    <template v-else>
    <p class="muted">{{ matching ? '版本须包含下列全部字段和值，区分大小写。留空则不限制业务字段。' : '例如 SKU、课程编号或产品型号。可读该版本的成员能看到这些信息。' }}</p>
    <datalist :id="id"><option v-for="name in names" :key="name" :value="name" /></datalist>
    <div v-for="(row, index) in rows" :key="index" class="field-row">
      <label>字段名<input v-model="row.name" :list="id" required :aria-label="'字段名 ' + (index + 1)" placeholder="例如 SKU" /></label>
      <label>字段值<input v-model="row.value" required :aria-label="'字段值 ' + (index + 1)" placeholder="例如 001-A" /></label>
      <button type="button" class="quiet" :aria-label="'移除业务字段 ' + (index + 1)" @click="rows = rows.filter((_, position) => position !== index)">移除</button>
    </div>
    <button type="button" class="quiet" :disabled="rows.length >= maxBusinessFields" @click="rows = [...rows, { name: '', value: '' }]">添加业务字段</button>
    </template>
  </fieldset>
</template>

<style scoped>
.business-fields { min-width: 0; margin: 0; border: 1px solid var(--line); border-radius: 8px; padding: 12px; }
.business-fields legend { font-weight: 600; }
.business-fields p { font-size: 13px; margin: 0 0 4px; }
.typed-grid { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,210px),1fr)); gap: 12px; margin-block: 10px; }
.typed-grid small { margin-inline-start: 5px; color: var(--accent); }
.typed-grid > div, .multi { min-width: 0; overflow-wrap: anywhere; }
.multi { border: 0; padding: 0; margin: 0; }
.multi label { display: inline-flex; align-items: center; margin: 4px 12px 0 0; }
.multi input { width: auto; }
.field-row { display: grid; grid-template-columns: minmax(0,1fr) minmax(0,1.5fr) auto; align-items: end; gap: 10px; margin-bottom: 6px; }
.business-fields .field-row label { min-width: 0; margin: 0; }
.quiet { color: var(--accent); }
@media(max-width: 480px) { .field-row { grid-template-columns: minmax(0,1fr) auto; } .field-row label:first-child { grid-column: 1 / -1; } }
</style>
