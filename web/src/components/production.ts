import type { MetricPeriod, ProductionFocus, ProductionQuery, ProductionReport, ReleaseView, UsageReport } from '../types/api'

/** 制作窗口与后端自然日枚举一一对应。 */
export const periodLabels: Record<MetricPeriod, string> = { THIS_WEEK: '本周', LAST_WEEK: '上周', LAST_30_DAYS: '近 30 天', ALL: '全部时间' }
/** 明细条件不改变上方汇总。 */
export const productionFocusLabels: Record<ProductionFocus, string> = {
  DELIVERY: '应交任务', OVERDUE: '逾期未合格', LATE: '迟交已合格', FIRST_REVIEW: '首次审核', REWORK: '有退回记录',
}
/** 异步结果除请求代次外还要核对空间和筛选。 */
export function checkProduction(report: ProductionReport, workspace: string, query: ProductionQuery, page: number) {
  if (report.workspaceId !== workspace || report.window.period !== query.period || report.focus !== query.focus
    || (report.typeCode ?? '') !== (query.typeCode ?? '') || report.evidence.page !== page) throw new Error('制作指标与当前查询范围不符，请刷新。')
  return report
}
/** 旧修订的使用统计不能混入新清单。 */
export function checkUsage(report: UsageReport, release: ReleaseView) {
  if (report.workspaceId !== release.workspaceId || report.releaseId !== release.id || report.revisionId !== release.revision.id
    || report.revisionNo !== release.currentRevisionNo) throw new Error('清单修订已变化，请重新选择清单。')
  return report
}
