<script setup lang="ts">
import { computed, inject, ref } from 'vue'
import { routerKey } from 'vue-router'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 链接只包含空间和资产标识，不携带令牌、查询参数或文件地址。 */
  workspaceId: string
  /** 已获准查看的资产标识。 */
  assetId: string
  /** 在本地确认分享对象，避免将内部标题发送至外部应用。 */
  title: string
  /** 紧凑列表只展示图标，保留完整读屏标签。 */
  compact?: boolean
}>()
const router = inject(routerKey, null)
const dialog = ref<HTMLDialogElement>()
const input = ref<HTMLInputElement>()
/** 手动复制兜底和成功提示。 */
const notice = ref('')
const nativeAvailable = typeof navigator.share === 'function'
/** 使用应用部署路径及正式详情路由，链接本身不改变访问权限。 */
const link = computed(() => {
  const params = { workspaceId: props.workspaceId, assetId: props.assetId }
  if (!router || !params.workspaceId || !params.assetId) return ''
  return new URL(router.resolve({ name: 'asset-detail', params }).href, window.location.origin).href
})

/** 每次打开均重置过期回执。 */
function open() {
  notice.value = ''
  dialog.value?.showModal()
}

/** 浏览器拒绝剪贴板时选中完整地址，允许用户手动复制。 */
async function copy() {
  try {
    await navigator.clipboard.writeText(link.value)
    notice.value = '已复制空间内链接'
  } catch {
    input.value?.focus()
    input.value?.select()
    notice.value = '浏览器未允许自动复制，已选中链接，请手动复制。'
  }
}

/** 系统分享只交付详情地址，取消不算发送成功。 */
async function share() {
  notice.value = ''
  try {
    await navigator.share({ url: link.value })
  } catch (error) {
    if (!(error instanceof Error && error.name === 'AbortError')) notice.value = '系统分享不可用，请复制链接。'
  }
}
</script>

<template>
  <button v-if="link" class="quiet share-trigger" type="button" :aria-label="'分享 ' + title" title="分享空间内链接" @click="open">
    <UiIcon name="share" /><template v-if="!compact">分享</template>
  </button>
  <dialog v-if="link" ref="dialog" aria-label="分享资产" class="asset-dialog">
    <h2>分享空间内链接</h2>
    <strong>{{ title }}</strong>
    <p class="muted">仅已获授权的空间成员登录后可查看。链接指向当前资产，不会公开文件或授予权限。</p>
    <input ref="input" aria-label="空间内链接" :value="link" readonly @focus="input?.select()" />
    <p v-if="notice" role="status">{{ notice }}</p>
    <footer>
      <button type="button" class="secondary" @click="dialog?.close()">关闭</button>
      <button v-if="nativeAvailable" type="button" class="secondary" @click="share">系统分享</button>
      <button type="button" class="primary" autofocus @click="copy">复制链接</button>
    </footer>
  </dialog>
</template>

<style>
.asset-dialog { width: min(460px, 92vw); color: var(--ink); background: var(--paper); border: none; border-radius: 16px; padding: 24px; box-shadow: 0 18px 72px #20212b2b; white-space: normal; text-align: left; overflow-wrap: anywhere; font-size: 14px; }
.asset-dialog::backdrop { background: #16172a66; }
.asset-dialog h2 { margin-bottom: 18px; font-size: 19px; }
.asset-dialog p { font-size: 13px; margin: 10px 0; }
.asset-dialog footer { margin-top: 20px; display: flex; align-items: center; justify-content: flex-end; flex-wrap: wrap; gap: 10px; }
.asset-dialog input[readonly] { font-size: 13px; background: var(--soft); }
.asset-dialog [role=status] { color: var(--accent); }
.asset-dialog [role=alert] { color: #a43929; }
</style>
