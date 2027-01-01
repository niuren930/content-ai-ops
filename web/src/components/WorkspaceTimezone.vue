<script setup lang="ts">
import { browserTimezone } from '../api/time'

/** 个人与团队创建入口共用时区选择，提交标准时区名，避免固定偏移丢失夏令时。 */
const timezone = defineModel<string>({ required: true })
defineProps<{
  /** 创建期间锁定本次选择。 */
  disabled?: boolean
}>()
/** 兼容不支持枚举时区的浏览器，始终保留设备默认值与 UTC。 */
const zones = [...new Set([browserTimezone(), 'UTC', 'Asia/Shanghai', ...(Intl.supportedValuesOf?.('timeZone') ?? [])])]
</script>

<template>
  <label class="workspace-zone">工作空间时区
    <select v-model="timezone" :disabled="disabled" aria-label="工作空间时区">
      <option v-for="zone in zones" :key="zone" :value="zone">{{ zone }}</option>
    </select>
  </label>
</template>

<style scoped>
.workspace-zone { display: grid; grid-template-columns: minmax(0, 1fr); gap: 6px; margin: 12px 0; max-width: 100%; width: 24rem; }
.workspace-zone select { min-width: 0; width: 100%; }
</style>
