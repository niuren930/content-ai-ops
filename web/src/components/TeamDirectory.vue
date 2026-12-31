<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import type { Member, TeamFolder } from '../types/api'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 已鉴权的目录接口。 */
  api: PlatformApi
  /** 由父组件按空间重新挂载。 */
  workspaceId: string
  /** 当前成员有效的权限。 */
  member: Member
  /** 使用已读到的受众作为输入建议。 */
  members: Member[]
  /** 当前浏览位置。 */
  scope: string
  /** 树数据来自内容库，批量整理复用。 */
  folders: TeamFolder[]
  /** 目录同步期间暂停修改。 */
  pending: boolean
}>()
const emit = defineEmits<{ enter: [scope: string], refresh: [next?: string] }>()
/** 管理类权限只能修改目录，不允许借此编辑资产。 */
const admin = computed(() => props.member.permissions.includes('WORKSPACE_MANAGE_MEMBERS'))
const manage = computed(() => admin.value || (props.member.permissions.includes('ASSET_WRITE') && props.member.workspaceAssetWrite))
/** 仅建议同一个工作空间已加载的受众组。 */
const audiences = computed(() => [...new Set(props.members.filter(m => m.workspaceId === props.workspaceId).flatMap(m => m.audienceGroups ?? []))])
/** 当前路径与根目录由稳定标识推导。 */
const current = computed(() => props.folders.find(f => 'team:' + f.id === props.scope))
/** 受众判断以顶层配置为准。 */
const root = computed(() => current.value?.parentId ? props.folders.find(f => f.id === current.value?.parentId) : current.value)
const editable = computed(() => manage.value && (admin.value || !root.value?.audience))
const roots = computed(() => props.folders.filter(f => !f.parentId))
/** 仅展开用户选择的分支。 */
const expanded = ref(new Set<string>())
/** 不允许在编辑时切换目录导致提交到新位置。 */
const editing = ref<'create' | 'child' | 'edit' | 'delete' | ''>('')
/** 编辑草稿和服务器快照独立。 */
const name = ref('')
/** 仅顶层可设置一个受众组。 */
const audience = ref('')
const error = ref('')
const saving = ref(false)
const locked = computed(() => saving.value || props.pending)
watch(() => props.scope, () => {
  editing.value = ''
  error.value = ''
  if (root.value) expanded.value.add(root.value.id)
}, { immediate: true })

/** 点击父目录同时展开其子项，再次点击收起。 */
function open(item: TeamFolder) {
  if (locked.value) return
  if (current.value?.id === item.id && expanded.value.has(item.id)) expanded.value.delete(item.id)
  else expanded.value.add(item.parentId ?? item.id)
  emit('enter', 'team:' + item.id)
}

/** 仅展示当前动作所需的输入项。 */
function edit(mode: typeof editing.value) {
  name.value = mode === 'edit' ? current.value?.name ?? '' : ''
  audience.value = mode === 'edit' ? current.value?.audience ?? '' : ''
  editing.value = mode
  error.value = ''
}

/** 目录改名与受众变更共用版本，冲突时保留输入。 */
async function save() {
  if (locked.value || !editing.value) return
  const old = current.value
  saving.value = true
  error.value = ''
  try {
    if (editing.value === 'delete' && old) {
      await props.api.deleteTeamFolder(props.workspaceId, old)
      emit('refresh', old.parentId ? 'team:' + old.parentId : '')
    } else {
      const saved = await props.api.saveTeamFolder(props.workspaceId, {
        ...(editing.value === 'edit' ? old : {}),
        parentId: editing.value === 'child' ? old?.id : editing.value === 'edit' ? old?.parentId : undefined,
        name: name.value.trim(), audience: audience.value.trim() || null,
      })
      expanded.value.add(saved.parentId ?? saved.id)
      emit('refresh', 'team:' + saved.id)
    }
    editing.value = ''
  } catch (cause) { error.value = errorMessageOf(cause, '目录未保存') }
  finally { saving.value = false }
}
</script>

<template>
  <section class="team-directory" aria-label="团队目录">
    <div class="heading">
      <strong>团队共享</strong>
      <button v-if="manage" class="quiet" :disabled="locked" aria-label="新建团队目录" title="新建团队目录" @click="edit('create')"><UiIcon name="plus" /></button>
    </div>
    <p v-if="pending">正在读取目录…</p>
    <p v-else-if="!roots.length">暂无可见的团队目录</p>
    <nav aria-label="团队目录树">
      <template v-for="item in roots" :key="item.id">
        <button :disabled="locked" :aria-pressed="item.id === current?.id" :aria-expanded="folders.some(f => f.parentId === item.id) ? expanded.has(item.id) : undefined" @click="open(item)">
          <UiIcon name="assets" /><span>{{ item.name }}</span>
          <small v-if="item.audience" :title="'限 ' + item.audience">限组</small>
          <i v-if="folders.some(f => f.parentId === item.id)" aria-hidden="true" />
        </button>
        <div v-if="expanded.has(item.id)">
          <button v-for="child in folders.filter(f => f.parentId === item.id)" :key="child.id" :aria-pressed="current?.id === child.id" :disabled="locked" @click="open(child)">{{ child.name }}</button>
        </div>
      </template>
    </nav>
    <p v-if="root?.audience">限「{{ root.audience }}」组与成员管理员浏览</p>
    <div v-if="current && editable && !editing" class="actions">
      <button v-if="!current.parentId" class="quiet" :disabled="locked" @click="edit('child')">新建子目录</button>
      <button class="quiet" :disabled="locked" @click="edit('edit')">编辑</button>
      <button class="quiet" :disabled="locked" @click="edit('delete')">删除</button>
    </div>
    <form v-if="editing" @submit.prevent="save">
      <p v-if="editing === 'delete'">删除「{{ current?.name }}」？仅解除团队归类，保留内容和个人文件夹。请先删除子目录。</p>
      <template v-else>
        <label>{{ editing === 'child' ? '子目录名称' : '团队目录名称' }}
          <input v-model="name" maxlength="64" required :disabled="locked" />
        </label>
        <label v-if="admin && (editing === 'create' || (editing === 'edit' && !current?.parentId))">可见受众组
          <input v-model="audience" placeholder="留空表示不限组" list="library-groups" maxlength="160" :disabled="locked" />
          <datalist id="library-groups"><option v-for="value in audiences" :key="value" :value="value" /></datalist>
          <small>只限制目录浏览，不改变内容本身的权限。</small>
        </label>
      </template>
      <div class="actions">
        <button class="secondary" :disabled="locked || (editing !== 'delete' && !name.trim())">{{ editing === 'delete' ? '确认删除' : '保存目录' }}</button>
        <button type="button" class="quiet" :disabled="locked" @click="edit('')">取消</button>
      </div>
      <p v-if="error" role="alert">{{ error }} <button class="quiet" type="button" @click="edit(''); emit('refresh')">刷新目录</button></p>
    </form>
  </section>
</template>

<style scoped>
.team-directory { margin-top: 14px; border-top: 1px solid var(--line); padding-top: 14px; }
.heading, .actions, nav button { display: flex; gap: 6px; align-items: center; }
.heading { color: var(--muted); padding: 0 6px 6px 10px; min-height: 34px; justify-content: space-between; }
.actions { flex-wrap: wrap; margin-top: 6px; }
.quiet { padding: 5px; font-size: 12px; }
nav button { width: 100%; border: none; padding: 10px; color: var(--ink); font-size: 14px; text-align: left; font-weight: 500; background: transparent; overflow-wrap: anywhere; white-space: normal; }
nav button:hover { background: var(--soft); }
nav button[aria-pressed=true] { color: var(--accent); background: var(--tint); font-weight: 600; }
nav span { flex: 1; min-width: 0; }
nav .ui-icon { color: var(--muted); flex: none; }
nav i { width: 6px; height: 6px; border: solid currentColor; border-width: 0 1px 1px 0; transform: rotate(-45deg); flex: none; }
nav [aria-expanded=true] i { transform: rotate(45deg); }
nav div:not(:empty) { border-left: 1px solid var(--line); margin: 2px 0 4px 18px; padding-left: 8px; }
nav div button { font-size: 13px; padding-block: 8px; }
form { display: grid; gap: 10px; margin-top: 10px; }
input { width: 100%; margin-top: 4px; }
small, p { color: var(--muted); font-weight: 400; font-size: 12px; line-height: 1.6; }
p { margin: 8px; }
[role=alert] { color: var(--danger); }
</style>
