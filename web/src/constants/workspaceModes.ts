import type { WorkspaceFeature, WorkspaceMode } from '../types/api'

/** 工作空间开关顺序与接口返回顺序一致。 */
export const features = [
  { key: 'PLANNING', name: '计划与缺口', hint: '安排内容需求，查看覆盖情况和待补内容。', icon: 'planning' },
  { key: 'WORK_ORDERS', name: '制作与审核', hint: '从缺口派单、交稿并逐项审核。', icon: 'work-orders' },
  { key: 'DISTRIBUTION', name: '发布与领取', hint: '按计划发布清单，管理渠道回执与领取。', icon: 'distribution' },
  { key: 'FEEDBACK', name: '反馈与统计', hint: '收集反馈，跟进处理并查看反馈统计。', icon: 'feedback' },
  { key: 'EXPORT', name: '数据导出', hint: '在报表中导出成员有权查看的数据。', icon: 'uploads' },
] as const

/** 三种起点只影响功能组合，用户权限以服务端为准。 */
export const modes = {
  SIMPLE: { name: '简洁', hint: '个人或小团队，专注上传和整理内容。', icon: 'assets' },
  TEAM: { name: '团队协作', hint: '按计划分工制作、审核、分发和收集反馈。', icon: 'members' },
  ENTERPRISE: { name: '企业治理', hint: '开启全部模块，包括授权范围内的数据导出。', icon: 'settings' },
} as const

/** 每次返回独立草稿，避免调整开关改变预设。 */
export function preset(mode: WorkspaceMode): WorkspaceFeature[] {
  if (mode === 'SIMPLE') return []
  return features.map(row => row.key).filter(key => mode === 'ENTERPRISE' || key !== 'EXPORT')
}

/** 制作、分发均依赖计划，创建和设置保持一致。 */
export function requiresPlanning(enabled: WorkspaceFeature[]) {
  return enabled.includes('WORK_ORDERS') || enabled.includes('DISTRIBUTION')
}

/** 开启依赖模块时补齐计划，不级联关闭其他功能。 */
export function toggleFeature(enabled: WorkspaceFeature[], key: WorkspaceFeature): WorkspaceFeature[] {
  if (key === 'PLANNING' && requiresPlanning(enabled)) return enabled
  if (enabled.includes(key)) return enabled.filter(item => item !== key)
  const next = [...enabled, key]
  if (requiresPlanning(next) && !next.includes('PLANNING')) next.unshift('PLANNING')
  return next
}

/** 忽略模块的存储顺序。 */
export function sameFeatures(left: WorkspaceFeature[], right: WorkspaceFeature[]) {
  return left.length === right.length && left.every(key => right.includes(key))
}
