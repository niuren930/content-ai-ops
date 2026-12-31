<script setup lang="ts">
import { useRoleOptions, catalogKey } from '../composables/useRoleOptions'
import { computed, inject } from 'vue'
import { permissionLabels } from '../constants/memberRoles'
import type { WorkspacePermission, WorkspaceRole } from '../types/api'

const props = withDefaults(defineProps<{
  /** 邀请最多指定七项，成员配置最多八项，含原有所有者身份。 */
  limit?: number
  /** 成员明确禁止的操作在授权预览中排除。 */
  denied?: WorkspacePermission[]
}>(), { limit: 8, denied: () => [] })
const catalog = inject(catalogKey, undefined)
const { roleOptions, roleLabel } = useRoleOptions(catalog)

/** 创建、邀请和配置共用角色列表，保留已有所有者身份。 */
const roles = defineModel<WorkspaceRole[]>({ required: true })
/** 按角色展示实际配置，避免把不同操作的访问范围合并成同一范围。 */
const grants = computed(() => roles.value.map(code => {
  const custom = catalog?.value?.customRoles.find(role => role.code === code)
  const permissions = custom ? (custom.enabled ? custom.permissions : []) : catalog?.value?.builtIns[code] ?? []
  const scope = custom?.enabled ? (custom.scope === 'RELATED' ? ' · 本人及受派' : ' · 整个空间') : ''
  return {
    code, label: roleLabel(code) + scope,
    actions: permissions.filter(value => !props.denied.includes(value)).map(value => permissionLabels[value]).join('、'),
  }
}))
</script>

<template>
  <div class="role-options">
    <label v-for="role in roleOptions" :key="role.value" :class="{ chosen: roles.includes(role.value) }">
      <input v-model="roles" type="checkbox" :value="role.value" :disabled="(role.disabled || roles.length >= limit) && !roles.includes(role.value)" />
      <span>{{ role.label }}<small>{{ role.impact }}</small></span>
    </label>
  </div>
  <p v-if="roles.length >= limit" class="muted">最多选择 {{ limit }} 个角色，请先移除其他角色。</p>
  <details v-if="catalog && roles.length" class="grant-preview">
    <summary>查看所选角色的权限</summary>
    <p v-for="grant in grants" :key="grant.code"><b>{{ grant.label }}</b><br />{{ grant.actions || '无可用权限' }}</p>
    <small>已扣除个人禁止项，实际权限还受空间功能开关和成员状态限制。</small>
  </details>
</template>

<style scoped>
.role-options { grid-template-columns: repeat(auto-fit, minmax(min(100%,280px),1fr)); gap: 8px; }
.grant-preview { margin-block: 12px; overflow-wrap: anywhere; }
.grant-preview p { font-size: 13px; line-height: 1.7; }
label { overflow-wrap: anywhere; display: flex; gap: 9px; padding: 11px; border-radius: 8px; border: 1px solid var(--line); align-items: flex-start; cursor: pointer; }
label:hover { border-color: #bcb9ed; }
input { margin: 4px 0; }
.chosen { background: #f6f6ff; border-color: #cbc8f8; color: var(--accent); }
small { display: block; margin-top: 2px; color: var(--muted); font-size: 12px; font-weight: 400; }
</style>
