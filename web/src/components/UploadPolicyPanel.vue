<script setup lang="ts">
import RequestFeedback from './RequestFeedback.vue'
import { errorMessageOf } from '../api/feedback'
import CapacityInput from './CapacityInput.vue'
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { WorkspaceUploadPolicy } from '../types/api'
const props = defineProps<{ api: PlatformApi; workspaceId: string }>()
const policy = ref<WorkspaceUploadPolicy | null>(null)
const extensions = ref('')
/** 匹配服务端的扩展名规范，提前标出通配符和路径。 */
const types = computed(() => [...new Set(extensions.value.split(/[,，]/).map(item => item.trim().toLowerCase().replace(/^\./, '')).filter(Boolean))])
const invalid = computed(() => types.value.filter(item => !/^[a-z0-9]{1,16}$/.test(item)))
const valid = computed(() => policy.value && types.value.length && !invalid.value.length &&
  [policy.value.maxFileSizeBytes, policy.value.workspaceQuotaBytes].every(value => Number.isSafeInteger(value) && value > 0))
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
  if (!policy.value || busy.value || !valid.value) return
  busy.value = true
  message.value = ''; notice.value = ''
  try {
    const updated = await props.api.updateUploadPolicy(props.workspaceId, { ...policy.value, allowedExtensions: types.value })
    if (live) {
      policy.value = updated
      extensions.value = updated.allowedExtensions.join(', ')
      notice.value = '上传限制已更新，后续上传立即按新限制校验。'
    }
  } catch (error) { if (live) message.value = errorMessageOf(error, '保存失败，请刷新重试') }
  finally { if (live) busy.value = false }
}
</script>
<template>
  <form class="panel form-stack" :aria-busy="busy" @submit.prevent="save">
    <div class="policy-heading"><h2>空间上传限制</h2><span v-if="policy" class="muted">{{ policy.lockVersion ? '策略版本 ' + policy.lockVersion : '使用部署默认值' }}</span></div>
    <RequestFeedback :error="message" :notice="notice" :pending="busy" reload-label="重新读取当前状态" @reload="load()" />
    <p v-if="!policy && busy" role="status">正在读取上传限制…</p>
    <template v-if="policy">
      <div>
        <label>允许扩展名<input v-model="extensions" required placeholder="pdf, txt, png" :disabled="busy" /></label>
        <div class="extensions">
          <span v-for="item in types" :key="item" class="status-tag" :class="invalid.includes(item) ? 'danger' : 'info'">{{ item }}</span>
        </div>
        <p v-if="invalid.length || !types.length" class="notice" role="alert">请填写有效扩展名，每项限 1 至 16 个英文字母或数字。</p>
        <p v-else class="muted">使用逗号分隔，自动去重并转为小写。</p>
      </div>
      <div class="config-grid">
        <CapacityInput v-model="policy.maxFileSizeBytes" label="单文件上限" :busy="busy" />
        <CapacityInput v-model="policy.workspaceQuotaBytes" label="空间存储配额" :busy="busy" />
      </div>
      <div class="rule">
        <strong>生效范围</strong>
        <p class="muted">容量按 1024 进位，文件类型和容量不能超出部署限制。新配置只影响后续上传，不删除已有文件，也不改变成员权限。</p>
      </div>
    </template>
    <div class="actions">
      <button v-if="policy" class="primary" :disabled="busy || !valid" type="submit">保存上传限制</button>
      <button class="secondary" type="button" :disabled="busy" @click="load()">刷新上传限制</button>
    </div>
  </form>
</template>

<style scoped>
.extensions { display: flex; flex-wrap: wrap; gap: 6px; margin: 10px 0; }
</style>
