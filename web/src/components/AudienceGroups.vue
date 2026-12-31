<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import type { AudienceBatch, Member } from '../types/api'
import { useRoleOptions } from '../composables/useRoleOptions'
import { matchesText } from './distribution'
import UiIcon from './UiIcon.vue'
import UiPager from './UiPager.vue'

const props = defineProps<{
  /** 管理员当前工作空间。 */
  workspaceId: string
  /** 完整名单，包含已停用的成员。 */
  members: Member[]
  /** 会话接口，服务端会复查成员管理权。 */
  api: PlatformApi
  /** 名单未就绪时禁止修改和按不完整的名单统计。 */
  pending: boolean
  /** 名单加载失败，需刷新后继续。 */
  failure?: string
}>()
const emit = defineEmits<{
  busy: [value: boolean]
  refresh: []
  changed: [userIds: string[]]
}>()
const { roleLabel } = useRoleOptions()
const pageSize = 10
const maxBatch = 100
const keyword = ref('')
const search = ref('')
const filter = ref<'all' | 'ready' | 'ungrouped'>('all')
const active = ref('')
const creating = ref(false)
const name = ref('')
const page = ref(0)
const adding = ref(false)
const selected = ref<Member[]>([])
const reviewing = ref(false)
const saving = ref(false)
const error = ref('')
const notice = ref('')
const field = ref<HTMLInputElement>()
const heading = ref<HTMLElement>()
let live = true
onBeforeUnmount(() => { live = false })

/** 从显式分配得到准确组名，保留大小写，不额外维护空组。 */
const directory = computed(() => {
  const result = new Map<string, Member[]>()
  for (const member of props.members) {
    for (const group of member.audienceGroups) {
      if (!result.has(group)) result.set(group, [])
      result.get(group)!.push(member)
    }
  }
  return result
})
const names = computed(() => [...directory.value.keys()].sort((a, b) => a.localeCompare(b, 'zh-CN')))
const matches = computed(() => names.value.filter(group => matchesText(keyword.value, group)))
const target = computed(() => creating.value ? name.value.trim() : active.value)
const existing = computed(() => directory.value.get(target.value) ?? [])
const nameError = computed(() => {
  if (!creating.value) return ''
  if (target.value.includes(',')) return '一次只能新建一个组，名称不能包含英文逗号。'
  if (directory.value.has(target.value)) return '此组已存在，请直接选择已有组。'
  return ''
})
/** 领取目录和实际领取分别要求读取和使用权限。 */
function ready(member: Member) {
  return member.status === 'ACTIVE' && member.permissions.includes('CLAIM_READ') && member.permissions.includes('CLAIM_USE')
}
const rows = computed(() => (adding.value ? props.members : existing.value).filter(member =>
  (!adding.value || creating.value || !member.audienceGroups.includes(target.value))
  && (filter.value !== 'ready' || ready(member))
  && (filter.value !== 'ungrouped' || !member.audienceGroups.length)
  && matchesText(search.value, member.username, member.displayName, ...member.roles.map(roleLabel))))
const visible = computed(() => rows.value.slice(page.value * pageSize, (page.value + 1) * pageSize))
const selectedIds = computed(() => new Set(selected.value.map(member => member.userId)))
const restricted = computed(() => selected.value.filter(member => !ready(member)).length)
const frozen = computed(() => saving.value || props.pending || !!props.failure)
const invalid = computed(() => frozen.value || !target.value || !!nameError.value || !selected.value.length || selected.value.length > maxBatch)
const operation = computed(() => adding.value ? '加入' : '移出')

/** 新增时排除停用和组数已满的成员，仍可移除他们之前的分配。 */
function unavailable(member: Member) {
  return adding.value && (member.status !== 'ACTIVE' || member.audienceGroups.length >= 100)
}
const selectable = computed(() => visible.value.filter(member => !unavailable(member)))
const allChecked = computed(() => !!selectable.value.length && selectable.value.every(member => selectedIds.value.has(member.userId)))
const availableSlots = computed(() => maxBatch - selected.value.length)
const missing = computed(() => selectable.value.filter(member => !selectedIds.value.has(member.userId)))

/** 仅切换当前页选择，其他页及隐藏的已选成员保留原版本。 */
function togglePage() {
  if (allChecked.value) {
    const current = new Set(selectable.value.map(member => member.userId))
    selected.value = selected.value.filter(member => !current.has(member.userId))
  } else if (missing.value.length <= availableSlots.value) selected.value.push(...missing.value)
}

/** 切换分组和操作时清空之前的选择，搜索和翻页不改变提交范围。 */
function choose(group: string, add = false, create = !group) {
  active.value = group
  name.value = ''
  adding.value = create || add
  creating.value = create
  selected.value = []
  reviewing.value = false
  search.value = error.value = notice.value = ''
  filter.value = 'all'
  page.value = 0
  if (create) void nextTick(() => field.value?.focus())
}
watch([search, filter], () => { page.value = 0 })
watch(name, () => { reviewing.value = false; error.value = '' })
watch([() => props.members, () => props.pending, () => props.failure], () => {
  if (props.pending || props.failure) return
  if (!creating.value && !directory.value.has(active.value)) active.value = names.value[0] ?? ''
  if (selected.value.length) {
    selected.value = []
    reviewing.value = false
    error.value = '成员名单有更新，请重新选择。'
  }
  page.value = 0
}, { immediate: true })
watch(reviewing, () => { void nextTick(() => heading.value?.focus()) })

/** 只有核对页可提交，失败不替换版本或重放请求。 */
async function save() {
  if (!reviewing.value || invalid.value) return
  const workspace = props.workspaceId
  const batch: AudienceBatch = {
    action: adding.value ? 'ADD' : 'REMOVE',
    audience: target.value,
    members: selected.value.map(({ userId, lockVersion }) => ({ userId, lockVersion })),
  }
  saving.value = true
  emit('busy', true)
  error.value = ''
  try {
    await props.api.changeAudienceMembers(workspace, batch)
    if (!live || workspace !== props.workspaceId) return
    keyword.value = ''
    choose(batch.audience)
    notice.value = '已将 ' + batch.members.length + ' 位成员' + (batch.action === 'ADD' ? '加入' : '移出') + '「' + batch.audience + '」。'
    emit('changed', batch.members.map(item => item.userId))
  } catch (cause) {
    if (live && workspace === props.workspaceId) error.value = errorMessageOf(cause, '保存结果未确认，请刷新名单后核对。')
  } finally {
    if (live) {
      saving.value = false
      emit('busy', false)
    }
  }
}
</script>

<template>
  <section class="audiences" :aria-busy="pending || saving">
    <div class="bar intro">
      <p>受众组用于匹配发布清单，领取权限由角色决定。</p>
      <button class="quiet" :disabled="pending || saving" @click="emit('refresh')"><UiIcon name="refresh" />刷新名单</button>
    </div>
    <p v-if="notice" role="status" class="saved">{{ notice }}</p>
    <p v-if="failure || error" role="alert" class="notice">{{ failure || error }}</p>
    <p v-if="pending" role="status">正在读取空间成员…</p>
    <div v-else-if="!failure" class="workspace">
      <div class="directory">
        <div class="bar">
          <h2>全部分组 · {{ names.length }}</h2>
          <button class="quiet" :disabled="saving || creating" @click="choose('')"><UiIcon name="plus" />新建组</button>
        </div>
        <input v-if="names.length > 5 || keyword" v-model="keyword" type="search" placeholder="搜索分组" aria-label="搜索分组" />
        <div v-if="matches.length" class="groups">
          <button v-for="group in matches" :key="group" class="group" :aria-pressed="group === active && !creating"
            :disabled="saving" @click="choose(group)"><span>{{ group }}</span><span>{{ directory.get(group)?.length }}</span></button>
        </div>
        <p v-if="!names.length">添加第一位成员后，组名会出现在这里。</p>
        <p v-else-if="!matches.length">没有匹配的分组</p>
      </div>
      <div v-if="!target && !creating" class="empty-group">
        <h3>为同一批接收人建个组</h3>
        <p>例如「华东门店」。分配后，邀请成员和创建计划时都能选用这个组名。</p>
        <button class="primary" @click="choose('')">创建第一个受众组</button>
      </div>
      <div v-else class="editor">
        <div class="bar">
          <h3 ref="heading" tabindex="-1">{{ reviewing ? '核对成员' : creating ? '新建受众组' : active }}</h3>
          <button v-if="creating && !reviewing" class="quiet" @click="choose(names[0] || '', false, false)">取消</button>
          <button v-if="!creating && !reviewing" class="secondary" @click="choose(active, !adding)">
            <UiIcon :name="adding ? 'back' : 'plus'" />{{ adding ? '返回组内名单' : '添加成员' }}
          </button>
        </div>
        <template v-if="reviewing">
          <p>将以下 {{ selected.length }} 位成员{{ operation }}「{{ target }}」，其他受众组和角色保持不变。</p>
          <p v-if="adding && restricted" class="notice">其中 {{ restricted }} 人缺少查看或领取权限。请检查角色及空间功能开关。</p>
          <p v-if="!adding" class="notice">移出后，这些成员将失去该组清单的领取与使用资格。移出最后一人后，组名会从目录消失。</p>
          <ul><li v-for="person in selected" :key="person.userId">{{ person.displayName }} <small>@{{ person.username }}</small></li></ul>
          <div class="actions">
            <button class="secondary" :disabled="saving" @click="reviewing = false; error = ''">返回修改</button>
            <button class="primary" :disabled="invalid" @click="save">{{ saving ? '保存中…' : '确认' + operation }}</button>
          </div>
        </template>
        <template v-else>
          <label v-if="creating">组名<input ref="field" v-model="name" maxlength="160" placeholder="例如 华东门店" /></label>
          <p v-if="nameError" role="alert">{{ nameError }}</p>
          <p v-else-if="creating">组名区分大小写。保存后，在发布计划里选择相同名称。</p>
          <p v-else>组内 {{ existing.length }} 人，其中 {{ existing.filter(ready).length }} 人具备查看和领取权限。</p>
          <div class="filters">
            <input v-model="search" type="search" aria-label="搜索组成员" placeholder="搜索成员或角色" />
            <select v-model="filter" aria-label="按领取权限筛选">
              <option value="all">{{ adding ? '组外成员' : '组内成员' }}</option>
              <option value="ready">可查看和领取</option>
              <option v-if="adding" value="ungrouped">未分组</option>
            </select>
          </div>
          <div class="bar selection">
            <label><input type="checkbox" :checked="allChecked" :indeterminate="!!missing.length && missing.length < selectable.length"
              :disabled="!selectable.length || missing.length > availableSlots" @change="togglePage" />选本页</label>
            <span aria-live="polite">已选 {{ selected.length }} / {{ maxBatch }}</span>
            <button v-if="selected.length" class="quiet" @click="selected = []">清空</button>
            <button :class="adding ? 'primary' : 'secondary remove'" :disabled="invalid" @click="reviewing = true">核对并{{ operation }}</button>
          </div>
          <div v-for="person in visible" :key="person.userId">
            <label class="person" :class="{ chosen: selectedIds.has(person.userId) }">
              <input v-model="selected" type="checkbox" :value="person" :disabled="unavailable(person) || (!availableSlots && !selectedIds.has(person.userId))" />
              <span>{{ person.displayName }} <small>@{{ person.username }}</small></span>
              <span class="reason">{{ person.status !== 'ACTIVE' ? '已停用' : unavailable(person) ? '已满 100 组' : ready(person) ? '可查看和领取' : !person.permissions.includes('CLAIM_READ') ? '无查看权限' : '无领取权限' }}</span>
            </label>
          </div>
          <p v-if="!rows.length">{{ search || filter !== 'all' ? '没有匹配的成员，请调整筛选。' : '没有可添加的成员。' }}</p>
          <UiPager v-if="rows.length > pageSize" v-model="page" :count="visible.length" :size="pageSize" :has-more="(page + 1) * pageSize < rows.length" />
        </template>
      </div>
    </div>
  </section>
</template>

<style scoped>
.audiences { overflow-wrap: anywhere; container-type: inline-size; }
.bar, .group, .filters, .selection label, .actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.bar, .group { justify-content: space-between; }
p, small, .reason, .selection { color: var(--muted); font-size: 13px; }
p { margin: 5px 0 12px; }
.intro { flex-wrap: nowrap; }
.intro p { margin: 0; }
.intro button { flex: none; }
h2 { font-size: 15px; }
.workspace { display: grid; grid-template-columns: minmax(210px, 26%) minmax(0,1fr); margin-top: 12px; border-top: 1px solid var(--line); }
.directory { border-right: 1px solid var(--line); padding: 18px 20px 0 0; min-width: 0; }
.groups { display: grid; gap: 3px; max-height: 460px; overflow-y: auto; margin-top: 10px; padding: 2px; }
.group { border-radius: 7px; padding: 10px 12px; border: 0; background: transparent; text-align: left; flex-wrap: nowrap; color: var(--ink); }
.group[aria-pressed=true], .chosen, .saved { color: var(--accent); background: var(--tint); }
.group:hover, .person:hover { background: var(--soft); }
.group span:last-child { font-variant-numeric: tabular-nums; font-size: 13px; color: var(--muted); }
.editor, .empty-group { padding: 20px 0 0 24px; min-width: 0; }
.empty-group { padding-block: 48px; text-align: center; }
.editor > label { margin-top: 12px; }
.filters { margin-block: 14px; }
.filters input { flex: 2 1 210px; }
.filters select { flex: 1 1 128px; }
.selection { justify-content: flex-start; padding: 6px 10px; background: var(--soft); border-radius: 8px; }
.selection > button:last-child { margin-left: auto; }
.remove:not(:disabled), [role=alert] { color: #a32f40; }
.person { display: grid; grid-template-columns: auto 1fr auto; align-items: center; gap: 10px; font-weight: 500; border-bottom: 1px solid var(--line); padding: 13px 10px; cursor: pointer; }
.person:has(:disabled) { cursor: default; color: var(--muted); }
input[type=checkbox] { margin: 0; width: 16px; height: 16px; }
ul { list-style: none; margin: 0 0 18px; padding: 0; max-height: 320px; overflow-y: auto; }
li { padding: 10px 0; border-bottom: 1px solid var(--line); }
.saved { padding: 11px 14px; border-radius: 8px; }
@container (max-width: 700px) {
  .workspace { grid-template-columns: minmax(0,1fr); }
  .directory { border: 0; border-bottom: 1px solid var(--line); padding: 12px 0; }
  .groups { display: flex; gap: 6px; flex-wrap: wrap; max-height: 98px; margin-top: 6px; }
  .group { border: 1px solid var(--line); padding: 7px 9px; font-size: 13px; gap: 6px; max-width: 100%; }
  .group[aria-pressed=true] { border-color: var(--accent); }
  .filters { gap: 8px; }
  .filters input { min-width: 0; flex: 1 1 140px; }
  .filters select { flex: 0 1 120px; padding-inline: 7px; }
  .filters input, .filters select { font-size: 13px; }
  .editor, .empty-group { padding: 16px 0 0; }
  .selection { gap: 7px; padding: 6px; }
  .selection button { padding-inline: 7px; }
  .person { grid-template-columns: auto 1fr; gap: 3px 10px; }
  .reason { grid-column: 2; }
}
</style>
