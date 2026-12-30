import type { CoverageView } from '../types/api'
import type { PlatformApi } from './platform'
import { collectPages, pageSize } from './pagination'

/** 计划、需求及制作单选项共用同一分页逻辑。 */
export { collectPages as planningItems }

/** 计划分析与派单共用同一批缺口。只有具备独立缺口读取权限时才补查后续页。 */
export async function withPlanGaps(api: PlatformApi, workspaceId: string, planId: string,
  view: CoverageView, canReadGaps: boolean, current?: () => boolean): Promise<CoverageView> {
  if (view.plan.workspaceId !== workspaceId || view.plan.id !== planId
    || (view.run && (view.run.workspaceId !== workspaceId || view.run.planId !== planId))) {
    throw new Error('覆盖结果与当前计划不匹配，请重新读取。')
  }
  const gaps = canReadGaps && view.gaps.length >= pageSize
    ? await collectPages((page, size) => api.listGaps(workspaceId, planId, page, size), gap => gap.id, current, view.gaps)
    : view.gaps
  return {
    ...view,
    stale: Boolean(view.stale || (view.run && view.run.planRevisionNo !== view.plan.revisionNo)),
    gaps: gaps.filter(gap => gap.workspaceId === workspaceId && gap.planId === planId),
  }
}
