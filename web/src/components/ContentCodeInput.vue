<script setup lang="ts">
import { contentCatalogKey } from '../composables/useContentTypes'
import { computed, inject, useId } from 'vue'
import { channels, contentTypes, dictionaryLabel } from '../constants/contentDictionary'

/** 复用原生输入和候选列表，允许键盘录入自定义编码，避免静默转换历史值。 */
const props = defineProps<{
  /** 区分资料类型与渠道建议。 */
  kind: 'type' | 'channel'
  /** 标签与原有表单、读屏定位保持一致。 */
  label: string
  /** 非必填的许可信息允许暂存空值。 */
  optional?: boolean
  /** 多渠道以逗号分隔，单一渠道按接口限制长度。 */
  multiple?: boolean
}>()
/** 显示与提交使用相同的原始编码。 */
const value = defineModel<string>()
/** 多个表单或多行任务同时挂载时分别绑定建议列表。 */
const id = useId()
/** 按当前空间覆盖内置名称，停用的同名预设不能再次出现在候选中。 */
const catalog = inject(contentCatalogKey, null)
/** 快选只列已启用的空间定义，始终允许手填其他编码。 */
const registered = computed(() => catalog?.rules.value.filter(rule => rule.enabled) ?? [])
/** 通用编码和当前空间建议共用原生候选列表。 */
const options = computed(() => {
  if (props.kind !== 'type') return channels
  const entries = new Map<string, string>(Object.entries(contentTypes))
  for (const rule of catalog?.rules.value ?? []) {
    if (rule.enabled) entries.set(rule.code, rule.name)
    else entries.delete(rule.code)
  }
  return Object.fromEntries(entries)
})
/** 与领域的资料类型约束一致，兼容浏览器的 Unicode 字符集规则。 */
const typePattern = String.raw`[a-zA-Z0-9._\-]{1,64}`
/** 为已选编码提供中文释义。 */
const hint = computed(() => value.value && Object.hasOwn(options.value, value.value)
  ? dictionaryLabel(options.value, value.value) : '可选择建议或输入自定义编码')
</script>

<template>
  <div class="code-field">
    <label>{{ label }}<input v-model="value" :list="id" :aria-label="label" :aria-describedby="id + '-hint'"
      :required="!optional" :maxlength="kind === 'type' ? 64 : multiple ? undefined : 160"
      :pattern="kind === 'type' ? typePattern : undefined" autocomplete="off" /></label>
    <datalist :id="id"><option v-for="(name, code) in options" :key="code" :value="code" :label="name" /></datalist>
    <small :id="id + '-hint'" class="muted">{{ hint }}</small>
    <select v-if="kind === 'type' && registered.length" :aria-label="'按名称选择' + label"
      :value="registered.some(rule => rule.code === value) ? value : ''" @change="value = ($event.target as HTMLSelectElement).value">
      <option disabled value="">按名称选择空间类型</option>
      <option v-for="rule in registered" :key="rule.code" :value="rule.code">{{ rule.name }}（{{ rule.code }}）</option>
    </select>
  </div>
</template>

<style scoped>
.code-field { min-width: 0; }
select { margin-top: 4px; max-width: 100%; }
small { display: block; margin-top: 4px; line-height: 1.5; overflow-wrap: anywhere; }
</style>
