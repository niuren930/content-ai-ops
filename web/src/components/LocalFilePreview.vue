<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import { fileExtension, formatBytes } from './uploadFiles'
import { errorMessageOf } from '../api/feedback'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 本地预览使用用户主动选择的文件。 */
  file?: File
  /** 远程稿件每次打开都通过受保护的文件接口重新鉴权。 */
  loadFile?: () => Promise<File>
  /** 读取远程文件之前展示的稿件附件名称。 */
  label?: string
  /** 区分资产文件与制作稿件，复用同一受控预览。 */
  assetFile?: boolean
}>()

/** 仅允许被动媒体格式，富文本和标记语言始终作为纯文本显示。 */
const mediaTypes: Record<string, string> = {
  jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', gif: 'image/gif',
  mp3: 'audio/mpeg', wav: 'audio/wav', mp4: 'video/mp4', webm: 'video/webm',
}
const remote = shallowRef<File>()
const file = computed(() => props.file ?? remote.value)
const requestError = ref('')
let sequence = 0
const extension = computed(() => fileExtension(file.value?.name ?? ''))
const media = computed(() => Object.hasOwn(mediaTypes, extension.value) ? mediaTypes[extension.value] : undefined)
/** 只在浏览器声明支持内置阅读器时嵌入 PDF，不调用外部文档服务。 */
const pdf = computed(() => extension.value === 'pdf' && navigator.pdfViewerEnabled)
const plain = computed(() => ['txt', 'md', 'csv', 'json', 'log', 'tsv'].includes(extension.value))
const dialog = ref<HTMLDialogElement | null>(null)
const url = ref('')
const text = ref('')
const failed = ref(false)
const textLimit = 32 * 1024
let reader: FileReader | undefined

/** 关闭和切换页面都释放临时地址，避免视频继续播放或旧文本覆盖新文件。 */
function release() {
  sequence++
  remote.value = undefined
  requestError.value = ''
  reader?.abort()
  reader = undefined
  if (url.value) URL.revokeObjectURL(url.value)
  url.value = ''
  text.value = ''
  failed.value = false
}

/** 每次显式打开时读取，关闭后丢弃迟到响应和已读取内容。 */
async function open() {
  release()
  dialog.value?.showModal()
  const currentSequence = sequence
  if (props.loadFile) {
    try {
      const loaded = await props.loadFile()
      if (currentSequence !== sequence) return
      remote.value = loaded
    } catch (cause) {
      if (currentSequence === sequence) requestError.value = errorMessageOf(cause, '无法读取文件，请检查权限和安全扫描状态')
      return
    }
  }
  const source = file.value
  if (!source?.size) return
  try {
    if (plain.value || pdf.value) {
      const current = new FileReader()
      reader = current
      current.onload = () => {
        if (reader !== current) return
        const content = String(current.result ?? '')
        if (plain.value) text.value = content
        else if (content === '%PDF-') {
          try { url.value = URL.createObjectURL(source.slice(0, source.size, 'application/pdf')) }
          catch { failed.value = true }
        } else failed.value = true
      }
      current.onerror = () => { if (reader === current) failed.value = true }
      current.readAsText(source.slice(0, pdf.value ? 5 : textLimit))
    } else if (media.value) {
      url.value = URL.createObjectURL(source.slice(0, source.size, media.value))
    }
  } catch { failed.value = true }
}

onBeforeUnmount(release)
</script>

<template>
  <button type="button" class="quiet preview-link" :aria-label="'预览 ' + (label || file?.name)" @click="open">
    <UiIcon name="eye" />预览
  </button>
  <dialog ref="dialog" class="preview-dialog" :aria-label="assetFile ? '资产文件预览' : loadFile ? '稿件文件预览' : '本地文件预览'" @close="release">
    <header>
      <div>
        <h2>{{ label || file?.name }}</h2>
        <span v-if="file" class="muted">{{ assetFile ? '资产预览' : loadFile ? '稿件预览' : '本地预览' }} · {{ formatBytes(file.size) }} · {{ file.type || extension.toUpperCase() || '未知格式' }}</span>
      </div>
      <button type="button" class="secondary" autofocus @click="dialog?.close()">关闭</button>
    </header>
    <div class="preview-body">
      <p v-if="requestError" role="alert">{{ requestError }}</p>
      <p v-else-if="!file" role="status">{{ assetFile ? '正在读取文件…' : '正在读取稿件…' }}</p>
      <p v-else-if="!file.size">文件为空，请重新选择。</p>
      <p v-else-if="failed" role="alert">无法读取预览，请检查文件是否完整或使用本地应用打开。</p>
      <template v-else-if="plain">
        <p v-if="file.size > textLimit" class="muted">仅显示开头 {{ formatBytes(textLimit) }} 的内容</p>
        <pre>{{ text }}</pre>
      </template>
      <template v-else-if="pdf">
        <object v-if="url" type="application/pdf" :data="url" aria-label="PDF 文件内容">
          <p>浏览器无法显示此 PDF，请用本地阅读器打开。</p>
        </object>
        <p v-else role="status">正在读取 PDF…</p>
      </template>
      <img v-else-if="url && media?.startsWith('image/')" :src="url" :alt="file.name" @error="failed = true" />
      <video v-else-if="url && media?.startsWith('video/')" :src="url" controls playsinline preload="metadata" @error="failed = true" />
      <audio v-else-if="url" :src="url" controls preload="metadata" @error="failed = true" />
      <div v-else class="empty-state">
        <UiIcon name="file" />
        <strong>此格式仅显示文件信息</strong>
        <span v-if="!loadFile">最后修改于 {{ new Date(file.lastModified).toLocaleString() }}</span>
      </div>
    </div>
  </dialog>
</template>

<style scoped>
.preview-link { white-space: nowrap; flex: none; }
.preview-dialog { width: min(720px, 93vw); max-height: 86dvh; padding: 0; border: 0; border-radius: 14px; color: var(--ink); box-shadow: 0 18px 72px #20212b2b; white-space: normal; text-align: left; }
.preview-dialog::backdrop { background: #16172a66; }
header { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 16px 20px; border-bottom: 1px solid var(--line); }
header div { min-width: 0; overflow-wrap: anywhere; }
header button { flex: none; }
.muted { font-size: 13px; }
.preview-body { padding: 20px; max-height: 62dvh; overflow: auto; }
pre { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; font-size: 14px; line-height: 1.8; }
object { display: block; width: 100%; height: 54dvh; }
img, video, audio { display: block; margin: auto; max-width: 100%; max-height: 55dvh; }
</style>
