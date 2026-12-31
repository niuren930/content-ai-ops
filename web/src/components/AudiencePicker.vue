<script setup lang="ts">
import { computed, inject } from 'vue'
import { audienceGroups, audienceNamesKey } from '../constants/memberRoles'

/** 保留原逗号输入框，已有组可直接选用，录入和提交共用解析规则。 */
const value = defineModel<string>({ required: true })
defineProps<{
  /** 发送邀请期间冻结编辑。 */
  disabled?: boolean
}>()
const names = inject(audienceNamesKey, undefined)
const selected = computed(() => audienceGroups(value.value))
const available = computed(() => names?.value.filter(name => !selected.value.includes(name)) ?? [])

/** 从空间目录增量添加，手动录入的其他组保持不变。 */
function add(event: Event) {
  const select = event.target as HTMLSelectElement
  if (select.value && available.value.includes(select.value)) value.value = [...selected.value, select.value].join(', ')
  select.value = ''
}
</script>

<template>
  <div v-if="available.length || selected.length" class="picker">
    <select v-if="available.length" aria-label="添加已有受众组" :disabled="disabled || selected.length >= 100" @change="add">
      <option value="">添加已有受众组</option>
      <option v-for="name in available" :key="name" :value="name">{{ name }}</option>
    </select>
    <button v-for="name in selected" :key="name" type="button" :aria-label="'移除受众组 ' + name" :disabled="disabled"
      @click="value = selected.filter(group => group !== name).join(', ')">{{ name }} ×</button>
  </div>
</template>

<style scoped>
.picker { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
select { width: auto; max-width: 100%; font-size: 13px; }
button { padding: 6px 10px; border: 0; font-size: 13px; color: var(--accent); background: var(--tint); overflow-wrap: anywhere; }
</style>
