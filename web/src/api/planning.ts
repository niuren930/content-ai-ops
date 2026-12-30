import type { CoverageView, PageResult } from '../types/api'
import type { PlatformApi } from './platform'

/** 计划接口单页上限，覆盖视图内嵌的缺口列表同样只提供前 100 条。 */
const pageSize = 100

/** 汇总当前空间的分页选项。切换计划后停止翻页，重复页不再继续请求。 */
export async function planningItems<T>(
  read: (page: number, size: number) => Promise<PageResult<T>>,
  key: (item: T) => string,
  current: () => boolean = () => true,
  initial?: T[],
) {
  const items = new Map(initial?.map(item => [key(item), item]))
  for (let page = initial ? 1 : 0; current(); page++) {
    const result = await read(page, pageSize)
    if (!current()) break
    const previous = items.size
    for (const item of result.items) items.set(key(item), item)
    if (!result.hasMore || previous === items.size) break
  }
  return [...items.values()]
}

/** 计划分析与派单共用同一批缺口。只有具备独立缺口读取权限时才补查后续页。 */
export async function withPlanGaps(api: PlatformApi, workspaceId: string, planId: string,
  view: CoverageView, canReadGaps: boolean, current?: () => boolean): Promise<CoverageView> {
  if (view.plan.workspaceId !== workspaceId || view.plan.id !== planId
    || (view.run && (view.run.workspaceId !== workspaceId || view.run.planId !== planId))) {
    throw new Error('覆盖结果与当前计划不匹配，请重新读取。')
  }
  const gaps = canReadGaps && view.gaps.length >= pageSize
    ? await planningItems((page, size) => api.listGaps(workspaceId, planId, page, size), gap => gap.id, current, view.gaps)
    : view.gaps
  return {
    ...view,
    stale: Boolean(view.stale || (view.run && view.run.planRevisionNo !== view.plan.revisionNo)),
    gaps: gaps.filter(gap => gap.workspaceId === workspaceId && gap.planId === planId),
  }
}
