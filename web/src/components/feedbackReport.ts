import type { FeedbackStatus, FeedbackView } from '../types/api'

/** 列表、分布图和详情使用相同的状态名。 */
export const feedbackStatuses: Record<FeedbackStatus, string> = {
  OPEN: '待处理', TRIAGED: '已分流', ACTIONED: '已转行动', CLOSED: '已关闭', REJECTED: '不采纳',
}

/** 报表和明细共享筛选口径，日期均为工作空间自然日，含首尾。 */
export interface FeedbackScope {
  /** 最早登记日。 */
  start: string
  /** 最晚登记日。 */
  end: string
  /** 是否关联领取记录。 */
  source: '' | 'linked' | 'direct'
  /** 精确匹配场景，不使用模糊搜索替代。 */
  scenario?: string
  /** 报表选中的状态分组。 */
  status?: FeedbackStatus | 'pending'
}

/** 预先计算登记日期，避免每次筛选重新格式化所有时间。 */
export function datedFeedback(rows: FeedbackView[], timezone: string) {
  const day = new Intl.DateTimeFormat('sv-SE', { timeZone: timezone || 'UTC', dateStyle: 'short' })
  return rows.map(row => ({ row, date: day.format(new Date(row.createdAt)) }))
}

/** 日期以日历序号相加，不让夏令时改变自然日边界。 */
const dayMs = 86_400_000
/** 平移已在工作空间内确定的日期。 */
export function shiftDate(date: string, days: number) {
  return new Date(Date.parse(date) + days * dayMs).toISOString().slice(0, 10)
}

/** 仍需继续跟进的反馈，包括已登记行动但未关闭的记录。 */
export function pending(status: FeedbackStatus) {
  return status !== 'CLOSED' && status !== 'REJECTED'
}

/** 点击图表后按完全相同的范围恢复明细。 */
export function inScope({ row, date }: ReturnType<typeof datedFeedback>[number], scope: FeedbackScope) {
  return date >= scope.start && date <= scope.end
    && (!scope.source || Boolean(row.claimId) === (scope.source === 'linked'))
    && (!scope.scenario || row.scenario === scope.scenario)
    && (!scope.status || (scope.status === 'pending' ? pending(row.status) : row.status === scope.status))
}

/** 将连续自然日分成至多十组，补齐无反馈的日期，末组截到截止日。 */
export function trendBuckets(rows: Array<{ date: string, count?: number }>, { start, end }: FeedbackScope) {
  const first = Date.parse(start)
  const days = (Date.parse(end) - first) / dayMs + 1
  const step = Math.ceil(days / 10)
  const buckets = Array.from({ length: Math.ceil(days / step) }, (_, index) => ({
    start: shiftDate(start, index * step),
    end: shiftDate(start, Math.min(days, (index + 1) * step) - 1),
    count: 0,
  }))
  for (const { date, count = 1 } of rows) {
    const bucket = buckets[Math.floor((Date.parse(date) - first) / dayMs / step)]
    if (bucket) bucket.count += count
  }
  return { step, buckets, peak: Math.max(1, ...buckets.map(item => item.count)) }
}
