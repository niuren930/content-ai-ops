import type { WorkspaceRole } from '../types/api'

/** 直接添加、邀请与配置使用相同的角色和权限影响说明。 */
export const roleOptions: { value: WorkspaceRole; label: string; impact: string }[] = [
  { value: 'ADMIN', label: '管理员', impact: '管理成员和审计元数据' },
  { value: 'OPERATOR', label: '运营负责人', impact: '登记、编辑和读取资产文件' },
  { value: 'PRODUCER', label: '制作人', impact: '制作草稿和上传文件，无发布权' },
  { value: 'REVIEWER', label: '审核人', impact: '读取并审核受派稿件，不可自审或直接发布' },
  { value: 'PUBLISHER', label: '发布负责人', impact: '核验后发布、撤回和读取内容' },
  { value: 'CONSUMER', label: '内容使用者', impact: '不授予后台原文件读取权' },
  { value: 'VIEWER', label: '只读负责人', impact: '读取资产文件，不可修改' },
]
