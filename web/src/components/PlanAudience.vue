<script setup lang="ts">
import { ref, useId, watch } from 'vue'
import type { PlatformApi } from '../api/platform'

const props = defineProps<{
  /** 计划所在空间。 */
  workspaceId: string
  /** 只获取名称建议，不读取成员名单。 */
  api: PlatformApi
}>()
const value = defineModel<string>({ required: true })
const listId = useId()
const focused = ref(false)
const names = ref<string[]>([])
const failed = ref(false)

/** 聚焦后再加载建议，输入变化、失焦或切换空间后忽略迟到结果。 */
watch([focused, value, () => props.workspaceId], ([open, query, workspace], _, cancel) => {
  failed.value = false
  names.value = []
  if (!open) return
  let valid = true
  const timer = setTimeout(async () => {
    try {
      const result = await props.api.audienceNames(workspace, query.trim())
      if (valid) names.value = result
    } catch {
      if (valid) failed.value = true
    }
  }, query ? 250 : 0)
  cancel(() => { valid = false; clearTimeout(timer) })
})
</script>

<template>
  <label>目标受众<input v-model="value" :list="listId" maxlength="160" placeholder="查找或填写受众组名" autocomplete="off"
    @focus="focused = true" @blur="focused = false" />
    <datalist :id="listId"><option v-for="name in names" :key="name" :value="name" /></datalist>
    <span v-if="failed" class="muted" role="status">暂时无法读取建议，仍可手动填写。</span>
  </label>
</template>
