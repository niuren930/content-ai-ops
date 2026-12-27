<script setup lang="ts">
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf } from '../api/feedback'
import { onMounted, onBeforeUnmount, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { WorkspaceUploadPolicy } from '../types/api'
const props = defineProps<{ api: PlatformApi; workspaceId: string }>()
const policy = ref<WorkspaceUploadPolicy | null>(null)
const extensions = ref('')
const busy = ref(false)
const message = ref('')
/** 成功结果独立播报，不能将保存冲突展示为成功。 */
const notice = ref('')
let live = true
onBeforeUnmount(() => { live = false })
onMounted(() => { void load() })
/** 显式读取最新上传限制，加载失败与保存冲突都有恢复入口。 */
async function load() {
  if (busy.value) return
  busy.value = true
  message.value = ''; notice.value = ''
  try {
    const value = await props.api.uploadPolicy(props.workspaceId)
    if (!live) return
    policy.value = value
    extensions.value = value.allowedExtensions.join(', ')
  } catch (error) { if (live) message.value = errorMessageOf(error, '上传限制加载失败') }
  finally { if (live) busy.value = false }
}
/** 配置与角色权限分开保存，服务端重新校验管理员与版本。 */
async function save() {
  if (!policy.value || busy.value) return
  busy.value = true
  message.value = ''; notice.value = ''
  try {
    const updated = await props.api.updateUploadPolicy(props.workspaceId, { ...policy.value, allowedExtensions: extensions.value.split(',').map(value => value.trim()).filter(Boolean) })
    if (live) { policy.value = updated; notice.value = '上传限制已更新，后续上传立即按新限制校验。' }
  } catch (error) { if (live) message.value = errorMessageOf(error, '保存失败，请刷新重试') }
  finally { if (live) busy.value = false }
}
</script>
<template>
  <form class="panel form-stack" @submit.prevent="save">
    <h2>空间上传限制</h2>
    <p class="muted">容量单位为字节，设置不能超过部署上限。修改限制不会删除既有文件，也不会授予正文权限。</p>
    <RequestFeedback :error="message" :notice="notice" :pending="busy" reload-label="重新读取当前状态" @reload="load()" />
    <template v-if="policy">
      <label>允许扩展名<input v-model="extensions" required placeholder="pdf, txt, png" :disabled="busy" /></label>
      <label>单文件字节上限<input v-model.number="policy.maxFileSizeBytes" type="number" min="1" required :disabled="busy" /></label>
      <label>空间存储配额字节数<input v-model.number="policy.workspaceQuotaBytes" type="number" min="1" required :disabled="busy" /></label>
      <button class="primary" :disabled="busy" type="submit">保存上传限制</button>
    </template>
    <button class="secondary" type="button" :disabled="busy" @click="load()">刷新上传限制</button>
  </form>
</template>
