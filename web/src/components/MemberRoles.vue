<script setup lang="ts">
import { roleOptions } from '../constants/memberRoles'
import type { WorkspaceRole } from '../types/api'

/** 创建、邀请和配置共用角色列表，保留已有所有者身份。 */
const roles = defineModel<WorkspaceRole[]>({ required: true })
</script>

<template>
  <div class="role-options">
    <label v-for="role in roleOptions" :key="role.value" :class="{ chosen: roles.includes(role.value) }">
      <input v-model="roles" type="checkbox" :value="role.value" />
      <span>{{ role.label }}<small>{{ role.impact }}</small></span>
    </label>
  </div>
</template>

<style scoped>
.role-options { grid-template-columns: repeat(auto-fit, minmax(min(100%,280px),1fr)); gap: 8px; }
label { display: flex; gap: 9px; padding: 11px; border-radius: 8px; border: 1px solid var(--line); align-items: flex-start; cursor: pointer; }
label:hover { border-color: #bcb9ed; }
input { margin: 4px 0; }
.chosen { background: #f6f6ff; border-color: #cbc8f8; color: var(--accent); }
small { display: block; margin-top: 2px; color: var(--muted); font-size: 12px; font-weight: 400; }
</style>
