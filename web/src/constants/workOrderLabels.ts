import type { WorkOrderStatus } from '../types/api'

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
