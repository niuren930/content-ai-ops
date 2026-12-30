<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatBytes } from './uploadFiles'

defineProps<{
  /** 单文件或空间总量的字段名称。 */
  label: string
  /** 查询和写入期间禁止改变显示单位。 */
  busy: boolean
}>()
/** 切换单位仅改变显示比例，保存始终使用原始字节数。 */
const bytes = defineModel<number>({ required: true })
const units = { B: 1, KB: 1024, MB: 1024 ** 2, GB: 1024 ** 3 }
const scale = ref([units.GB, units.MB, units.KB, units.B].find(value => bytes.value >= value && bytes.value % value === 0) ?? 1)
const amount = computed({
  get: () => bytes.value ? bytes.value / scale.value : '',
  set: value => { bytes.value = Number(value) * scale.value },
})
</script>

<template>
  <div class="capacity">
    <label>{{ label }}<input v-model.number="amount" type="number" min="0" step="any" required :disabled="busy" /></label>
    <select v-model.number="scale" :aria-label="label + '单位'" :disabled="busy">
      <option v-for="(value, key) in units" :key="key" :value="value">{{ key }}</option>
    </select>
    <small v-if="Number.isSafeInteger(bytes) && bytes > 0" class="muted">{{ formatBytes(bytes) }} · {{ bytes.toLocaleString() }} 字节</small>
    <small v-else role="alert">请填写可换算为正整数字节的容量</small>
  </div>
</template>

<style scoped>
.capacity { display: grid; grid-template-columns: minmax(0,1fr) 84px; gap: 7px; align-items: end; }
small { grid-column: 1/-1; }
[role=alert] { color: #ad3921; }
</style>
