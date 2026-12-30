<script setup lang="ts">
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf } from '../api/feedback'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { FileRetentionPolicy } from '../types/api'
const props = defineProps<{ api: PlatformApi; workspaceId: string }>()
const policy = ref<FileRetentionPolicy | null>(null)
/** 仅从关闭改为允许时需要确认，读取与保存后以服务端回执为准。 */
const original = ref(false)
const confirmed = ref(false)
const enabling = computed(() => !original.value && policy.value?.physicalDeletionEnabled)
const busy = ref(false)
/** 同步策略及确认状态，避免沿用上次授权的勾选。 */
function apply(result: FileRetentionPolicy) {
  original.value = result.physicalDeletionEnabled
  confirmed.value = false
  policy.value = { ...result }
}
const message = ref('')
/** 成功结果独立播报，不能将保存冲突展示为成功。 */
const notice = ref('')
let live = true
onBeforeUnmount(() => { live = false })
onMounted(() => { void load() })
/** 刷新策略后使用服务器当前版本，冲突时可保留现有输入供管理员对照。 */
async function load() {
  if (busy.value) return
  busy.value = true
  message.value = ''; notice.value = ''
  try { const result = await props.api.fileRetentionPolicy(props.workspaceId); if (live) apply(result) }
  catch (error) { if (live) message.value = errorMessageOf(error, '保留策略加载失败') }
  finally { if (live) busy.value = false }
}
/** 保存期限和人工清理开关，不触发自动清理或授予正文权限。 */
async function save() {
  if (!policy.value || busy.value || (enabling.value && !confirmed.value) || !Number.isInteger(policy.value.minimumRetentionDays) || policy.value.minimumRetentionDays < 1 || policy.value.minimumRetentionDays > 36500) return
  busy.value = true
  message.value = ''; notice.value = ''
  try {
    const updated = await props.api.updateFileRetentionPolicy(props.workspaceId, { ...policy.value })
    if (live) { apply(updated); notice.value = '保留策略已保存，版本、清单、反馈和审计引用保护继续生效。' }
  } catch (error) { if (live) message.value = errorMessageOf(error, '保留策略保存失败，请刷新后重试') }
  finally { if (live) busy.value = false }
}
</script>
<template>
  <form class="panel form-stack" :aria-busy="busy" @submit.prevent="save">
    <div class="policy-heading"><h2>文件保留策略</h2><span v-if="policy" class="muted">{{ policy.lockVersion ? '策略版本 ' + policy.lockVersion : '使用默认策略' }}</span></div>
    <RequestFeedback :error="message" :notice="notice" :pending="busy" reload-label="重新读取当前状态" @reload="load()" />
    <p v-if="!policy && busy" role="status">正在读取保留策略…</p>
    <template v-if="policy">
      <div>
        <label>最少保留天数<input v-model.number="policy.minimumRetentionDays" type="number" min="1" max="36500" step="1" required :disabled="busy" /></label>
        <p class="muted">默认 30 天，允许 1 至 36500 天。以创建和最近归档中较晚的时间起算，每天为 24 小时。</p>
      </div>
      <div class="rule">
        <label><input v-model="policy.physicalDeletionEnabled" type="checkbox" :disabled="busy" @change="confirmed = false" />允许手动物理清理</label>
        <p class="muted">仅适用于保留期已满且无引用的遗留文件。管理员还需有文件写入权限并单独确认清理，保存策略不会自动删除文件。</p>
        <label v-if="enabling" class="warning"><input v-model="confirmed" type="checkbox" :disabled="busy" />我已了解物理删除无法恢复，确认开启清理权限</label>
      </div>
    </template>
    <div class="actions">
      <button v-if="policy" class="primary" type="submit" :disabled="busy || (enabling && !confirmed)">保存保留策略</button>
      <button class="secondary" type="button" :disabled="busy" @click="load">刷新保留策略</button>
    </div>
  </form>
</template>

<style scoped>
input[type=number] { max-width: 320px; margin-bottom: 8px; }
</style>
