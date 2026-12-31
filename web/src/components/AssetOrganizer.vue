<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import type { Asset, AssetFolder } from '../types/api'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 当前空间接口。 */
  api: PlatformApi
  /** 个人目录只对当前账号和空间有效。 */
  workspaceId: string
  /** 当前分页已获得读取授权的资产。 */
  items: Asset[]
  /** 列表加载或失败时不允许勾选旧结果。 */
  pending: boolean
}>()
const emit = defineEmits<{ refresh: [] }>()
/** 内置筛选和个人文件夹共享一个目录位置。 */
const scope = defineModel<string>('scope', { required: true })
/** 当前目录快照用于快速上传和新建操作。 */
const folder = defineModel<AssetFolder>('folder')
/** 只有进入整理状态才展示勾选操作。 */
const selecting = defineModel<boolean>('selecting', { required: true })
/** 保留跨页选择，核对时可查看和移除被筛选隐藏的内容。 */
const selected = defineModel<Asset[]>('selected', { required: true })
/** 变更期间锁定列表，防止同一批次重复提交。 */
const saving = defineModel<boolean>('saving', { required: true })
const folders = ref<AssetFolder[]>([])
const expanded = ref(false)
const loaded = ref(false)
const loading = ref(false)
const editing = ref<'create' | 'rename' | 'delete' | ''>('')
const name = ref('')
const destination = ref('')
const error = ref('')
const notice = ref('')
/** 移动成功后允许一键跳到目标，默认保留原目录和检索条件。 */
const movedTo = ref('')
const field = ref<HTMLInputElement>()
const choices = [
  { id: '', name: '全部内容' },
  { id: 'mine', name: '我创建的' },
  { id: 'unfiled', name: '未归类' },
]
let live = true
onBeforeUnmount(() => { live = false })
const locked = computed(() => saving.value || loading.value)
const selectedIds = computed(() => new Set(selected.value.map(item => item.id)))
const missing = computed(() => props.items.filter(item => !selectedIds.value.has(item.id)))
const all = computed(() => props.items.length > 0 && !missing.value.length)
const partial = computed(() => !all.value && missing.value.length < props.items.length)
const target = computed(() => folders.value.find(item => item.id === destination.value))
const canMove = computed(() => selected.value.length && selected.value.length <= 100 && !locked.value &&
  !editing.value && loaded.value && destination.value !== scope.value &&
  (destination.value === 'unfiled' || !!target.value))

/** 进入其他目录时清空尚未提交的选择，搜索、分页和视图切换仍保留。 */
function enter(id: string) {
  if (saving.value) return
  scope.value = id
  folder.value = folders.value.find(item => item.id === id)
  reset()
}

/** 退出整理仅丢弃勾选，不修改实际内容。 */
function reset() {
  selected.value = []
  movedTo.value = ''
  selecting.value = false
  editing.value = destination.value = error.value = notice.value = ''
}

/** 按需读取文件夹，与主目录查询各自处理失败。 */
async function read() {
  if (locked.value) return
  const workspace = props.workspaceId
  loaded.value = false
  loading.value = true
  error.value = ''
  try {
    const data = await props.api.assetFolders(workspace)
    if (!live || workspace !== props.workspaceId) return
    folders.value = data
    loaded.value = true
    if (folder.value) {
      folder.value = data.find(item => item.id === scope.value)
      if (!folder.value) {
        enter('')
        notice.value = '原文件夹已不存在，已返回全部内容。'
      }
    }
    if (destination.value !== 'unfiled' && !target.value) destination.value = ''
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause, '文件夹读取失败')
  } finally {
    if (live) loading.value = false
  }
}

/** 展开时同步其他设备新建或改名的目录。 */
function toggleDirectory() {
  expanded.value = !expanded.value
  editing.value = ''
  if (expanded.value) void read()
}

/** 整理时只显示当前页选择和目标位置，减少误切目录。 */
function startBatch() {
  reset()
  selecting.value = true
  expanded.value = false
  void read()
}

/** 当前页全选不隐式勾选其他页面。 */
function togglePage() {
  const ids = new Set(props.items.map(item => item.id))
  if (all.value) selected.value = selected.value.filter(item => !ids.has(item.id))
  else if (selected.value.length + missing.value.length <= 100) selected.value = [...selected.value, ...missing.value]
}

/** 新建文件夹既可以用作浏览位置，也可以直接作为待移动目标。 */
async function edit(mode: 'create' | 'rename' | 'delete') {
  editing.value = mode
  name.value = mode === 'rename' ? folder.value?.name ?? '' : ''
  error.value = notice.value = ''
  await nextTick()
  field.value?.focus()
  field.value?.select()
}

/** 所有写入串行执行，失败保留当前输入和选择，不自动重试未知结果。 */
async function submit() {
  const mode = editing.value
  const source = folder.value
  if (locked.value || (!mode && !canMove.value) || ((mode === 'rename' || mode === 'delete') && !source)) return
  if ((mode === 'rename' || mode === 'create') && !name.value.trim()) return
  const workspace = props.workspaceId
  saving.value = true
  error.value = notice.value = ''
  try {
    if (mode === 'delete' && source) {
      await props.api.deleteAssetFolder(workspace, source)
      if (!live) return
      folders.value = folders.value.filter(item => item.id !== source.id)
      folder.value = undefined
      scope.value = 'unfiled'
      notice.value = '文件夹已删除，原内容已回到未归类。'
    } else if (mode) {
      const saved = await props.api.saveAssetFolder(workspace, name.value.trim(), mode === 'rename' ? source : undefined)
      if (!live) return
      folders.value = [...folders.value.filter(item => item.id !== saved.id), saved].sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'))
      if (selecting.value) destination.value = saved.id
      else {
        folder.value = saved
        scope.value = saved.id
      }
      notice.value = mode === 'create' ? '已新建「' + saved.name + '」。' : '文件夹已重命名。'
    } else {
      const ids = selected.value.map(item => item.id)
      const label = target.value?.name ?? '未归类'
      const next = destination.value
      await props.api.moveAssets(workspace, ids, target.value?.id ?? '')
      if (!live) return
      reset()
      movedTo.value = next
      notice.value = '已将 ' + ids.length + ' 份内容移至「' + label + '」。'
      emit('refresh')
    }
    editing.value = ''
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause, '整理未完成，请重新读取后核对。')
  } finally {
    if (live) saving.value = false
  }
}
</script>

<template>
  <section class="organizer" aria-label="个人内容整理" :aria-busy="locked">
    <div class="toolbar">
      <div v-if="!selecting" class="places">
        <button v-for="choice in choices" :key="choice.id" :aria-pressed="scope === choice.id" :disabled="locked" @click="enter(choice.id)">{{ choice.name }}</button>
        <button :aria-expanded="expanded" :aria-pressed="!!folder" :disabled="locked" @click="toggleDirectory"><UiIcon name="assets" />{{ expanded ? '我的文件夹' : folder?.name || '我的文件夹' }}</button>
      </div>
      <div v-else class="batch">
        <label><input type="checkbox" :checked="all" :indeterminate="partial"
          :disabled="saving || pending || !items.length || selected.length + missing.length > 100" @change="togglePage" />选本页</label>
        <span>已选 {{ selected.length }} / 100</span>
        <select v-model="destination" aria-label="移动目标" :disabled="locked || !!editing">
          <option value="" disabled>选择目标文件夹</option>
          <option v-if="scope !== 'unfiled'" value="unfiled">未归类</option>
          <option v-for="item in folders.filter(item => item.id !== scope)" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
        <button class="quiet" :disabled="locked" @click="edit('create')"><UiIcon name="plus" />新建文件夹</button>
        <button class="primary" :disabled="!canMove" @click="submit">确认移动</button>
      </div>
      <button v-if="selecting" class="quiet" :disabled="locked" @click="reset">取消整理</button>
      <button v-else class="secondary" :disabled="locked" @click="startBatch">批量整理</button>
    </div>
    <div v-if="expanded" class="drawer">
      <div class="tools">
        <span class="muted">个人目录仅自己可见</span>
        <button class="quiet" :disabled="locked" @click="edit('create')"><UiIcon name="plus" />新建文件夹</button>
        <button v-if="folder" class="quiet" :disabled="locked" @click="edit('rename')">重命名</button>
        <button v-if="folder" class="quiet danger" :disabled="locked" @click="edit('delete')">删除文件夹</button>
      </div>
      <div v-if="folders.length" class="folders">
        <button v-for="item in folders" :key="item.id" :disabled="locked" :aria-pressed="scope === item.id" @click="enter(item.id)">
          <UiIcon name="assets" />{{ item.name }}
        </button>
      </div>
    </div>
    <div v-if="editing === 'delete'" class="confirm">
      <span>删除「{{ folder?.name }}」？其中的内容将回到未归类，原文件与版本都会保留。</span>
      <button class="secondary danger" :disabled="locked" @click="submit">确认删除</button>
      <button class="quiet" :disabled="locked" @click="editing = ''">取消</button>
    </div>
    <form v-else-if="editing" class="confirm" @submit.prevent="submit">
      <input v-model="name" ref="field" aria-label="文件夹名称" placeholder="例如 品牌素材" maxlength="64" required :disabled="locked" />
      <button class="primary" :disabled="locked || !name.trim()">{{ editing === 'create' ? '创建文件夹' : '保存名称' }}</button>
      <button type="button" class="quiet" :disabled="locked" @click="editing = ''">取消</button>
    </form>
    <details v-if="selecting && selected.length">
      <summary>核对已选内容（含其他页）</summary>
      <div class="chosen"><button v-for="item in selected" :key="item.id" :disabled="saving" :aria-label="'取消选择 ' + item.title"
        @click="selected = selected.filter(other => other.id !== item.id)">{{ item.title }} ×</button></div>
    </details>
    <p v-if="loading" role="status">正在读取文件夹…</p>
    <p v-if="notice" role="status">{{ notice }} <button v-if="movedTo && movedTo !== scope" class="quiet" :disabled="locked" @click="enter(movedTo)">查看目标位置</button></p>
    <p v-if="error" class="notice" role="alert">{{ error }} <button class="quiet" :disabled="locked" @click="editing = ''; read(); emit('refresh')">重新读取</button></p>
  </section>
</template>

<style scoped>
.organizer { container-type: inline-size; margin-top: 20px; font-size: 13px; overflow-wrap: anywhere; }
.toolbar, .places, .folders, .batch, .tools, .confirm, .chosen, label { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.toolbar { justify-content: space-between; }
.toolbar > button { flex: none; }
.places button, .folders button { display: inline-flex; gap: 6px; align-items: center; }
.places { gap: 4px; flex: 1; min-width: 0; }
.places button, .folders button, .chosen button { border: 0; color: var(--muted); font-weight: 500; padding: 9px 12px; background: transparent; border-radius: 8px; overflow-wrap: anywhere; max-width: 100%; text-align: left; }
.places button:hover, .folders button:hover { background: var(--soft); }
button[aria-pressed=true], .chosen button { background: var(--tint); color: var(--accent); font-weight: 600; }
.drawer { border-block: 1px solid var(--line); padding: 10px 0; margin-top: 12px; }
.tools .muted { margin-right: auto; }
.folders, .chosen { margin-top: 8px; max-height: 163px; overflow-y: auto; padding: 2px; }
.folders button { border: 1px solid var(--line); color: var(--ink); }
.folders button[aria-pressed=true] { border-color: var(--accent); color: var(--accent); }
.confirm, details { margin-top: 12px; }
.batch { flex: 1 1 auto; min-width: 0; }
.batch input { margin: 0; width: 16px; height: 16px; }
.batch select { width: auto; max-width: min(100%, 260px); font-size: 13px; }
.confirm input { max-width: 320px; flex: 1 1 160px; }
.danger { color: #ad3646; }
[role=status] { margin: 10px 0 0; color: var(--accent); }
@container (max-width: 610px) {
  .places { flex-basis: 100%; justify-content: space-between; }
  .places button { padding: 8px 6px; font-size: 13px; }
  .toolbar > .secondary { margin-left: auto; }
  .toolbar:has(.places button[aria-expanded=true]) { position: relative; }
  .toolbar:has(.places button[aria-expanded=true]) > .secondary { position: absolute; top: calc(100% + 17px); right: 0; padding: 6px 9px; }
  .tools .muted { min-height: 32px; line-height: 32px; padding-right: 98px; }
  .batch { flex-basis: 100%; }
  .batch select { flex: 1 0 100%; max-width: 100%; }
  .tools { gap: 3px; }
  .places button { gap: 3px; }
  .tools .muted { flex-basis: 100%; }
}
</style>
