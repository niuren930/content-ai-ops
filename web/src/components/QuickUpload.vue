<script setup lang="ts">
import { ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { WorkspacePermission } from '../types/api'
import UiIcon from './UiIcon.vue'
import UploadsPanel from './UploadsPanel.vue'

defineProps<{
  /** 当前空间的鉴权接口。 */
  api: PlatformApi
  /** 空间切换时由外层重建，旧任务不会进入新空间。 */
  workspaceId: string
  /** 传给上传流程再次核对当前权限。 */
  permissions: WorkspacePermission[]
  /** 从个人目录发起时，登记成功后再尝试归类。 */
  folder?: import('../types/api').AssetFolder
}>()
const emit = defineEmits<{ changed: []; openAsset: [id: string]; showQueue: [] }>()
const dialog = ref<HTMLDialogElement>()
/** 按需挂载上传流程，未打开时不读取上传策略。 */
const opened = ref(false)
/** 传输和登记期间防止意外收起。 */
const working = ref(false)

/** 只在用户主动操作后请求策略。 */
function open() {
  opened.value = true
  dialog.value?.showModal()
}
</script>

<template>
  <button class="primary" type="button" @click="open"><UiIcon name="uploads" />快速上传</button>
  <dialog ref="dialog" class="quick-upload" aria-label="快速上传" @cancel="working && $event.preventDefault()" @close="opened = false">
    <header>
      <h2>快速上传</h2>
      <button type="button" class="secondary" :disabled="working" @click="dialog?.close()">关闭</button>
    </header>
    <p class="muted">每个新文件生成一份草稿。安全扫描通过后可预览和下载，不会自动发布。</p>
    <p v-if="folder" class="muted">本次新建的草稿将放入{{ folder.id.startsWith('team:') ? '团队目录' : '我的文件夹' }}「{{ folder.name }}」。</p>
    <UploadsPanel v-if="opened" :folder-id="folder?.id" quick :api="api" :workspace-id="workspaceId" :permissions="permissions" :assets="[]"
      @working="working = $event" @changed="emit('changed')" @open-asset="dialog?.close(); emit('openAsset', $event)" @show-queue="dialog?.close(); emit('showQueue')" />
  </dialog>
</template>

<style scoped>
.quick-upload { width: min(800px, 94vw); max-height: 90dvh; padding: clamp(16px, 3vw, 28px); border: 0; border-radius: 16px; background: var(--paper); color: var(--ink); box-shadow: 0 18px 72px #20212b2b; }
.quick-upload::backdrop { background: #16172a66; }
.quick-upload header { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.quick-upload h2 { font-size: 20px; }
.quick-upload > p { font-size: 13px; margin: 6px 0 18px; }
.quick-upload :deep(.page-section) { margin: 0; padding: 0; }
</style>
