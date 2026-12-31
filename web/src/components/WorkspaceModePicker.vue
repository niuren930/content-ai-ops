<script setup lang="ts">
import { modes } from '../constants/workspaceModes'
import type { WorkspaceMode } from '../types/api'
import UiIcon from './UiIcon.vue'

/** 创建与设置使用同一组选项，保存中禁止切换。 */
defineProps<{ disabled: boolean }>()
const mode = defineModel<WorkspaceMode>({ required: true })
</script>

<template>
  <div class="mode-picker" role="group" aria-label="工作空间模式">
    <button v-for="(option, value) in modes" :key="value" type="button" :aria-pressed="mode === value"
      :disabled="disabled" :aria-label="option.name" @click="mode = value">
      <strong><UiIcon :name="option.icon" />{{ option.name }}</strong>
      <span>{{ option.hint }}</span>
    </button>
  </div>
</template>

<style scoped>
.mode-picker { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.mode-picker button { display: grid; gap: 8px; align-content: start; padding: 16px; border: 1px solid var(--line); background: var(--surface, white); color: var(--ink); text-align: left; white-space: normal; border-radius: 12px; }
.mode-picker strong { display: flex; gap: 8px; align-items: center; font-size: 15px; }
.mode-picker span { color: var(--muted); font-size: 13px; line-height: 1.6; font-weight: 400; }
.mode-picker button:hover, .mode-picker button[aria-pressed=true] { border-color: var(--accent); color: var(--accent); }
.mode-picker button[aria-pressed=true] { background: #f4f5ff; box-shadow: inset 0 0 0 1px var(--accent); }
.mode-picker button[aria-pressed=true] strong::after { content: '✓'; margin-left: auto; }
@media (max-width: 760px) {
  .mode-picker { grid-template-columns: 1fr; gap: 8px; }
  .mode-picker button { padding: 12px; gap: 4px; }
}
</style>
