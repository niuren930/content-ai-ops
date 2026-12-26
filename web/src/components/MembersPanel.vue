<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Member, MemberUpdate, WorkspaceRole } from '../types/api'

const props = defineProps<{ members: Member[]; denied: boolean; busy: boolean }>()
const emit = defineEmits<{
  (event: 'addMember', username: string, roles: WorkspaceRole[]): void
  (event: 'updateMember', userId: string, update: MemberUpdate): void
}>()

const roleOptions: { value: WorkspaceRole; label: string; impact: string }[] = [
  { value: 'ADMIN', label: '管理员', impact: '管理成员和审计元数据' },
  { value: 'OPERATOR', label: '运营负责人', impact: '登记、编辑和读取资产文件' },
  { value: 'PRODUCER', label: '制作人', impact: '制作草稿和上传文件，无发布权' },
  { value: 'REVIEWER', label: '审核人', impact: '读取并审核受派稿件，不可自审或直接发布' },
  { value: 'PUBLISHER', label: '发布负责人', impact: '核验后发布、撤回和读取内容' },
  { value: 'CONSUMER', label: '内容使用者', impact: '不授予后台原文件读取权' },
  { value: 'VIEWER', label: '只读负责人', impact: '读取资产文件，不可修改' },
]
const username = ref('')
const newRoles = ref<WorkspaceRole[]>(['CONSUMER'])
const editing = ref<Member | null>(null)
const editRoles = ref<WorkspaceRole[]>([])
const editStatus = ref<Member['status']>('ACTIVE')
const selectedImpacts = computed(() => roleOptions.filter((role) => editRoles.value.includes(role.value)))

function edit(member: Member) {
  editing.value = member
  editRoles.value = [...member.roles]
  editStatus.value = member.status
}

watch(() => props.members, (members) => {
  const member = members.find((item) => item.userId === editing.value?.userId)
  if (member) edit(member)
})

function add() {
  if (username.value.trim() && newRoles.value.length) emit('addMember', username.value.trim(), [...newRoles.value])
}

function save() {
  if (!editing.value || !editRoles.value.length) return
  emit('updateMember', editing.value.userId, {
    roles: [...editRoles.value], status: editStatus.value, lockVersion: editing.value.lockVersion,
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

      <div class="panel table-panel">
        <table>
          <thead><tr><th>成员</th><th>用户名</th><th>角色</th><th>状态</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="member in props.members" :key="member.userId">
              <td>{{ member.displayName }}</td><td>{{ member.username }}</td>
              <td>{{ member.roles.join('、') }}</td><td>{{ member.status === 'ACTIVE' ? '有效' : '已停用' }}</td>
              <td><button class="secondary" type="button" :disabled="props.busy" @click="edit(member)">配置角色与状态</button></td>
            </tr>
            <tr v-if="!props.members.length"><td colspan="5" class="empty">暂无成员</td></tr>
          </tbody>
        </table>
      </div>

      <form v-if="editing" class="panel form-stack member-form" @submit.prevent="save">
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
        <label>成员状态<select v-model="editStatus" :disabled="props.busy"><option value="ACTIVE">有效</option><option value="DISABLED">停用</option></select></label>
        <div class="notice" aria-live="polite">
          <strong>变更影响</strong>
          <p v-if="editStatus === 'DISABLED'">停用后，下一次空间请求将被拒绝。</p>
          <template v-else><p v-for="role in selectedImpacts" :key="role.value">{{ role.label }}：{{ role.impact }}</p></template>
          <p>最后一名有效管理员的管理身份不能被移除或停用。</p>
        </div>
        <div class="inline-form">
          <button class="primary" type="submit" :disabled="props.busy || !editRoles.length">保存配置</button>
          <button class="secondary" type="button" :disabled="props.busy" @click="editing = null">关闭</button>
        </div>
      </form>
    </template>
  </section>
</template>
