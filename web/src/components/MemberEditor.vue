<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import type { Member, MemberAudienceUpdate, MemberUpdate, WorkspacePermission } from '../types/api'
import { audienceError, audienceGroups, permissionLabels } from '../constants/memberRoles'
import { matchesText } from './distribution'
import { useRoleOptions } from '../composables/useRoleOptions'
import AudiencePicker from './AudiencePicker.vue'
import MemberRoles from './MemberRoles.vue'

const props = defineProps<{
  /** 进入编辑时读取的原始快照，保存沿用对应锁版本。 */
  member: Member
  /** 由完整成员列表判断，仅用于提前提示，服务端负责最终校验。 */
  lastAdmin: boolean
  /** 提交期间冻结编辑。 */
  busy: boolean
  /** 标记正在修改当前登录账号。 */
  self: boolean
}>()
const emit = defineEmits<{
  save: [update: MemberUpdate]
  audiences: [update: MemberAudienceUpdate]
  cancel: []
}>()
const { roleLabel } = useRoleOptions()
const form = ref<HTMLFormElement>()
const roles = ref([...props.member.roles])
const status = ref(props.member.status)
const denied = ref([...(props.member.deniedPermissions ?? [])])
const groups = ref(props.member.audienceGroups.join(', '))
const audience = ref(false)
const query = ref('')
const confirmed = ref(false)
const permissions = Object.keys(permissionLabels) as WorkspacePermission[]
const choices = computed(() => permissions.filter(code => matchesText(query.value, code, permissionLabels[code])))
const parsed = computed(() => audienceGroups(groups.value))
const groupError = computed(() => audienceError(parsed.value))
const disabling = computed(() => props.member.status === 'ACTIVE' && status.value === 'DISABLED')
const losesAdmin = computed(() => props.member.permissions.includes('WORKSPACE_MANAGE_MEMBERS') &&
  (disabling.value || denied.value.includes('WORKSPACE_MANAGE_MEMBERS') || !roles.value.some(role => role === 'ADMIN' || role === 'OWNER')))
const blocked = computed(() => props.lastAdmin && losesAdmin.value)
const risky = computed(() => disabling.value || losesAdmin.value)
const invalid = computed(() => !changes.value.length || !roles.value.length || blocked.value || (risky.value && !confirmed.value))
const changes = computed(() => [
  ...roles.value.filter(role => !props.member.roles.includes(role)).map(role => '新增' + roleLabel(role)),
  ...props.member.roles.filter(role => !roles.value.includes(role)).map(role => '移除' + roleLabel(role)),
  ...denied.value.filter(code => !props.member.deniedPermissions?.includes(code)).map(code => '禁止' + permissionLabels[code]),
  ...(props.member.deniedPermissions ?? []).filter(code => !denied.value.includes(code)).map(code => '取消禁止' + permissionLabels[code]),
  ...(status.value !== props.member.status ? [disabling.value ? '停用成员' : '恢复成员'] : []),
])
onMounted(() => form.value?.focus())
watch([roles, status, denied, audience], () => { confirmed.value = false })

/** 受众组与角色分别更新，禁止隐式提交另一组字段。 */
function submit() {
  if (props.busy) return
  const lockVersion = props.member.lockVersion
  if (audience.value) {
    if (!groupError.value) emit('audiences', { audienceGroups: parsed.value, lockVersion })
  } else if (!invalid.value) {
    emit('save', { roles: [...roles.value], status: status.value, deniedPermissions: [...denied.value], lockVersion })
  }
}
</script>

<template>
  <form ref="form" tabindex="-1" class="panel form-stack member-editor" @submit.prevent="submit">
    <div class="member-heading">
      <div><h2>配置 {{ member.displayName }}{{ self ? '（我）' : '' }}</h2><span class="muted">@{{ member.username }}</span></div>
      <button type="button" class="secondary" :disabled="busy" @click="emit('cancel')">返回成员列表</button>
    </div>
    <div class="subnav-tabs" role="group" aria-label="配置范围">
      <button type="button" :disabled="busy" :aria-pressed="!audience" :class="{ active: !audience }" @click="audience = false">角色与权限</button>
      <button type="button" :disabled="busy" :aria-pressed="audience" :class="{ active: audience }" @click="audience = true">受众组</button>
    </div>
    <fieldset :disabled="busy" class="form-stack">
      <template v-if="audience">
        <label>内容受众组<input v-model="groups" placeholder="例如 consultants-east, university" /></label>
        <p class="muted">用英文逗号分隔，重复组名自动合并。未分配受众组的内容使用者无法领取清单。</p>
        <p v-if="groupError" class="notice" role="alert">{{ groupError }}</p>
        <AudiencePicker v-model="groups" :disabled="busy" />
        <p v-if="!parsed.length" class="muted">保存后不分配受众组</p>
      </template>
      <template v-else>
        <div class="member-heading">
          <h3>角色组合</h3>
          <label class="state">成员状态<select v-model="status"><option value="ACTIVE">有效</option><option value="DISABLED">停用</option></select></label>
        </div>
        <p v-if="member.roles.includes('OWNER')" class="muted">保留空间所有者身份，可额外选择业务角色。</p>
        <MemberRoles v-model="roles" :denied="denied" />
        <details>
          <summary>当前生效权限 · {{ member.permissions.length }} 项</summary>
          <p class="muted">以下权限已扣除空间停用的功能和个人禁止项，保存后会重新计算。</p>
          <div class="labels"><span v-for="code in member.permissions" :key="code" :title="code">{{ permissionLabels[code] ?? code }}</span></div>
        </details>
        <details class="denials">
          <summary>明确禁止的操作权限 · {{ denied.length }} 项</summary>
          <p class="muted">勾选后，即使其他角色授予这项权限也无法使用。取消勾选后仍受空间功能和角色授权限制。</p>
          <input v-model="query" type="search" aria-label="搜索权限" @keydown.enter.prevent placeholder="输入中文名称或权限代码" />
          <div class="rules">
            <label v-for="code in choices" :key="code">
              <input v-model="denied" type="checkbox" :value="code" />
              <span>{{ permissionLabels[code] }}<small>{{ code }}</small></span>
            </label>
          </div>
          <p v-if="!choices.length" class="muted">未找到匹配的权限</p>
        </details>
        <div v-if="denied.length" class="labels">
          <button v-for="code in denied" :key="code" type="button" class="status-tag danger" :aria-label="'取消禁止' + (permissionLabels[code] ?? code)" @click="denied = denied.filter(value => value !== code)">{{ permissionLabels[code] ?? code }} ×</button>
        </div>
        <div class="impact" aria-live="polite">
          <strong>变更影响</strong>
          <p>{{ changes.join('、') || '尚未更改角色、状态或权限' }}</p>
          <p v-if="!roles.length" role="alert">请至少选择一个角色。</p>
          <p :class="{ warning: blocked }">最后一名有效管理员不能被停用或移除管理能力。{{ blocked ? '请先为其他成员分配管理权限。' : '' }}</p>
          <label v-if="risky && !blocked" class="warning">
            <input v-model="confirmed" type="checkbox" />确认{{ disabling ? '停用' : '移除管理权限' }}，{{ self ? '我' : member.displayName }}将失去{{ disabling ? '此空间的访问权限' : '成员与系统设置的管理权限' }}
          </label>
        </div>
      </template>
    </fieldset>
    <div class="labels">
      <button type="submit" class="primary" :disabled="busy || (audience ? !!groupError : invalid)">{{ audience ? '仅保存受众组' : '保存配置' }}</button>
      <span class="muted">只保存当前页的配置，返回列表后其他页的草稿会清空</span>
    </div>
  </form>
</template>

<style scoped>
.member-editor { grid-template-columns: minmax(0,1fr); }
.subnav-tabs, p { margin: 0; }
fieldset { border: none; margin: 0; padding: 0; grid-template-columns: minmax(0,1fr); }
.state, .labels, .warning, .rules label { display: flex; align-items: center; gap: 8px; }
.state select { width: auto; }
.labels { flex-wrap: wrap; }
.labels button { border: none; padding: 7px 10px; }
details { border-top: 1px solid var(--line); padding-top: 14px; }
summary { font-weight: 600; }
details p { margin: 10px 0; }
details span { font-size: 13px; }
.rules { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%,260px),1fr)); max-height: 240px; overflow-y: auto; margin-top: 8px; }
.rules label { padding: 8px; cursor: pointer; }
.rules label:hover, .impact { background: var(--soft); border-radius: 8px; }
small { display: block; color: var(--muted); }
.impact { padding: 14px; font-size: 13px; }
.impact p, .impact label { margin-top: 6px; }
.warning { color: #ac301d; }
</style>
