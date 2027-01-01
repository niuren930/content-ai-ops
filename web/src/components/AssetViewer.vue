<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, useId, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import type { AssetFile } from '../types/api'
import { fileExtension, formatBytes } from './uploadFiles'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 预览由当前工作空间会话鉴权。 */
  api: PlatformApi
  /** 禁止使用其他空间传入的文件。 */
  workspaceId: string
  /** 当前页的可用封面或当前内容的可用附件。 */
  files: AssetFile[]
  /** 仅复用已加载的小图。 */
  thumbs?: Map<string, string>
  /** 内容库中允许从预览进入所属资产。 */
  catalog?: boolean
  /** 当前原件是否正在下载。 */
  busy: boolean
}>()
const emit = defineEmits<{ download: [file: AssetFile], detail: [assetId: string] }>()
/** 原生模态框负责焦点限制和关闭后的焦点归还。 */
const dialog = ref<HTMLDialogElement>()
/** 关联当前阅读器的键盘提示，避免多个弹框共用同一标识。 */
const shortcutsId = useId()
/** 缩略图导航与当前内容位置。 */
const strip = ref<HTMLElement>()
const index = ref(-1)
const current = computed(() => props.files[index.value])
const loading = ref(false)
const error = ref('')
/** 仅当前文件持有的媒体地址或可转义正文。 */
const src = ref('')
const text = ref('')
const kind = ref<'image' | 'audio' | 'video' | 'pdf' | 'text'>()
/** 图片变换仅在当前文件有效。 */
const scale = ref(1)
const degrees = ref(0)
const offset = ref({ x: 0, y: 0 })
/** 上一张的请求及临时地址随切换立即销毁。 */
let request: AbortController | undefined
/** 按下时的指针及平移起点。 */
let gesture: { x: number, y: number, left: number, top: number } | undefined
/** 说明有损摘录与纯文本截取范围。 */
const note = computed(() => {
  const file = current.value
  if (!file) return ''
  const suffix = fileExtension(file.originalName)
  if (suffix === 'xlsx') return '文字摘录 · 仅首张工作表，不计算公式'
  if (suffix === 'pptx') return '文字摘录 · 最多前 20 页'
  if (suffix === 'docx') return '文字摘录 · 仅显示正文'
  return file.sizeBytes > 128 * 1024 ? '仅显示前 128 KiB' : ''
})

/** 恢复适应窗口的图片状态。 */
function fit() {
  scale.value = 1
  degrees.value = 0
  offset.value = { x: 0, y: 0 }
  gesture = undefined
}

/** 关闭、翻页、离开空间均取消请求并移除媒体源。 */
function release() {
  request?.abort()
  request = undefined
  const player = dialog.value?.querySelector<HTMLMediaElement>('audio,video')
  if (player) {
    player.pause()
    player.removeAttribute('src')
    player.load()
  }
  if (src.value.startsWith('blob:')) URL.revokeObjectURL(src.value.split('#')[0]!)
  src.value = text.value = error.value = ''
  loading.value = false
  kind.value = undefined
  fit()
}

/** 拒绝跨空间和扫描中附件，入口与翻页共用检查。 */
function eligible(file?: AssetFile) {
  return !!file && file.workspaceId === props.workspaceId && file.securityStatus === 'CLEAN'
    && (file.lifecycleStatus ?? 'ACTIVE') === 'ACTIVE'
}

/** 不接受响应中携带的网页或可执行格式，纯文本由 Vue 插值转义。 */
async function show(position: number, page?: number) {
  const file = props.files[position]
  if (!file || !eligible(file)) return
  release()
  index.value = position
  loading.value = true
  const job = new AbortController()
  request = job
  // 序列内部翻页以及到达首末页时，避免焦点停留在已禁用的按钮或旧缩略图。
  const origin = document.activeElement
  const fromStrip = strip.value?.contains(origin)
  void nextTick(() => {
    if (job.signal.aborted) return
    const active = strip.value?.querySelector<HTMLButtonElement>('[aria-current=true]')
    if (fromStrip || (origin instanceof HTMLButtonElement && origin.disabled && dialog.value?.contains(origin))) {
      active?.focus({ preventScroll: true })
    }
    active?.scrollIntoView?.({ block: 'nearest', inline: 'center' })
  })
  try {
    if (file.mimeType === 'audio/mpeg' || file.mimeType === 'video/mp4') {
      const url = await props.api.playbackSource(file, job.signal)
      if (job.signal.aborted) return
      src.value = url
      kind.value = file.mimeType === 'audio/mpeg' ? 'audio' : 'video'
      return
    }
    const blob = await props.api.previewAssetFile(props.workspaceId, file.assetId, file.fileId, false, job.signal)
    if (job.signal.aborted) return
    if (!blob.size) throw new Error('文件为空，没有可展示的内容。')
    const mime = blob.type.split(';')[0]!.trim().toLowerCase()
    if (mime === 'text/plain') {
      const content = await readText(blob)
      if (job.signal.aborted) return
      text.value = content
      kind.value = 'text'
    } else {
      if (mime === 'application/pdf') {
        if (!navigator.pdfViewerEnabled) throw new Error('此浏览器没有内置 PDF 阅读器，请下载后查看。')
        const header = await readText(blob.slice(0, 5))
        if (job.signal.aborted) return
        if (header !== '%PDF-') throw new Error('PDF 文件头无效，无法在线预览。')
        kind.value = 'pdf'
      } else if (mime === 'image/png' || mime === 'image/jpeg') kind.value = 'image'
      else throw new Error('此格式暂不支持在线预览，请下载后查看。')
      src.value = URL.createObjectURL(blob)
      // 原生 PDF 阅读器支持页码片段时直接定位，不向服务端携带搜索词。
      if (kind.value === 'pdf' && page && Number.isSafeInteger(page) && page > 0) src.value += '#page=' + page
    }
  } catch (cause) {
    if (!job.signal.aborted) error.value = errorMessageOf(cause, '预览失败，请检查访问权限与文件状态。')
  } finally {
    if (!job.signal.aborted) loading.value = false
  }
}

/** 只接受当前播放器的错误，切换文件、主动关闭时丢弃旧媒体事件。 */
function playbackFailed(event: Event) {
  const player = event.target as HTMLMediaElement
  if (request?.signal.aborted || !src.value || player.getAttribute('src') !== src.value) return
  error.value = '播放中断，请检查网络、文件权限和浏览器解码支持。重新加载会再次核对访问权限。'
}

/** 兼容未实现 Blob.text 的浏览器。 */
function readText(blob: Blob): Promise<string> {
  if (blob.text) return blob.text()
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result ?? ''))
    reader.onerror = () => reject(new Error('文本读取失败'))
    reader.readAsText(blob)
  })
}

/** 同一物理文件可能在多个资产中出现，入口按关联定位。 */
function open(file: AssetFile, page?: number) {
  const position = props.files.findIndex(item => item.assetId === file.assetId && item.fileId === file.fileId)
  if (!eligible(props.files[position]) || !dialog.value) return
  if (!dialog.value.open) dialog.value.showModal()
  void show(position, page)
  void nextTick(() => dialog.value?.querySelector<HTMLButtonElement>('.close')?.focus())
}

/** 原生 Esc、按钮和路由离开使用同一清理路径。 */
function dismiss() {
  release()
  index.value = -1
  if (dialog.value?.open) dialog.value.close()
}

/** 仅在未变更的当前关联中打开详情。 */
function detail() {
  const id = current.value?.assetId
  dismiss()
  if (id) emit('detail', id)
}

/** 避免触发浏览器自身缩放，限制单图放大范围。 */
function zoom(step: number) {
  scale.value = Math.min(4, Math.max(0.5, scale.value + step))
  if (scale.value <= 1) offset.value = { x: 0, y: 0 }
}

/** 视频、音频控件保留方向键，其他区域可用方向键翻页。 */
function keydown(event: KeyboardEvent) {
  if (event.altKey || event.ctrlKey || event.metaKey || event.target instanceof HTMLMediaElement) return
  if (event.key === 'Home' && strip.value?.contains(event.target as Node)) void show(0)
  else if (event.key === 'End' && strip.value?.contains(event.target as Node)) void show(props.files.length - 1)
  else if (event.key === 'ArrowLeft') void show(index.value - 1)
  else if (event.key === 'ArrowRight') void show(index.value + 1)
  else if (kind.value === 'image' && ['+', '=', '-'].includes(event.key)) zoom(event.key === '-' ? -0.25 : 0.25)
  else if (kind.value === 'image' && event.key === '0') fit()
  else return
  event.preventDefault()
}

/** 原比例左右滑动翻页，放大后拖动画布。 */
function start(event: PointerEvent) {
  if (!event.isPrimary) return
  gesture = { x: event.clientX, y: event.clientY, left: offset.value.x, top: offset.value.y }
  ;(event.currentTarget as HTMLElement).setPointerCapture(event.pointerId)
}

/** 拖动时保持图片中心可找回。 */
function move(event: PointerEvent) {
  if (!gesture || scale.value <= 1) return
  const limit = (n: number, size: number) => Math.max(-size, Math.min(size, n))
  offset.value = { x: limit(gesture.left + event.clientX - gesture.x, innerWidth * scale.value / 2),
    y: limit(gesture.top + event.clientY - gesture.y, innerHeight * scale.value / 2) }
}

/** 仅识别方向明确的横向手势。 */
function end(event: PointerEvent) {
  if (!gesture) return
  const dx = event.clientX - gesture.x
  const dy = event.clientY - gesture.y
  gesture = undefined
  if (scale.value <= 1 && Math.abs(dx) > Math.max(55, 1.6 * Math.abs(dy))) void show(index.value + (dx > 0 ? -1 : 1))
}

/** 数据被刷新、权限撤回或列表改变时禁止继续展示旧附件。 */
watch([() => props.workspaceId, () => props.files, () => props.files.map(eligible)], dismiss)
onBeforeUnmount(release)
defineExpose({ open })
</script>

<template>
  <dialog ref="dialog" class="preview-dialog" aria-label="资产文件预览" @close="!dialog?.open && dismiss()" @keydown="keydown">
    <div v-if="current" class="viewer">
      <header>
        <div class="filename">
          <h2 :title="current.originalName">{{ current.originalName }}</h2>
          <small>{{ fileExtension(current.originalName).toUpperCase() }} · {{ formatBytes(current.sizeBytes) }}<template v-if="kind === 'audio' || kind === 'video'"> · 分段播放</template></small>
        </div>
        <button v-if="catalog" type="button" aria-label="查看内容详情" @click="detail"><UiIcon name="file" /><span>详情</span></button>
        <button type="button" aria-label="下载原件" :disabled="busy" @click="emit('download', current)"><UiIcon name="download" /><span>{{ busy ? '下载中' : '下载原件' }}</span></button>
        <button class="close" type="button" aria-label="关闭预览" autofocus @click="dismiss"><UiIcon name="close" /></button>
      </header>
      <div class="stage" :aria-busy="loading">
        <div v-if="loading" role="status">正在读取预览…</div>
        <div v-else-if="error" class="failure" role="alert">{{ error }}<button type="button" @click="show(index)">重新加载</button></div>
        <div v-else-if="kind === 'image'" class="canvas" :class="{ zoomed: scale > 1, sideways: degrees % 180 !== 0 }" @pointerdown="start"
          @pointermove="move" @pointerup="end" @pointercancel="gesture = undefined" @dblclick="scale === 1 ? zoom(1) : fit()">
          <img :key="src" :src="src" :alt="current.originalName" draggable="false"
            :style="{ transform: 'translate(' + offset.x + 'px,' + offset.y + 'px) rotate(' + degrees + 'deg) scale(' + scale + ')' }"
            @error="error = '图片解析失败，请检查文件是否完整。'" />
        </div>
        <video v-else-if="kind === 'video'" :aria-label="current.originalName" :key="src" :src="src" controls playsinline preload="metadata" @error="playbackFailed" />
        <section v-else-if="kind === 'audio'" class="sound"><UiIcon name="file" /><h2>{{ current.originalName }}</h2>
          <audio :aria-label="current.originalName" :key="src" :src="src" controls preload="metadata" @error="playbackFailed" /></section>
        <object v-else-if="kind === 'pdf'" :key="src" type="application/pdf" :data="src" aria-label="PDF 文件内容">请使用本地阅读器打开此 PDF。</object>
        <article v-else-if="kind === 'text'" :key="current.fileId" class="paper" :aria-label="current.originalName" tabindex="0">
          <p v-if="note">{{ note }}{{ text.length >= 64000 && current.mimeType.startsWith('application/vnd.openxmlformats') ? ' · 最多显示 64,000 个字符' : '' }}</p><pre>{{ text }}</pre>
        </article>
        <div v-if="kind === 'image' && !error" class="zoom">
          <button aria-label="缩小" :disabled="scale <= 0.5" @click="zoom(-0.25)"><UiIcon name="minus" /></button>
          <button aria-label="恢复原始视图" @click="fit">{{ Math.round(scale * 100) }}%</button>
          <button aria-label="放大" :disabled="scale >= 4" @click="zoom(0.25)"><UiIcon name="plus" /></button>
          <button aria-label="顺时针旋转" @click="degrees = (degrees + 90) % 360"><UiIcon name="rotate" /></button>
          <button aria-label="适应窗口" @click="fit"><UiIcon name="fit" /></button>
        </div>
      </div>
      <footer v-if="files.length > 1">
        <button aria-label="上一份" :disabled="index === 0" @click="show(index - 1)"><UiIcon name="left" /></button>
        <nav ref="strip" aria-label="预览序列">
          <span class="sr-only" :id="shortcutsId">左右方向键切换文件，Home 和 End 跳到首尾。</span>
          <button v-for="(file, i) in files" :key="file.assetId + file.fileId" :aria-current="i === index" :tabindex="i === index ? 0 : -1" :aria-describedby="shortcutsId" :title="file.originalName"
            :aria-label="'预览 ' + (i + 1) + ' ' + file.originalName" @click="show(i)">
            <img v-if="thumbs?.get(file.fileId)" alt="" :src="thumbs.get(file.fileId)" />
            <span v-else>{{ fileExtension(file.originalName).toUpperCase() || i + 1 }}</span>
          </button>
        </nav>
        <span aria-live="polite" aria-atomic="true"><span class="sr-only">{{ current.originalName }}，</span>{{ index + 1 }} / {{ files.length }}</span>
        <button aria-label="下一份" :disabled="index === files.length - 1" @click="show(index + 1)"><UiIcon name="right" /></button>
      </footer>
    </div>
  </dialog>
</template>

<style scoped>
.preview-dialog { position: fixed; inset: 0; width: 100%; max-width: none; height: 100dvh; max-height: none; background: #171923; color: #f5f6fc; margin: 0; padding: 0; border: 0; border-radius: 0; overscroll-behavior: contain; }
.preview-dialog::backdrop { background: #141520; }
:global(html:has(.preview-dialog[open])) { overflow: hidden; }
.viewer { display: grid; grid-template-columns: minmax(0, 1fr); grid-template-rows: auto minmax(0, 1fr) auto; height: 100%; }
header, footer, .zoom, nav, button { display: flex; align-items: center; gap: 8px; }
header { padding: 14px clamp(12px, 3vw, 38px); border-bottom: 1px solid #ffffff1a; }
.filename { flex: 1; min-width: 0; }
h2 { color: inherit; font-size: 16px; white-space: nowrap; text-overflow: ellipsis; overflow: hidden; }
small { display: block; color: #b9bdcd; margin-top: 5px; }
button { padding: 9px; background: transparent; color: inherit; border: 0; border-radius: 8px; font-size: 13px; min-height: 38px; justify-content: center; }
button:hover:enabled, .failure button { background: #ffffff18; }
button:focus-visible { outline: 2px solid #b4b6ff; }
button:disabled { opacity: .35; }
.close { margin-left: 8px; background: #ffffff10; }
.stage { display: grid; place-items: center; position: relative; min-width: 0; min-height: 0; overflow: hidden; padding: 0; background: #10121b; }
.canvas { container-type: size; grid-template: minmax(0, 1fr) / minmax(0, 1fr); position: absolute; inset: 0; overflow: hidden; display: grid; place-items: center; touch-action: none; cursor: zoom-in; }
.canvas.sideways img { max-width: 100cqh; max-height: 100cqw; }
.canvas.zoomed { cursor: grab; }
.canvas img { max-width: 100%; max-height: 100%; min-width: 0; min-height: 0; user-select: none; object-fit: contain; }
video, object { position: absolute; inset: 0; width: 100%; height: 100%; background: #0e1017; }
.sound, .failure { max-width: min(90vw, 540px); text-align: center; overflow-wrap: anywhere; }
.sound > .ui-icon { width: 58px; height: 58px; color: #babaf0; margin: 0 auto 22px; }
audio { width: min(420px, 86vw); margin-top: 20px; }
.failure button { margin: 14px auto 0; }
.paper { position: absolute; inset: 12px 0; margin-inline: auto; width: min(920px, 96%); overflow: auto; background: #fdfdff; color: #242733; padding: clamp(20px, 5vw, 70px); border-radius: 6px; }
.paper p { color: #646980; padding-bottom: 15px; margin-bottom: 24px; border-bottom: 1px solid #dedfea; font-size: 13px; }
pre { font-size: 16px; font-family: inherit; line-height: 1.9; white-space: pre-wrap; overflow-wrap: anywhere; tab-size: 8; margin: 0; }
.zoom { position: absolute; bottom: 18px; background: #242735ee; padding: 3px 6px; border: 1px solid #ffffff20; border-radius: 12px; gap: 0; }
footer { justify-content: center; padding: 10px 14px max(10px, env(safe-area-inset-bottom)); font-size: 13px; font-variant-numeric: tabular-nums; }
footer > span { white-space: nowrap; }
nav { overflow-x: auto; max-width: min(58vw, 720px); padding: 5px; }
nav button { width: 60px; height: 44px; background: #303346; flex: none; padding: 2px; border: 2px solid transparent; font-size: 11px; overflow: hidden; }
nav img { width: 100%; height: 100%; border-radius: 4px; object-fit: cover; }
nav button[aria-current=true] { border-color: #b6b4ff; }
@media(max-width: 600px) {
  header { gap: 2px; padding: 10px; }
  header button span { display: none; }
  h2 { font-size: 14px; }
  .close { margin-left: 0; }
  footer { gap: 4px; padding-inline: 6px; }
  nav { min-width: 0; max-width: max(0px, calc(100vw - 165px)); }
  .filename h2 { white-space: normal; overflow-wrap: anywhere; max-height: 3em; overflow-y: auto; }
  .zoom { gap: 0; max-width: 100%; }
  .zoom button { min-width: 0; padding-inline: 7px; }
}
</style>
