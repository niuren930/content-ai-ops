<script setup lang="ts">
import { computed, defineAsyncComponent, h, onBeforeUnmount, provide, ref, watch } from 'vue'
import type { AdminListState, Member, MemberAudienceUpdate, MemberUpdate, WorkspaceRole } from '../types/api'
import { audienceNamesKey, roleOptions as builtIns } from '../constants/memberRoles'
import { useRoleOptions, catalogKey } from '../composables/useRoleOptions'
import type { PlatformApi } from '../api/platform'
import type { RoleCatalog } from '../types/api'
import { errorMessageOf } from '../api/feedback'
import { matchesText } from './distribution'
import MemberEditor from './MemberEditor.vue'
import MemberRoles from './MemberRoles.vue'
import RequestFeedback from './RequestFeedback.vue'
import UiPager from './UiPager.vue'
import UiIcon from './UiIcon.vue'

/** 分包加载失败时保留其他管理入口。 */
function loadError() {
  return h('p', { class: 'notice', role: 'alert' }, '管理模块未能加载，请检查网络并刷新页面。')
}

/** 仅管理员进入对应标签时加载，避免增加普通用户首页脚本体积。 */
const AudienceGroups = defineAsyncComponent({ loader: () => import('./AudienceGroups.vue'), errorComponent: loadError })
const WorkspaceUnits = defineAsyncComponent({ loader: () => import('./WorkspaceUnits.vue'), errorComponent: loadError })
/** 角色定义按需加载。 */
const RoleManager = defineAsyncComponent({ loader: () => import('./RoleManager.vue'), errorComponent: loadError })

const props = defineProps<{
  /** 当前空间完整可见名单。 */
  members: Member[]
  /** 同一空间的管理目录接口。 */
  api?: PlatformApi
  /** 所属空间，切换时废弃旧查询。 */
  workspaceId?: string
  /** 无管理权限时不渲染名单与表单。 */
  denied: boolean
  /** 成员写入互斥。 */
  busy: boolean
  /** 读取和保存结果。 */
  state?: AdminListState
  /** 当前账号仅用于标记本人。 */
  userId?: string
  /** 从工作台进入时展开自己的角色配置。 */
  initialMember?: Member | null
  /** 从首页主动选择邀请后打开表单。 */
  initialInvite?: boolean
}>()
const emit = defineEmits<{
  addMember: [username: string, roles: WorkspaceRole[]]
  updateMember: [userId: string, update: MemberUpdate]
  updateMemberAudiences: [userId: string, update: MemberAudienceUpdate]
  refresh: []
  refreshSelf: []
}>()
/** 角色定义按当前空间注入，表单和成员筛选共享同一快照。 */
const catalog = ref<RoleCatalog>()
provide(catalogKey, catalog)
provide(audienceNamesKey, computed(() => props.denied ? [] :
  [...new Set(props.members.flatMap(member => member.audienceGroups))].sort((a, b) => a.localeCompare(b, 'zh-CN'))))
const { roleOptions, roleLabel } = useRoleOptions(catalog)
const roleError = ref('')
const directoryBusy = ref(false)
const readingRoles = ref(false)
let sequence = 0
onBeforeUnmount(() => { sequence++ })

/** 只刷新授权目录，不用迟到的响应覆盖其他空间。 */
async function loadRoles() {
  const request = ++sequence
  const { api, workspaceId } = props
  roleError.value = ''
  readingRoles.value = false
  if (!api || !workspaceId || props.denied) return
  readingRoles.value = true
  try {
    const value = await api.roleCatalog(workspaceId)
    if (request === sequence) catalog.value = value
  } catch (cause) {
    if (request === sequence) roleError.value = errorMessageOf(cause, '角色目录读取失败')
  } finally {
    if (request === sequence) readingRoles.value = false
  }
}
watch(() => [props.workspaceId, props.denied, props.api], () => {
  catalog.value = undefined
  void loadRoles()
}, { immediate: true })

/** 本人受到角色变更影响时同步刷新入口和内容，避免沿用过期范围。 */
function roleChanged(code: WorkspaceRole) {
  if (props.members.some(member => member.userId === props.userId && member.roles.includes(code))) {
    emit('refreshSelf')
    return
  }
  void loadRoles()
  emit('refresh')
}

/** 批量修改本人受众时刷新当前身份，其他情况只重读成员列表。 */
function groupsChanged(ids: string[]) {
  if (props.userId && ids.includes(props.userId)) emit('refreshSelf')
  else emit('refresh')
}

/** 从角色列表查看并编辑关联成员。 */
function showAssignments(code: WorkspaceRole) {
  clear()
  role.value = code
  tab.value = 'list'
}

/** 成员和角色视图共用当前空间管理上下文。 */
const tab = ref<'list' | 'invite' | 'add' | 'roles' | 'groups' | 'units'>(props.initialInvite ? 'invite' : 'list')
const username = ref('')
const newRoles = ref<WorkspaceRole[]>(['CONSUMER'])
const editing = ref(props.initialMember)
const query = ref('')
const role = ref<WorkspaceRole | ''>('')
const status = ref<Member['status'] | 'restricted' | 'unassigned' | ''>('')
const page = ref(0)
const size = 12
const loading = computed(() => props.busy || props.state?.loading)
const admins = computed(() => props.members.filter(member => member.status === 'ACTIVE' && member.permissions.includes('WORKSPACE_MANAGE_MEMBERS')))
const filtered = computed(() => props.members.filter(member => {
  if (role.value && !member.roles.includes(role.value)) return false
  if (status.value === 'restricted' && !member.deniedPermissions?.length) return false
  if (status.value === 'unassigned' && ((!member.roles.includes('CONSUMER') && !member.permissions.includes('CLAIM_USE')) || member.audienceGroups.length)) return false
  if ((status.value === 'DISABLED' || status.value === 'ACTIVE') && member.status !== status.value) return false
  return matchesText(query.value, member.displayName, member.username, member.userId, ...member.audienceGroups)
}))
const visible = computed(() => filtered.value.slice(page.value * size, (page.value + 1) * size))
watch([role, status, query], () => { page.value = 0 })
watch(() => props.members, members => {
  if (editing.value) editing.value = members.find(member => member.userId === editing.value?.userId) ?? (props.state?.loading ? editing.value : undefined)
  if (page.value * size >= filtered.value.length) page.value = 0
})
watch(() => props.state?.notice, value => {
  if (!value) return
  if (tab.value === 'add') {
    username.value = ''
    newRoles.value = ['CONSUMER']
    clear()
  }
  tab.value = 'list'
  editing.value = undefined
  page.value = 0
})

/** 清除本地过滤条件，不触发服务端写入。 */
function clear() {
  query.value = role.value = status.value = ''
  page.value = 0
}

/** 直接加入的账号立即生效，仅提交明确选择的角色。 */
function add() {
  if (!loading.value && username.value.trim() && newRoles.value.length) emit('addMember', username.value.trim(), [...newRoles.value])
}

/** 显式重读时退出旧版本编辑，避免错误地把原草稿绑定到新版本。 */
function refresh() {
  editing.value = undefined
  void loadRoles()
  emit('refresh')
}
</script>

<template>
  <section class="page-section members" :aria-busy="!!loading">
    <div class="page-heading">
      <div><h1>成员与权限</h1><p class="muted">管理身份不自动授予内容权限。兼任业务职责时，请分配对应角色。</p></div>
      <button v-if="!denied && !editing && tab === 'list'" class="primary" :disabled="loading || (!!state?.error && !members.length)" @click="tab = 'add'"><UiIcon name="plus" />添加已有账号</button>
    </div>
    <p v-if="denied" class="notice">当前角色无权管理成员。</p>
    <template v-else>
      <RequestFeedback v-if="roleError" :error="roleError" reload-label="重新读取角色" @reload="loadRoles" />
      <nav v-if="!editing" class="subnav-tabs" aria-label="团队管理">
        <button :class="{ active: tab === 'list' }" :aria-pressed="tab === 'list'" :disabled="busy || directoryBusy" @click="tab = 'list'">成员列表</button>
        <button v-if="$slots.default" :class="{ active: tab === 'invite' }" :aria-pressed="tab === 'invite'" :disabled="busy || directoryBusy" @click="tab = 'invite'">邀请管理</button>
        <button :class="{ active: tab === 'roles' }" :aria-pressed="tab === 'roles'" :disabled="busy || directoryBusy" @click="tab = 'roles'">角色管理</button>
        <button v-if="api && workspaceId" :class="{ active: tab === 'groups' }" :aria-pressed="tab === 'groups'" :disabled="busy || directoryBusy" @click="tab = 'groups'">受众组</button>
        <button v-if="api && workspaceId" :class="{ active: tab === 'units' }" :aria-pressed="tab === 'units'" :disabled="busy || directoryBusy" @click="tab = 'units'">组织单位</button>
        <button v-if="tab === 'add'" class="active" aria-pressed="true">直接添加</button>
      </nav>
      <slot v-if="tab === 'invite'" />
      <WorkspaceUnits v-else-if="tab === 'units' && api && workspaceId" :key="workspaceId" :workspace-id="workspaceId"
        :members="members" :api="api" :pending="!!loading" :failure="state?.error" @busy="directoryBusy = $event"
        @refresh="refresh" @changed="groupsChanged" />
      <AudienceGroups v-else-if="tab === 'groups' && api && workspaceId" :key="workspaceId" :workspace-id="workspaceId"
        :members="members" :api="api" :pending="!!loading" :failure="state?.error" @busy="directoryBusy = $event"
        @refresh="refresh" @changed="groupsChanged" />
      <section v-else-if="tab === 'roles'" class="role-guide">
        <p v-if="readingRoles" role="status">正在读取角色…</p>
        <RoleManager v-if="catalog && workspaceId && api" :catalog="catalog" :members="members" :workspace-id="workspaceId" :api="api"
          :pending="!!loading || readingRoles || !!state?.error || !!roleError" @refresh="refresh" @busy="directoryBusy = $event" @members="showAssignments" @changed="roleChanged" />
        <h2>内置角色</h2>
        <p class="muted">可为同一成员选择多个角色。空间关闭的功能和个人禁止项仍然生效。</p>
        <dl>
          <div><dt>空间所有者</dt><dd>创建空间时获得，管理成员和设置。不能通过成员表单转让。</dd></div>
          <div v-for="item in builtIns" :key="item.value"><dt>{{ item.label }}</dt><dd>{{ item.impact }}</dd></div>
        </dl>
      </section>
      <template v-else>
        <RequestFeedback :error="state?.error" :notice="tab === 'list' && !editing ? state?.notice : ''" :pending="loading" reload-label="重新读取成员" @reload="refresh" />
        <p v-if="state?.loading" role="status">正在读取空间成员…</p>
        <MemberEditor v-else-if="editing" :key="editing.userId + '/' + editing.lockVersion" :member="editing" :busy="busy"
          :last-admin="admins.length === 1 && admins[0]?.userId === editing.userId" :self="userId === editing.userId"
          @save="emit('updateMember', editing.userId, $event)" @audiences="emit('updateMemberAudiences', editing.userId, $event)" @cancel="editing = undefined" />
        <form v-else-if="tab === 'add'" class="panel form-stack" @submit.prevent="add">
          <div><h2>添加已有账号</h2><p class="muted">保存后立即加入空间。如需对方确认，请使用「邀请管理」。</p></div>
          <label>用户名<input v-model="username" required :disabled="busy" autocomplete="off" maxlength="160" /></label>
          <fieldset :disabled="busy"><legend>分配角色</legend><MemberRoles v-model="newRoles" /></fieldset>
          <div class="inline-form">
            <button class="primary" type="submit" :disabled="busy || !username.trim() || !newRoles.length">添加成员</button>
            <button type="button" class="secondary" :disabled="busy || directoryBusy" @click="tab = 'list'">取消</button>
          </div>
        </form>
        <div v-else-if="!state?.error || members.length" class="form-stack">
          <div class="member-heading">
            <h2>空间成员 · {{ filtered.length }} <small v-if="filtered.length !== members.length">共 {{ members.length }} 人</small></h2>
            <button class="quiet" :disabled="busy" @click="refresh"><UiIcon name="refresh" />刷新名单</button>
          </div>
          <div class="filters">
            <input v-model="query" type="search" aria-label="搜索成员" placeholder="搜索姓名、用户名、成员 ID 或受众组" />
            <select v-model="role" aria-label="筛选角色">
              <option value="">全部角色</option><option value="OWNER">空间所有者</option>
              <option v-for="item in roleOptions" :key="item.value" :value="item.value">{{ item.label }}</option>
            </select>
            <select v-model="status" aria-label="筛选成员">
              <option value="">全部成员</option><option value="ACTIVE">有效</option><option value="DISABLED">已停用</option>
              <option value="restricted">有禁止权限</option><option value="unassigned">使用者未分组</option>
            </select>
            <button v-if="query || status || role" class="quiet" @click="clear">清空筛选</button>
          </div>
          <div v-if="visible.length" class="table-panel panel">
            <table aria-label="空间成员">
              <thead><tr><th>成员</th><th>角色与限制</th><th>受众组</th><th>状态</th><th>操作</th></tr></thead>
              <tbody>
                <tr v-for="member in visible" :key="member.userId">
                  <td><div class="person"><span class="avatar">{{ member.displayName.slice(0, 1) }}</span>
                    <div><strong>{{ member.displayName }}{{ userId === member.userId ? '（我）' : '' }}</strong><small>@{{ member.username }}</small></div></div>
                  </td>
                  <td>{{ member.roles.map(roleLabel).join('、') }}<small v-if="member.deniedPermissions?.length" class="restricted">禁止 {{ member.deniedPermissions.length }} 项权限</small></td>
                  <td><span class="muted">{{ member.audienceGroups.join('、') || '未分配' }}</span></td>
                  <td><span class="status-tag" :class="{ disabled: member.status === 'DISABLED' }">{{ member.status === 'ACTIVE' ? '有效' : '已停用' }}</span></td>
                  <td><button class="quiet" :disabled="busy" @click="editing = member">配置角色与状态</button></td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-else class="panel empty-state"><strong>{{ members.length ? '未找到匹配的成员' : '暂无成员' }}</strong></div>
          <UiPager v-if="filtered.length > size" v-model="page" :size="size" :count="visible.length" :has-more="filtered.length > (page + 1) * size" />
          <p class="muted">内容使用者需分配受众组，才能在开放时间内领取对应清单。</p>
        </div>
      </template>
    </template>
  </section>
</template>

<style>
.members { overflow-wrap: anywhere; }
.members .member-heading, .members .filters, .members .person { display: flex; align-items: center; gap: 10px; }
.members .member-heading, .members .filters { justify-content: space-between; flex-wrap: wrap; }
.members .filters input { flex: 3 1 250px; }
.members .filters select { flex: 1 1 138px; }
.members .filters .quiet { flex: none; }
.members .form-stack { grid-template-columns: minmax(0,1fr); }
.members .panel fieldset { padding: 0; margin: 0; border: none; }
.members legend { padding: 0 0 10px; font-weight: 600; }
.members table { table-layout: fixed; }
.members th:first-child { width: 27%; }
.members th:nth-child(2) { width: 25%; }
.members th:nth-child(4) { width: 95px; }
.members th:last-child { width: 135px; }
.members td { white-space: normal; }
.members small { color: var(--muted); font-weight: 400; font-size: 12px; }
.members td small { display: block; }
.members .restricted { color: #945810; }
.members .disabled { background: #eeeff3; color: var(--muted); }
.members .table-panel tr:last-child td { border-bottom: none; }
.members .avatar { flex: none; }
.members .muted { font-size: 13px; }
@media(max-width:1020px) {
  .members :is(table,tbody) { display: block; }
  .members thead { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden; }
  .members tr { display: grid; align-items: center; grid-template-columns: minmax(0,1fr) auto; gap: 6px; padding: 14px; border-bottom: 1px solid var(--line); }
  .members td { border: none; padding: 0; }
  .members td:nth-child(4) { grid-area: 1/2; justify-self: end; }
  .members td:nth-child(2) { grid-column: 1/-1; }
  .members td:nth-child(3)::before { content: "受众组 · "; color: var(--muted); font-size: 13px; }
}
.role-guide dl > div { display: grid; grid-template-columns: minmax(90px, 20%) 1fr; gap: 12px; padding: 14px 0; border-top: 1px solid var(--line); }
.role-guide dt { font-weight: 600; }
.role-guide dd { margin: 0; color: var(--muted); }
@media (max-width: 560px) {
  .members > .subnav-tabs { gap: 0; flex-wrap: wrap; }
  .members > .subnav-tabs button { flex: auto; padding: 10px 3px; font-size: 13px; }
}
</style>
