<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { FileRetentionPolicy } from '../types/api'
const props = defineProps<{ api: PlatformApi; workspaceId: string }>()
const policy = ref<FileRetentionPolicy | null>(null)
const busy = ref(false)
const message = ref('')
let live = true
onBeforeUnmount(() => { live = false })
onMounted(() => { void load() })
/** 刷新策略后使用服务器当前版本，冲突时可保留现有输入供管理员对照。 */
async function load() {
  if (busy.value) return
  busy.value = true
  try { const result = await props.api.fileRetentionPolicy(props.workspaceId); if (live) policy.value = result }
  catch (error) { if (live) message.value = error instanceof Error ? error.message : '保留策略加载失败' }
  finally { if (live) busy.value = false }
}
/** 保存期限和人工清理开关，不触发自动清理或授予正文权限。 */
async function save() {
  if (!policy.value || busy.value) return
  busy.value = true
  message.value = ''
  try {
    const updated = await props.api.updateFileRetentionPolicy(props.workspaceId, { ...policy.value })
    if (live) { policy.value = updated; message.value = '保留策略已保存；版本、清单、反馈和审计引用保护继续生效。' }
  } catch (error) { if (live) message.value = error instanceof Error ? error.message : '保留策略保存失败，请刷新后重试' }
  finally { if (live) busy.value = false }
}
</script>
<template>
  <form class="panel form-stack" @submit.prevent="save">
    <h2>文件保留策略</h2>
    <p class="muted">默认保留三十天并关闭物理清理。期限从创建和最近归档的较晚时刻起算，每天为二十四小时，范围为 1–36500 天。此配置不执行自动删除，已有引用不能通过配置解除。</p>
    <p v-if="message" role="status">{{ message }}</p>
    <template v-if="policy">
      <label>最少保留天数<input v-model.number="policy.minimumRetentionDays" type="number" min="1" max="36500" step="1" required :disabled="busy" /></label>
      <label><input v-model="policy.physicalDeletionEnabled" type="checkbox" :disabled="busy" />允许管理员对无任何引用的遗留文件二次确认物理清理</label>
      <button class="primary" type="submit" :disabled="busy">保存保留策略</button>
    </template>
    <button class="secondary" type="button" :disabled="busy" @click="load">刷新保留策略</button>
  </form>
</template>
