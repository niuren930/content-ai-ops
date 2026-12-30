<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { roleOptions } from '../constants/memberRoles'
import type { Member, MemberAudienceUpdate, MemberUpdate, WorkspaceRole, WorkspacePermission } from '../types/api'

const props = defineProps<{
  members: Member[]
  denied: boolean
  busy: boolean
  /** 从工作台配置自己的角色时预先展开该成员，仍通过保存按钮确认。 */
  initialMember?: Member | null
}>()
const emit = defineEmits<{
  (event: 'addMember', username: string, roles: WorkspaceRole[]): void
  (event: 'updateMember', userId: string, update: MemberUpdate): void
  (event: 'updateMemberAudiences', userId: string, update: MemberAudienceUpdate): void
}>()

const username = ref('')
const newRoles = ref<WorkspaceRole[]>(['CONSUMER'])
/** 用户从列表进入编辑时，将焦点带到角色表单。 */
const editor = ref<HTMLFormElement | null>(null)
const editing = ref<Member | null>(null)
const editRoles = ref<WorkspaceRole[]>([])
const editStatus = ref<Member['status']>('ACTIVE')
const editAudiences = ref('')
const editDenials = ref('')
const selectedImpacts = computed(() => roleOptions.filter((role) => editRoles.value.includes(role.value)))

/** 将成员列表的协议角色转为可读标签，未识别的扩展角色保留原值。 */
function roleLabel(role: WorkspaceRole) {
  return role === 'OWNER' ? '空间所有者' : roleOptions.find(item => item.value === role)?.label ?? role
}

/** 将成员当前配置复制到草稿，避免直接改写服务端快照。 */
function edit(member: Member, focus = true) {
  editing.value = member
  editRoles.value = [...member.roles]
  editStatus.value = member.status
  editAudiences.value = member.audienceGroups.join(', ')
  editDenials.value = (member.deniedPermissions ?? []).join(', ')
  if (focus) void nextTick(() => editor.value?.focus())
}

if (props.initialMember && !props.denied) edit(props.initialMember)

watch(() => props.members, (members) => {
  const member = members.find((item) => item.userId === editing.value?.userId)
  if (member) edit(member, false)
})

function add() {
  if (username.value.trim() && newRoles.value.length) emit('addMember', username.value.trim(), [...newRoles.value])
}

function save() {
  if (!editing.value || !editRoles.value.length) return
  emit('updateMember', editing.value.userId, {
    deniedPermissions: editDenials.value.split(',').map(value => value.trim()).filter(Boolean) as WorkspacePermission[],
    roles: [...editRoles.value], status: editStatus.value, lockVersion: editing.value.lockVersion,
  })
}

function saveAudiences() {
  if (!editing.value) return
  emit('updateMemberAudiences', editing.value.userId, {
    audienceGroups: editAudiences.value.split(',').map(value => value.trim()).filter(Boolean),
    lockVersion: editing.value.lockVersion,
  })
}
</script>

<template>
  <section class="page-section">
    <div class="page-heading"><div><h1>成员与权限</h1><p class="muted">管理身份不自动授予内容权限。兼任业务职责时，请明确分配对应角色。</p></div></div>
    <p v-if="props.denied" class="notice">当前角色无权管理成员。</p>
    <template v-else>
      <form class="panel form-stack member-form" @submit.prevent="add">
        <h2>添加已有账号</h2>
        <label>用户名<input v-model="username" required autocomplete="off" /></label>
        <fieldset :disabled="props.busy">
          <legend>分配角色</legend>
          <div class="role-options">
            <label v-for="role in roleOptions" :key="role.value" class="role-option">
              <input v-model="newRoles" type="checkbox" :value="role.value" />{{ role.label }}：{{ role.impact }}
            </label>
          </div>
        </fieldset>
        <button class="primary" type="submit" :disabled="props.busy || !newRoles.length">添加成员</button>
      </form>

      <div class="panel table-panel" tabindex="0" role="region" aria-label="空间成员，可横向滚动">
        <table>
          <thead><tr><th>成员</th><th>用户名</th><th>角色</th><th>受众组</th><th>状态</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="member in props.members" :key="member.userId">
              <td>{{ member.displayName }}</td><td>{{ member.username }}</td>
              <td>{{ member.roles.map(roleLabel).join('、') }}</td><td>{{ member.audienceGroups.join('、') || '未分配' }}</td>
              <td>{{ member.status === 'ACTIVE' ? '有效' : '已停用' }}</td>
              <td><button class="secondary" type="button" :disabled="props.busy" @click="edit(member)">配置角色与状态</button></td>
            </tr>
            <tr v-if="!props.members.length"><td colspan="6" class="empty">暂无成员</td></tr>
          </tbody>
        </table>
        <p class="muted member-audience-note">受众组仅在发布清单开放且开放窗口内生效；内容使用者未分配受众组时不能领取内容。</p>
      </div>

      <form v-if="editing" ref="editor" tabindex="-1" class="panel form-stack member-form" @submit.prevent="save">
        <h2>配置 {{ editing.displayName }}</h2>
        <fieldset :disabled="props.busy">
          <legend>角色组合</legend>
          <p v-if="editing.roles.includes('OWNER')" class="muted">保留空间所有者身份，可额外选择业务角色。</p>
          <div class="role-options">
            <label v-for="role in roleOptions" :key="role.value" class="role-option">
              <input v-model="editRoles" type="checkbox" :value="role.value" />{{ role.label }}
            </label>
          </div>
        </fieldset>
        <label>明确禁止的操作权限
          <input v-model="editDenials" :disabled="props.busy" placeholder="例如 FILE_READ, EXPORT_DATA" />
        </label>
        <p class="muted">填写权限代码并以逗号分隔。拒绝优先于全部角色授权，清空后恢复角色原有权限。禁止移除最后一名有效管理员的管理能力。</p>
        <label>成员状态<select v-model="editStatus" :disabled="props.busy"><option value="ACTIVE">有效</option><option value="DISABLED">停用</option></select></label>
        <label>
          内容受众组
          <input v-model="editAudiences" :disabled="props.busy" placeholder="例如 consultants-east, university" />
        </label>
        <div class="notice" aria-live="polite">
          <strong>变更影响</strong>
          <p v-if="editStatus === 'DISABLED'">停用后，下一次空间请求将被拒绝。</p>
          <template v-else><p v-for="role in selectedImpacts" :key="role.value">{{ role.label }}：{{ role.impact }}</p></template>
          <p>最后一名有效管理员的管理身份不能被移除或停用。</p>
        </div>
        <div class="inline-form">
          <button class="primary" type="submit" :disabled="props.busy || !editRoles.length">保存配置</button>
          <button class="secondary" type="button" :disabled="props.busy" @click="saveAudiences">仅保存受众组</button>
          <button class="secondary" type="button" :disabled="props.busy" @click="editing = null">关闭</button>
        </div>
      </form>
    </template>
  </section>
</template>
