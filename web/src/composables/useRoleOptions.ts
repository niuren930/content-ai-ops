import { computed, inject, type InjectionKey, type Ref } from 'vue'
import { roleLabel as builtInLabel, roleOptions as builtIns, type RoleOption } from '../constants/memberRoles'
import type { RoleCatalog, WorkspaceRole } from '../types/api'

/** 角色目录只在当前空间的成员管理组件树内共享，避免账号和空间切换后串用。 */
export const catalogKey: InjectionKey<Ref<RoleCatalog | undefined>> = Symbol('workspace-roles')

/** 添加、授权、筛选和邀请统一使用同一份角色名称与停用状态。 */
export function useRoleOptions(catalog = inject(catalogKey, undefined)) {
  const roleOptions = computed<RoleOption[]>(() => [
    ...builtIns,
    ...(catalog?.value?.customRoles ?? []).map(role => ({
      value: role.code, label: role.name, disabled: !role.enabled,
      impact: [role.enabled ? role.scope === 'RELATED' ? '本人及受派' : '整个空间' : '已停用', role.description].filter(Boolean).join(' · '),
    })),
  ])
  /** 目录未加载时避免将内部角色标识当作名称。 */
  function roleLabel(value: WorkspaceRole) {
    if (!value.startsWith('R_')) return builtInLabel(value)
    const option = roleOptions.value.find(role => role.value === value)
    return option ? option.label + (option.disabled ? '（已停用）' : '') : '自定义角色'
  }
  return { roleOptions, roleLabel }
}
