import type { WorkOrder, WorkspacePermission, WorkOrderStatus } from '../types/api'

/** 工作台和看板沿用同一组状态文案，避免切页后含义改变。 */
export const workOrderLabels: Record<WorkOrderStatus, string> = {
  UNASSIGNED: '待分派',
  ASSIGNED: '待接单',
  IN_PROGRESS: '制作中',
  IN_REVIEW: '待审核',
  CHANGES_REQUESTED: '已退回',
  APPROVED: '审核通过',
  CANCELLED: '已取消',
  PUBLISHED: '已发布',
}

/** 只标记当前角色可以推进的任务，查看权限本身不产生待办。 */
export function actionable(order: WorkOrder, userId: string, permissions: WorkspacePermission[]) {
  if (order.status === 'UNASSIGNED') return permissions.includes('WORK_ORDER_MANAGE')
  if (order.status === 'IN_REVIEW') return order.reviewerId === userId && permissions.includes('WORK_ORDER_REVIEW')
  if (order.status === 'APPROVED') return permissions.includes('ASSET_PUBLISH')
  return order.assigneeId === userId && permissions.includes('WORK_ORDER_EXECUTE')
    && ['ASSIGNED', 'IN_PROGRESS', 'CHANGES_REQUESTED'].includes(order.status)
}
