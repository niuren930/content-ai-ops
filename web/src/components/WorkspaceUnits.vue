<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { collectPages } from '../api/pagination'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import type { Member, WorkspaceUnit } from '../types/api'
import { matchesText } from './distribution'
import UiPager from './UiPager.vue'

/** 组织单位供成员管理员按空间维护。名单沿用成员页的已授权数据。 */
const props = defineProps<{
  /** 当前会话。 */
  api: PlatformApi
  /** 工作空间标识，切换时父级重建组件。 */
  workspaceId: string
  /** 管理页加载的全员名单。 */
  members: Member[]
  /** 名单未就绪时不接受分配。 */
  pending: boolean
  /** 读取成员失败时提示重试。 */
  failure?: string
}>()
/** 分配后由父级重读名单，涉及本人时重新核对身份。 */
const emit = defineEmits<{ busy: [pending: boolean]; refresh: []; changed: [ids: string[]] }>()
/** 页面一次显示的成员数。 */
const pageSize = 10
/** 与服务端单次提交限制一致。 */
const maxBatch = 100
/** 仅在当前管理页缓存单位名称。 */
const units = ref<WorkspaceUnit[]>([])
/** 当前操作的组织单位。 */
const activeId = ref('')
/** 稳定标识用于区分同一单位更名前后的归属。 */
const active = computed(() => units.value.find(unit => unit.id === activeId.value))
/** 编辑副本与列表分离，取消操作不影响当前单位。 */
const draft = ref<{ name: string; original?: WorkspaceUnit }>()
/** 默认展示已在单位中的成员。 */
const adding = ref(false)
/** 成员搜索只影响可见行，跨页选择保留原版本。 */
const search = ref('')
/** 页码从零开始。 */
const page = ref(0)
/** 勾选时保留当时的成员并发版本。 */
const chosen = ref<Member[]>([])
/** 先核对本次选择，再明确提交。 */
const reviewing = ref(false)
/** 读取中不展示上一空间的数据。 */
const loading = ref(false)
/** 保存时冻结目录和父页导航。 */
const saving = ref(false)
/** 管理员主动重读时更新。 */
const retry = ref(0)
/** 读取与写入故障不自动重放。 */
const error = ref('')
/** 只在服务端确认后提示保存结果。 */
const notice = ref('')
/** 切换身份后阻止迟到的响应更新页面。 */
let generation = 0
onBeforeUnmount(() => { generation++ })
/** 目标单位、操作或名单变化时丢弃旧选择。 */
function reset(assign = false) {
  chosen.value = []
  reviewing.value = false
  adding.value = assign
  search.value = ''
  page.value = 0
}
/** 打开单位时明确选中的目标并清理提示。 */
function choose(id: string) {
  activeId.value = id
  notice.value = error.value = ''
  reset()
}
watch([() => props.workspaceId, () => props.api, retry], async ([ws, api]) => {
  const current = ++generation
  units.value = []
  draft.value = undefined
  error.value = notice.value = ''
  reset()
  loading.value = true
  try {
    const result = await collectPages((index, size) => api.units(ws, index, size), unit => unit.id, () => generation === current)
    if (generation !== current) return
    units.value = result.filter(row => row.workspaceId === ws)
    if (!active.value) activeId.value = units.value.find(unit => unit.enabled)?.id ?? units.value[0]?.id ?? ''
  } catch (cause) {
    if (generation === current) error.value = errorMessageOf(cause, '读取组织单位失败')
  } finally { if (generation === current) loading.value = false }
}, { immediate: true })
watch(() => props.members, () => {
  if (chosen.value.length) error.value = '成员名单已更新，请重新选择。'
  reset(adding.value)
})
watch(search, () => { page.value = 0 })
/** 任何一个目录不完整时均禁止提交。 */
const frozen = computed(() => loading.value || saving.value || props.pending || !!props.failure)
/** 只从当前空间统计，停用成员仍可移出。 */
const roster = computed(() => props.members.filter(member => member.workspaceId === props.workspaceId))
/** 单位人数包括已停用但仍然归属该单位的账号。 */
const totals = computed(() => {
  const counts = new Map<string, number>()
  for (const { unitId } of roster.value) if (unitId) counts.set(unitId, (counts.get(unitId) ?? 0) + 1)
  return counts
})
/** 加入只显示未分配的有效成员。 */
const candidates = computed(() => roster.value.filter(member => adding.value ? !member.unitId && member.status === 'ACTIVE' : member.unitId === activeId.value))
/** 筛选后再分页，核对时展示所有已勾选的记录。 */
const filtered = computed(() => candidates.value.filter(member => matchesText(search.value, member.displayName, member.username)))
/** 列表不修改所选成员的版本。 */
const visible = computed(() => filtered.value.slice(page.value * pageSize, (page.value + 1) * pageSize))
/** 动作名称与按钮及核对页一致。 */
const action = computed(() => adding.value ? '加入' : '移出')
/** 写操作只允许单次提交，失败保留输入，禁止自动覆盖。 */
async function submit(operation: () => Promise<void>) {
  if (frozen.value) return
  const current = generation
  saving.value = true
  emit('busy', true)
  error.value = notice.value = ''
  try { await operation() }
  catch (cause) { if (current === generation) error.value = errorMessageOf(cause) }
  finally { if (current === generation) { saving.value = false; emit('busy', false) } }
}
/** 仅提交表单中显式选择的名称和启用状态。 */
function saveUnit() {
  const form = draft.value
  if (!form?.name.trim()) return
  const current = generation
  return submit(async () => {
    const saved = await props.api.saveUnit(props.workspaceId, form.name.trim(), form.original)
    if (current !== generation || saved.workspaceId !== props.workspaceId) return
    units.value = [...units.value.filter(row => row.id !== saved.id), saved]
    draft.value = undefined
    choose(saved.id)
    notice.value = '已保存「' + saved.name + '」。'
  })
}
/** 只发送核对过的选择，成员目录刷新后保留目标单位。 */
function apply() {
  const unit = active.value
  const batch = chosen.value
  const current = generation
  if (!unit || !reviewing.value || !batch.length || batch.length > maxBatch) return
  return submit(async () => {
    await props.api.changeUnitMembers(props.workspaceId, unit, adding.value, batch)
    if (current !== generation) return
    notice.value = '已将 ' + batch.length + ' 位成员' + action.value + '「' + unit.name + '」。'
    reset()
    emit('changed', batch.map(member => member.userId))
  })
}
</script>

<template>
  <section class="panel units" aria-label="组织单位管理">
    <header><h2>组织单位</h2><button type="button" class="quiet" :disabled="saving || loading" @click="retry++; emit('refresh')">刷新单位与成员</button></header>
    <p class="muted">每人可归属一家门店、一个校区或部门。调动时先移出原单位。领取权限由角色和受众组决定，单位变动只影响之后开放的清单统计。</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="failure || error" class="notice" role="alert">{{ failure || error }}</p>
    <p v-if="loading || pending" role="status">正在读取单位与成员…</p>
    <fieldset v-else-if="!failure" :disabled="frozen">
      <form v-if="draft" @submit.prevent="saveUnit">
        <label>单位名称<input v-model="draft.name" required maxlength="64" placeholder="例如 东街店" /></label>
        <label v-if="draft.original" class="check"><input v-model="draft.original.enabled" type="checkbox" :disabled="!!totals.get(draft.original.id)" />启用单位</label>
        <p v-if="draft.original && totals.get(draft.original.id)" class="muted">移出全部成员后可停用。改名不影响已开放的清单。</p>
        <div class="actions"><button class="primary" :disabled="!draft.name.trim()">保存单位</button><button type="button" class="secondary" @click="draft = undefined; error = ''">取消</button></div>
      </form>
      <template v-else-if="!reviewing">
        <div class="actions">
          <label v-if="units.length">当前单位<select :value="activeId" @change="choose(($event.target as HTMLSelectElement).value)"><option v-for="unit in units" :key="unit.id" :value="unit.id">{{ unit.name }} · {{ totals.get(unit.id) ?? 0 }} 人{{ unit.enabled ? '' : ' · 已停用' }}</option></select></label>
          <button v-if="active" type="button" class="secondary" @click="draft = { name: active.name, original: { ...active } }; reset(); error = notice = ''">编辑单位</button>
          <button type="button" class="primary" @click="draft = { name: '' }; reset(); error = notice = ''">新建单位</button>
        </div>
        <template v-if="active?.enabled">
          <div class="actions"><button type="button" class="secondary" :aria-pressed="!adding" @click="reset()">单位成员</button><button type="button" class="secondary" :aria-pressed="adding" @click="reset(true)">分配成员</button></div>
          <label>{{ adding ? '未分配的有效成员' : '已分配成员' }} · {{ candidates.length }} 人<input v-model="search" aria-label="筛选单位成员" type="search" placeholder="搜索姓名或账号" /></label>
          <label v-for="person in visible" :key="person.userId" class="check"><input v-model="chosen" type="checkbox" :value="person" :disabled="chosen.length >= maxBatch && !chosen.includes(person)" />{{ person.displayName }} · {{ person.username }}{{ person.status === 'DISABLED' ? '（已停用）' : '' }}</label>
          <p v-if="!visible.length" class="muted">{{ search ? '未找到匹配成员。' : adding ? '暂无可分配成员。' : '单位还没有成员，请点击「分配成员」。' }}</p>
          <UiPager v-if="filtered.length > pageSize" v-model="page" :size="pageSize" :count="visible.length" :has-more="filtered.length > (page + 1) * pageSize" />
          <div v-if="chosen.length" class="actions"><button type="button" class="primary" @click="reviewing = true">核对{{ action }}名单（{{ chosen.length }}）</button><button type="button" class="quiet" @click="chosen = []">清空选择</button></div>
        </template>
      </template>
      <template v-else-if="active">
        <h3>将 {{ chosen.length }} 位成员{{ action }}「{{ active.name }}」</h3>
        <p v-for="person in chosen" :key="person.userId">{{ person.displayName }} · {{ person.username }}</p>
        <div class="actions"><button type="button" class="primary" @click="apply">确认{{ action }}</button><button type="button" class="secondary" @click="reviewing = false">返回选择</button></div>
      </template>
    </fieldset>
  </section>
</template>

<style scoped>
.units, fieldset, form { display: grid; gap: 14px; grid-template-columns: minmax(0, 1fr); min-width: 0; overflow-wrap: anywhere; }
fieldset { padding: 0; margin: 0; border: 0; }
header, .actions { display: flex; flex-wrap: wrap; align-items: end; gap: 10px; }
header { justify-content: space-between; align-items: center; }
label { min-width: 0; max-width: 100%; }
.actions label { flex: 1 1 230px; }
h2, h3, p { margin: 0; }
.check { display: flex; align-items: center; gap: 10px; padding-block: 5px; }
.check input { width: auto; flex: none; }
[aria-pressed=true] { color: var(--accent); border-color: currentColor; }
</style>
