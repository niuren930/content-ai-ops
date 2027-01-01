<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { publicationLabels } from '../composables/useAssetCatalog'

/** 筛选仅保存在本机，应用时在当前目录按最新授权重新检索。 */
const props = defineProps<{
  /** 当前空间。 */
  workspaceId: string
  /** 已核对成员所属空间的用户标识。 */
  userId: string
  /** 缺少文件权限时不允许恢复按后缀过滤的查询。 */
  canReadFiles: boolean
  /** 与内容库下拉框共享白名单。 */
  extensions: readonly string[]
}>()
/** 输入内容只来自用户主动保存的条件，不缓存内容标题或查询结果。 */
const query = defineModel<string>('query', { required: true })
/** 已选状态对应发布状态，区别于资产生命周期。 */
const filter = defineModel<string>('filter', { required: true })
/** 精确分类标签。 */
const label = defineModel<string>('label', { required: true })
/** 后缀筛选需要文件读取权限。 */
const extension = defineModel<string>('extension', { required: true })
/** 保留检索时的排序口径。 */
const sort = defineModel<'NEWEST' | 'OLDEST' | 'TITLE'>('sort', { required: true })
/** 所有条件一次更新后刷新第一页。 */
const emit = defineEmits<{ applied: [] }>()

/** 只保存检索参数，禁止保存目录、对象标识或权限。 */
interface Filter {
  /** 用户选择的本机名称。 */
  name: string
  /** 关键词。 */
  keyword: string
  /** 精确标签。 */
  label: string
  /** 允许的文件扩展名。 */
  extension: string
  /** 使用稳定的状态编码，不将翻译文案作为持久化值。 */
  status: keyof typeof publicationLabels | ''
  /** 排序方向。 */
  sort: 'NEWEST' | 'OLDEST' | 'TITLE'
}
/** 每个账号在每个空间最多保留的组合数。 */
const limit = 20
/** 更换账号或空间时重新读取，不能沿用上个会话的筛选。 */
const key = computed(() => 'asset-filters.v1.' + props.workspaceId + '.' + props.userId)
/** 当前上下文的本机组合。 */
const saved = ref<Filter[]>([])
/** 待保存的名称。 */
const name = ref('')
/** 仅在需要时展开编辑区。 */
const open = ref(false)
/** 存储失败或输入问题不会阻断内容库读取。 */
const notice = ref('')
/** 跳过格式错误的缓存，禁止把非法枚举或未知文件类型传入查询。 */
function valid(row: Filter) {
  return !!row && typeof row.name === 'string' && !!row.name.trim() && row.name.length <= 40
    && typeof row.keyword === 'string' && row.keyword.length <= 512 && typeof row.label === 'string' && row.label.length <= 512
    && (row.extension === '' || props.extensions.includes(row.extension)) && ['NEWEST', 'OLDEST', 'TITLE'].includes(row.sort)
    && typeof row.status === 'string' && (!row.status || Object.hasOwn(publicationLabels, row.status))
}
watch(key, value => {
  open.value = false
  name.value = notice.value = ''
  saved.value = []
  try {
    const data = JSON.parse(localStorage.getItem(value) ?? '[]')
    if (Array.isArray(data)) saved.value = data.filter(valid).slice(0, limit)
  } catch { notice.value = '无法读取本机筛选，仍可直接搜索。' }
}, { immediate: true })
/** 文件读取权被收回后隐藏涉及文件后缀的组合。 */
const visible = computed(() => saved.value.filter(row => props.canReadFiles || !row.extension))
/** 成功持久化后才更新界面。 */
function store(rows: Filter[], message: string) {
  try {
    localStorage.setItem(key.value, JSON.stringify(rows))
    saved.value = rows
    notice.value = message
    name.value = ''
  } catch { notice.value = '无法保存本机筛选，请检查浏览器存储空间。' }
}
/** 显式命名保存，不能覆盖同名条件。 */
function save() {
  const title = name.value.trim()
  if (!title || (!props.canReadFiles && extension.value)) return
  if (saved.value.some(row => row.name === title)) { notice.value = '名称已使用，请更换名称。'; return }
  if (saved.value.length >= limit) { notice.value = '本机筛选已达 20 项，请先移除不再使用的组合。'; return }
  const status = (Object.keys(publicationLabels) as (keyof typeof publicationLabels)[]).find(code => publicationLabels[code] === filter.value) ?? ''
  const row: Filter = { name: title, status, keyword: query.value.trim(), extension: extension.value, label: label.value, sort: sort.value }
  if (valid(row)) store([...saved.value, row], '已保存到本机。')
  else notice.value = '请检查筛选条件和名称长度。'
}
/** 重新通过父级内容库查询，保留上传目标，不打开历史结果或切换工作空间。 */
function apply(row: Filter) {
  if (row.extension && !props.canReadFiles) return
  query.value = row.keyword
  label.value = row.label
  extension.value = row.extension
  filter.value = row.status ? publicationLabels[row.status] : ''
  sort.value = row.sort
  notice.value = '已在当前目录套用「' + row.name + '」。'
  emit('applied')
}
</script>

<template>
  <div class="saved-filters">
    <button type="button" class="quiet" :aria-expanded="open" @click="open = !open">常用筛选{{ visible.length ? ' · ' + visible.length : '' }}</button>
    <section v-if="open" aria-label="常用筛选">
      <p class="muted">仅在本机保存关键词、标签、状态、后缀和排序。套用时保留当前目录。共享设备请勿保存敏感关键词。</p>
      <div v-if="visible.length" class="choices">
        <span v-for="item in visible" :key="item.name">
          <button type="button" class="quiet" @click="apply(item)">{{ item.name }}</button>
          <button type="button" class="quiet" :aria-label="'删除筛选 ' + item.name" @click="store(saved.filter(row => row.name !== item.name), '已删除本机筛选。')">×</button>
        </span>
      </div>
      <form @submit.prevent="save">
        <input v-model="name" aria-label="筛选名称" maxlength="40" placeholder="例如 本月活动海报" />
        <button class="secondary" :disabled="!name.trim()">保存当前筛选</button>
      </form>
      <p v-if="notice" role="status">{{ notice }}</p>
    </section>
  </div>
</template>

<style scoped>
.saved-filters { min-width: 0; margin-bottom: 12px; }
.saved-filters > button { color: var(--accent); }
section { padding: 12px 16px; background: var(--soft); border-radius: 10px; overflow-wrap: anywhere; }
p { font-size: 13px; }
form, .choices { display: flex; flex-wrap: wrap; gap: 8px; }
form input { flex: 1 1 150px; max-width: min(100%,340px); }
.choices { margin-bottom: 12px; }
.choices span { display: inline-flex; max-width: 100%; border: 1px solid var(--line); border-radius: 8px; background: var(--paper); padding-inline: 6px; }
.choices button:first-child { min-width: 0; white-space: normal; }
[role=status] { margin: 8px 0 0; }
</style>
