import type { PageKey, WorkspacePermission } from '../types/api'

/** 一个页面可由任意一项有效权限开放。角色名称、空间模式不参与页面授权。 */
interface PageEntry {
  /** 沿用原路由，保证旧链接可访问。 */
  key: PageKey
  /** 主导航或设置中心展示名称。 */
  label: string
  /** 无要求仅用于首页。 */
  any: WorkspacePermission[]
  /** 将低频管理操作统一收在设置中。 */
  group: 'main' | 'team' | 'settings'
}

/** 服务端计算有效权限后，菜单、设置分区和深链接共用这份索引。 */
const pages: PageEntry[] = [
  { key: 'overview', label: '首页', any: [], group: 'main' },
  { key: 'assets', label: '内容库', any: ['ASSET_READ'], group: 'main' },
  { key: 'uploads', label: '上传记录', any: ['FILE_WRITE'], group: 'main' },
  { key: 'work-orders', label: '协作任务', any: ['WORK_ORDER_READ'], group: 'team' },
  { key: 'planning', label: '内容计划', any: ['PLAN_READ'], group: 'team' },
  { key: 'distribution', label: '内容分发', any: ['RELEASE_READ', 'CLAIM_READ'], group: 'team' },
  { key: 'reports', label: '报告中心', any: ['PLAN_READ', 'WORK_ORDER_READ'], group: 'team' },
  { key: 'feedback', label: '反馈与统计', any: ['FEEDBACK_READ', 'EXPORT_DATA'], group: 'team' },
  { key: 'settings', label: '系统设置', any: ['WORKSPACE_MANAGE_MEMBERS'], group: 'settings' },
  { key: 'members', label: '成员与权限', any: ['WORKSPACE_MANAGE_MEMBERS'], group: 'settings' },
  { key: 'audit', label: '审计记录', any: ['WORKSPACE_VIEW_AUDIT'], group: 'settings' },
]

/** 未登记的页面默认不可见，具体内容仍由接口复核。 */
export function canVisit(key: PageKey, permissions: WorkspacePermission[], canReadTargetProgress = false) {
  if (key === 'reports' && canReadTargetProgress && permissions.includes('CLAIM_READ') && permissions.includes('RELEASE_READ')) return true
  const page = pages.find(item => item.key === key)
  return !!page && (!page.any.length || page.any.some(permission => permissions.includes(permission)))
}

/** 仅有领取或导出等单项能力时，说明点击后真正可用的操作。 */
export function workspaceMenu(permissions: WorkspacePermission[], canReadTargetProgress = false) {
  return pages.filter(item => canVisit(item.key, permissions, canReadTargetProgress)).map(item => {
    if (item.key === 'feedback' && !permissions.includes('FEEDBACK_READ')) return { ...item, label: '业务导出' }
    if (item.key === 'distribution' && !permissions.includes('RELEASE_READ')) return { ...item, label: '领取中心' }
    if (item.key === 'uploads' && !permissions.includes('ASSET_READ')) return { ...item, label: '上传文件' }
    return item
  })
}
