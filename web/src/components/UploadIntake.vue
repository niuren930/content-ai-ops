<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue'
import type { WorkspaceUploadPolicy } from '../types/api'
import { fileExtension, formatBytes } from './uploadFiles'
import LocalFilePreview from './LocalFilePreview.vue'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 素材追加选择，CSV 只允许一份并替换旧选择。 */
  csv?: boolean
  /** 传输或解析中冻结输入，防止覆盖正在处理的批次。 */
  disabled: boolean
  /** 当前业务操作选中的本地文件。 */
  files: File[]
  /** 空间策略仅适用于素材上传，CSV 由独立的导入接口解析。 */
  policy?: WorkspaceUploadPolicy | null
}>()
const emit = defineEmits<{
  /** 将完整选择交还父组件，以便继续使用原命令键与重试逻辑。 */
  (event: 'change', files: File[]): void
}>()
/** 同时存在快速上传和导入时，每个选择器只描述自己的限制与风险。 */
const intakeId = useId()
const picker = ref<HTMLInputElement>()
const fileList = ref<HTMLUListElement>()
const dragging = ref(false)
const hint = ref('')
const bytes = computed(() => props.files.reduce((sum, file) => sum + file.size, 0))
/** 每次选择只遍历一次，批量导入时避免逐行查找同名文件。 */
const repeatedNames = computed(() => {
  const seen = new Set<string>()
  const repeated = new Set<string>()
  for (const file of props.files) {
    if (seen.has(file.name)) repeated.add(file.name)
    seen.add(file.name)
  }
  return repeated
})
const accept = computed(() => props.csv ? '.csv,text/csv' : props.policy?.allowedExtensions.map(ext => '.' + ext).join(','))

/** 同名异文可同时提交，只有同一个文件对象才可断定是重复项。 */
function select(files: File[]) {
  hint.value = ''
  if (props.disabled || !files.length) return
  if (props.csv) {
    if (files.length !== 1 || fileExtension(files[0]!.name) !== 'csv' || !files[0]!.size) {
      emit('change', [])
      hint.value = '请选择一份非空的 .csv 文件。'
      return
    }
    emit('change', files)
    return
  }
  const combined = [...new Set([...props.files, ...files])]
  if (combined.length < props.files.length + files.length) hint.value = '已忽略重复选择的文件。'
  emit('change', combined)
}

/** 每次读完清空浏览器输入，允许移除后再次选择同一文件。 */
function pick(event: Event) {
  const input = event.target as HTMLInputElement
  select(Array.from(input.files ?? []))
  input.value = ''
}

/** 仅接收本地文件，拒绝目录、网页链接与传输中的替换。 */
function drop(event: DragEvent) {
  dragging.value = false
  if (props.disabled) return
  const files = Array.from(event.dataTransfer?.files ?? [])
  if (!files.length || Array.from(event.dataTransfer?.items ?? []).some(item => item.webkitGetAsEntry?.()?.isDirectory)) {
    if (props.csv) emit('change', [])
    hint.value = '请拖入文件，暂不支持文件夹或链接。'
    return
  }
  select(files)
}

/** 风险提前提示，用户仍可按原流程交由服务端逐项记录预检结果。 */
function warning(file: File) {
  if (!file.size) return '文件为空，请更换文件'
  if (props.policy && file.size > props.policy.maxFileSizeBytes) return '超过单文件大小上限'
  if (props.policy && !props.policy.allowedExtensions.includes(fileExtension(file.name))) return '此空间不支持该扩展名'
  if (repeatedNames.value.has(file.name)) return '文件名相同，CSV 匹配可能有歧义'
  return ''
}

/** 仅主动移除后移动焦点，传输完成导致的列表清空不抢占焦点。 */
let removedIndex: number | undefined
const cleared = ref(false)
watch(() => props.files, files => {
  cleared.value = !files.length && removedIndex !== undefined
  if (removedIndex === undefined) return
  const target = fileList.value?.querySelectorAll<HTMLButtonElement>('.remove')[Math.min(removedIndex, files.length - 1)]
  removedIndex = undefined
  if (document.activeElement === document.body || fileList.value?.contains(document.activeElement)) {
    (target ?? picker.value)?.focus()
  }
}, { flush: 'post' })

/** 只在重名时添加序号，便于读屏用户区分同名文件。 */
function fileLabel(file: File, index: number) {
  return repeatedNames.value.has(file.name) ? `第 ${index + 1} 项 ${file.name}` : file.name
}

/** 删除或清空选择不会触发上传和任务取消。 */
function remove(index?: number) {
  if (props.disabled) return
  hint.value = ''
  removedIndex = index ?? 0
  emit('change', index === undefined ? [] : props.files.filter((_, i) => i !== index))
}
</script>

<template>
  <div class="intake" :class="{ compact: csv }">
    <label class="upload-drop" :class="{ dragging: dragging && !disabled, disabled }"
      @dragover.prevent="dragging = true" @dragleave="dragging = false" @drop.prevent="drop">
      <UiIcon v-if="csv" name="file" />
      <svg v-else class="tray" viewBox="0 0 120 90" aria-hidden="true" fill="none">
        <ellipse cx="60" cy="79" rx="47" ry="5" fill="#e8e7f8" />
        <path d="M17 36h86l9 27H8Z" fill="#b1abea" />
        <g transform="rotate(-13 50 42)">
          <rect x="26" y="11" width="46" height="56" rx="5" fill="#ffe3c4" stroke="#dfae7c" />
          <path d="M34 24h16m-16 6h22" stroke="#cf945b" stroke-width="2.5" stroke-linecap="round" />
        </g>
        <g transform="rotate(8 70 38)">
          <rect x="43" y="6" width="48" height="59" rx="5" fill="white" stroke="#aaa4ea" stroke-width="1.5" />
          <path d="M67 43V19m-9 9 9-9 9 9" stroke="#6157d2" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round" />
        </g>
        <path d="M8 54h31l8 9h26l8-9h31l-4 19q-1 5-6 5H18q-5 0-6-5Z" fill="#7368de" />
        <path d="M8 54h31l8 9h26l8-9h31" stroke="#5449b4" stroke-linejoin="round" stroke-width="1.5" />
      </svg>
      <span :id="intakeId" class="drop-copy">
        <strong>{{ dragging && !disabled ? '松开以添加文件' : csv ? '拖入 CSV 文件' : '将文件拖到这里' }}</strong>
        <small v-if="csv">UTF-8 编码 · 一次一份</small>
        <small v-else-if="policy">支持多选 · 单文件上限 {{ formatBytes(policy.maxFileSizeBytes) }} · 空间配额 {{ formatBytes(policy.workspaceQuotaBytes) }}</small>
        <small v-if="!csv && policy">{{ policy.allowedExtensions.join(' · ').toUpperCase() || '当前空间未开放可上传格式' }}</small>
      </span>
      <span class="secondary"><UiIcon name="plus" />{{ csv ? '选择 CSV' : files.length ? '继续添加' : '选择文件' }}</span>
      <input ref="picker" type="file" :aria-describedby="intakeId" :class="csv ? 'csv-file-input' : 'file-picker'" :multiple="!csv" :accept="accept"
        :disabled="disabled" :aria-label="csv ? '选择 CSV 导入文件' : '选择待上传文件'" @change="pick" />
    </label>
    <span class="sr-only" role="status" aria-atomic="true">{{ files.length ? '已选择 ' + files.length + ' 个文件 · ' + formatBytes(bytes) : cleared ? '已清空文件选择' : '' }}</span>
    <p v-if="hint" role="alert" class="hint">{{ hint }}</p>
    <template v-if="files.length">
      <div v-if="!csv" class="selection-summary">
        <strong>已选择 {{ files.length }} 个文件 · {{ formatBytes(bytes) }}</strong>
        <button type="button" class="quiet" :disabled="disabled" @click="remove()">全部移除</button>
      </div>
      <ul ref="fileList">
        <li v-for="(file, index) in files" :key="index">
          <UiIcon name="file" />
          <div class="file-meta">
            <strong>{{ file.name }}</strong><small>{{ formatBytes(file.size) }}</small>
            <small v-if="warning(file)" :id="intakeId + '-' + index" class="hint">{{ warning(file) }}</small>
          </div>
          <LocalFilePreview :key="file.name + file.lastModified" :file="file" :label="fileLabel(file, index)" />
          <button type="button" class="quiet remove" :aria-label="'移除 ' + fileLabel(file, index)" :aria-describedby="warning(file) ? intakeId + '-' + index : undefined" :disabled="disabled" @click="remove(index)">移除</button>
        </li>
      </ul>
    </template>
  </div>
</template>

<style scoped>
.intake { min-width: 0; }
.upload-drop { position: relative; display: flex; align-items: center; gap: clamp(15px, 2vw, 28px); padding: 28px clamp(20px, 4vw, 50px); border: 1px dashed #b5b3dd; border-radius: 13px; background: #fafaff; cursor: pointer; }
.upload-drop > :not(input) { pointer-events: none; }
.upload-drop:hover, .upload-drop:focus-within, .upload-drop.dragging { background: #f2f1ff; border-color: var(--accent); }
.upload-drop.dragging, .upload-drop:focus-within { outline: 3px solid #dcd9fc; }
.upload-drop.disabled { opacity: .65; cursor: not-allowed; }
.upload-drop input { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; padding: 0; }
.tray { width: 98px; flex: none; }
.drop-copy { display: grid; gap: 4px; min-width: 0; overflow-wrap: anywhere; }
.drop-copy strong { font-size: 17px; color: var(--ink); }
small { font-size: 12px; color: var(--muted); font-weight: 400; }
.secondary { margin-left: auto; flex: none; color: var(--accent); border-color: #d3d0f2; }
.compact .upload-drop { padding: 16px 18px; gap: 13px; }
.compact .drop-copy strong { font-size: 14px; }
.compact .upload-drop > .ui-icon { color: var(--accent); width: 24px; height: 24px; }
.selection-summary, li { display: flex; align-items: center; gap: 12px; }
.selection-summary { flex-wrap: wrap; justify-content: space-between; margin: 13px 0 5px; }
ul { margin: 6px 0 0; padding: 0; max-height: 294px; overflow: auto; }
li { padding: 9px 4px; border-bottom: 1px solid var(--line); }
li > .ui-icon { color: var(--accent); }
.file-meta { min-width: 0; flex: 1; overflow-wrap: anywhere; }
.file-meta strong { font-weight: 550; margin-right: 9px; }
.hint { display: block; color: #995017; margin: 4px 0; }
.remove { color: var(--muted); flex: none; }
@media (max-width: 720px) {
  .upload-drop { flex-direction: column; text-align: center; padding: 16px 12px; gap: 10px; }
  .tray { width: 72px; }
  .secondary { margin: 0; }
  .compact .upload-drop { flex-direction: row; flex-wrap: wrap; text-align: left; }
  .compact .drop-copy { flex: 1; }
  .compact .upload-drop > .ui-icon, li > .ui-icon { display: none; }
  li { gap: 6px; flex-wrap: wrap; }
  .file-meta { flex-basis: 100%; }
  .remove { margin-left: auto; }
}
</style>
