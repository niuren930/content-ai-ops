<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import type { Asset } from '../types/api'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import UiIcon from './UiIcon.vue'
import AssetShare from './AssetShare.vue'

const props = defineProps<{
  /** 目录或详情已鉴权的资产。 */
  asset: Asset
  /** 当前工作空间，须与目标一致。 */
  workspaceId?: string
  /** 保存标题的服务端接口。 */
  api?: PlatformApi
  /** 具备写入权限时允许尝试改名，创建人范围由服务端校验。 */
  writable?: boolean
  /** 目录内展示紧凑入口。 */
  compact?: boolean
}>()
const emit = defineEmits<{ renamed: [asset: Asset] }>()
const dialog = ref<HTMLDialogElement>()
const input = ref<HTMLInputElement>()
/** 打开时固定原始标题和版本，后台刷新不能悄悄替换提交条件。 */
const original = ref<Asset>()
const draft = ref('')
const saving = ref(false)
const error = ref('')
let live = true
onBeforeUnmount(() => { live = false })
const editable = computed(() => props.api && props.writable && props.asset.status === 'DRAFT'
  && !props.asset.currentVersionId && props.asset.lockVersion != null)

/** 初始选中标题以便键盘快速替换。 */
function edit() {
  if (!editable.value) return
  original.value = { ...props.asset }
  draft.value = props.asset.title
  error.value = ''
  dialog.value?.showModal()
  input.value?.select()
}

/** 失败保留输入，不自动重试，也不以更高版本覆盖其他成员的修改。 */
async function save() {
  const target = original.value
  const title = draft.value.trim()
  if (!editable.value || !props.api || saving.value || target?.lockVersion == null || !title
    || target.id !== props.asset.id || target.workspaceId !== props.workspaceId || title === target.title) return
  saving.value = true
  error.value = ''
  try {
    const result = await props.api.renameAsset(target.workspaceId, target.id, title, target.lockVersion)
    if (!live || target.workspaceId !== props.workspaceId || target.id !== props.asset.id) return
    if (result.id !== target.id || result.workspaceId !== target.workspaceId) throw new Error('资产信息不匹配，请刷新后重试')
    dialog.value?.close()
    emit('renamed', result)
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause, '修改标题失败')
  } finally {
    if (live) saving.value = false
  }
}
</script>

<template>
  <div v-if="asset.workspaceId === workspaceId && asset.status !== 'WITHDRAWN'" class="asset-actions">
    <AssetShare :workspace-id="asset.workspaceId" :asset-id="asset.id" :title="asset.title" :compact="compact" />
    <button v-if="editable" class="quiet edit-title" type="button" :aria-label="'重命名 ' + asset.title" title="重命名草稿" @click="edit">
      <UiIcon name="edit" /><template v-if="!compact">重命名</template>
    </button>
    <dialog v-if="editable" ref="dialog" aria-label="重命名草稿" class="asset-dialog" @cancel="saving && $event.preventDefault()">
      <form @submit.prevent="save">
        <h2>重命名草稿</h2>
        <label>新标题<input ref="input" v-model="draft" maxlength="512" required autofocus :disabled="saving" /></label>
        <p class="muted">仅创建人或运营负责人可改名，原始文件名和版本记录保持不变。</p>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" class="secondary" :disabled="saving" @click="dialog?.close()">取消</button>
          <button type="submit" class="primary" :disabled="saving || !draft.trim() || draft.trim() === original?.title">{{ saving ? '保存中…' : '保存标题' }}</button>
        </footer>
      </form>
    </dialog>
  </div>
</template>

<style scoped>
.asset-actions { display: inline-flex; align-items: center; gap: 4px; }
.asset-actions :deep(.quiet) { min-width: 34px; padding: 6px; }
.asset-actions :deep(.ui-icon) { width: 17px; height: 17px; }
.asset-dialog form { display: block; }
</style>
