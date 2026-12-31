import type { InjectionKey, Ref } from 'vue'
import type { WorkspacePermission, WorkspaceRole } from '../types/api'

/** 直接添加、邀请与配置使用相同的角色和权限影响说明。 */
export interface RoleOption {
  /** 权限接口识别的角色代码。 */
  value: WorkspaceRole
  /** 成员看到的角色名。 */
  label: string
  /** 分配前展示的职责说明。 */
  impact: string
  /** 停用项仅允许从原有成员身上解除。 */
  disabled?: boolean
}

/** 可分配角色目录，所有者身份单独维护。 */
export const roleOptions: readonly RoleOption[] = [
  { value: 'ADMIN', label: '管理员', impact: '管理团队与策略，查看审计，无默认正文权限' },
  { value: 'OPERATOR', label: '运营负责人', impact: '管理内容、计划、制作、发布清单与反馈' },
  { value: 'PRODUCER', label: '制作人', impact: '制作草稿和上传文件，无发布权' },
  { value: 'REVIEWER', label: '审核人', impact: '读取并审核受派稿件，不可自审或直接发布' },
  { value: 'PUBLISHER', label: '发布负责人', impact: '核验后发布、撤回和读取内容' },
  { value: 'CONSUMER', label: '内容使用者', impact: '按受众领取并反馈，无后台原文件读取权' },
  { value: 'VIEWER', label: '只读负责人', impact: '读取业务数据并导出，不可修改' },
]

/** 成员角色展示与邀请共用，所有者不能通过表单分配。 */
export function roleLabel(role: WorkspaceRole) {
  return role === 'OWNER' ? '空间所有者' : roleOptions.find(item => item.value === role)?.label ?? role
}

/** 显式拒绝只使用已知的协议权限，实际授权仍取服务端返回的成员权限。 */
export const permissionLabels: Record<WorkspacePermission, string> = {
  WORKSPACE_MANAGE_MEMBERS: '管理成员与空间策略', WORKSPACE_VIEW_AUDIT: '查看审计与监控',
  ASSET_READ: '读取资产', ASSET_WRITE: '编辑资产', ASSET_REVIEW: '审核资产',
  ASSET_PUBLISH: '发布资产', ASSET_WITHDRAW: '撤回资产', FILE_READ: '读取文件', FILE_WRITE: '上传文件',
  PLAN_READ: '查看计划', PLAN_MANAGE: '管理计划', COVERAGE_RUN: '计算覆盖率', GAP_READ: '查看缺口', GAP_MANAGE: '管理缺口',
  WORK_ORDER_READ: '查看制作单', WORK_ORDER_CREATE: '创建制作单', WORK_ORDER_EXECUTE: '执行制作单',
  WORK_ORDER_MANAGE: '管理制作单', WORK_ORDER_REVIEW: '审核稿件',
  RELEASE_READ: '查看发布清单', RELEASE_MANAGE: '编辑发布清单', RELEASE_CONTROL: '控制清单开放与撤回',
  CLAIM_READ: '查看领取记录', CLAIM_USE: '领取和使用', FEEDBACK_CREATE: '登记反馈',
  FEEDBACK_READ: '查看反馈', FEEDBACK_MANAGE: '处理反馈', EXPORT_DATA: '导出业务数据',
}

/** 成员与邀请表单共享本空间已加载的受众名称，不跨账号缓存。 */
export const audienceNamesKey: InjectionKey<Readonly<Ref<string[]>>> = Symbol('audience-names')

/** 受众组按协议使用英文逗号分隔，不改变组名大小写。 */
export function audienceGroups(value: string) {
  return [...new Set(value.split(',').map(item => item.trim()).filter(Boolean))]
}

/** 空集合表示取消受众分配，数量及长度与服务端保持一致。 */
export function audienceError(groups: string[]) {
  if (groups.length > 100) return '最多分配 100 个受众组'
  return groups.some(item => item.length > 160) ? '每个受众组名称不能超过 160 个字符' : ''
}
