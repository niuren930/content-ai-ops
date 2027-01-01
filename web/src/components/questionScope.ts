import type { MetricPeriod, ProductionFocus } from '../types/api'

/** 查询窗口内可以明确承接的业务范围。 */
export type Topic = 'document' | 'gaps' | 'units' | 'expiry' | 'production' | 'feedback'

/** 仅表达能由现有查询验证的条件，未识别的限定词不得成为新事实。 */
export interface QuestionScope {
  /** 按当前问题识别的业务工具。 */
  topic?: Topic
  /** 制作指标周期。 */
  period?: MetricPeriod
  /** 制作明细。 */
  focus?: ProductionFocus
  /** 清单中至少一项的去重使用情况。 */
  usage?: boolean
  /** 只看没有明确确认记录的项。 */
  unused?: boolean
  /** 计划基线是否只查本周。 */
  week?: boolean
  /** 反馈登记的自然日数。 */
  days?: number
  /** 单位中每个人都要完成。 */
  everyone?: boolean
  /** 是否按整包确认使用统计。 */
  confirmation?: boolean
  /** 是否只看已合格但未就绪的需求。 */
  pendingListing?: boolean
  /** 按服务端业务时钟计算的到期窗口。 */
  deadline?: 'EXPIRING' | 'EXPIRING_SOON' | 'EXPIRED'
  /** 只有明确消除冲突才允许查询。 */
  clarification?: string
}

/** 同一问题出现多个互斥口径时停止推断，不把问题送入正文查询。 */
export function interpretScope(raw: string, previous?: Topic): QuestionScope {
  const text = raw.replace(/\s+/g, '')
  if (!previous && /上次|上一个|上一份|上一类|刚才|继续追问|这份资料/.test(text)) return { clarification: '当前没有可沿用的查询范围，请先选择计划、清单或查找正式版。' }
  const delivery = /交付率|交付情况|应交|制作报告|制作统计|制作表现|按时交付/.test(text)
  const overdue = /延期|逾期|超期|未按时|未合格/.test(text)
  const late = /迟交|晚交/.test(text)
  const rework = /返工|退回次数|退回最多/.test(text)
  const review = /首审|首次审核|一审/.test(text)
  const periods = text.match(/(?:\d+|[一二三四五六七八九十两]+)(?:小时|天|周|个月)/g) ?? []
  const period = /上周/.test(text) ? 'LAST_WEEK' : /本周|这周/.test(text) ? 'THIS_WEEK'
    : ['30天', '三十天'].includes(periods[0] ?? '') ? 'LAST_30_DAYS' : /全部时间|所有时间/.test(text) ? 'ALL' : undefined
  const production = delivery || overdue || late || rework || review || /制作单|任务到期/.test(text)
  const feedback = /反馈|关闭率/.test(text)
  const readiness = /准备报告|准备率|覆盖率|备齐|发放缺口|准备情况/.test(text)
  const usage = /使用报告|使用率|领取率|下载人数|使用统计|没人使用|无人使用|没人确认|无人确认|未使用|没有人使用|未被使用|没有使用记录/.test(text)
  const everyone = /全员|所有人|每个人|还有人|全部成员/.test(text)
  const representative = /至少一人|按代表|代表呢|看代表|无人|没人|没有人/.test(text)
  const confirmed = /确认使用|整包确认|确认了|未确认|没确认|确认呢/.test(text)
  const units = everyone || representative || confirmed || /未领|领齐|领取|没领/.test(text)
  const pending = /待上架|未上架|没上架/.test(text)
  const missing = /缺件|缺口|缺几|还缺|缺少|为什么缺/.test(text)
  const expiry = (!production && /到期|过期|临期/.test(text)) || (previous === 'expiry' && periods.length > 0 && !feedback && !production)
  if ([units || usage, pending || missing || readiness, expiry, production, feedback].filter(Boolean).length > 1) return { clarification: '请一次核对一种业务，或点击下方快捷问题重新选择。' }
  if (feedback || (previous === 'feedback' && !production && !readiness && !units && !usage && !pending && !missing && !expiry)) {
    const days = /全部时间/.test(text) ? 0 : new Map([['7天', 7], ['七天', 7], ['30天', 30], ['三十天', 30], ['90天', 90], ['九十天', 90]]).get(periods[0] ?? '')
    if (/本周|上周|这周|本月|上月|昨天|今天/.test(text) || periods.length > 1 || (periods.length && !days)) return { clarification: '反馈可查近 7、30、90 天或全部时间。' }
    if (feedback || days != null) return { topic: 'feedback', days }
  }
  if (production || (previous === 'production' && period && !units && !usage && !pending && !missing && !readiness && !expiry)) {
    if ((overdue && late) || periods.length > 1 || [ /上周/.test(text), /本周|这周/.test(text), /30天|三十天/.test(text), /全部时间|所有时间/.test(text) ].filter(Boolean).length > 1 || /本月|上月|昨天|今天|下周/.test(text) || (periods.length && !period)) return { clarification: '请明确选择本周、上周、近 30 天或全部时间。' }
    const focus = overdue ? 'OVERDUE' : late ? 'LATE' : rework ? 'REWORK' : review ? 'FIRST_REVIEW' : delivery ? 'DELIVERY' : undefined
    return { topic: 'production', period, focus }
  }
  if (readiness || (previous === 'gaps' && period && !units && !usage && !expiry)) {
    if (periods.length || period === 'LAST_WEEK' || period === 'LAST_30_DAYS' || /上月|本月|今天/.test(text)) return { clarification: '按期准备率可查全计划或本周截止基线。' }
    return { topic: 'gaps', week: period === 'THIS_WEEK', pendingListing: pending }
  }
  if (usage && (period || periods.length)) return { clarification: '清单使用按开放以来的累计记录统计，请选择清单核对。' }
  if (usage && !everyone && !/单位|门店/.test(text)) return { topic: 'units', usage: true, unused: /没人|无人|未使用|未被使用|没有人|没有使用记录/.test(text) }
  if (units) {
    if (everyone && representative) return { clarification: '请分别查询代表和全员两种口径。' }
    return { topic: 'units', everyone: everyone ? true : representative ? false : undefined,
      confirmation: confirmed ? true : /领齐|领取|未领|没领/.test(text) ? false : undefined }
  }
  if (expiry) {
    const expired = /已过期|已到期|已经到期|已经过期/.test(text)
    const soon = ['48小时', '四十八小时', '两天', '2天'].includes(periods[0] ?? '')
    const week = ['7天', '七天', '一周', '1周'].includes(periods[0] ?? '')
    if (periods.length > 1 || (periods.length && (expired || (!soon && !week))) || /今天|明天|本周|下周|本月|下月|过去|最近/.test(text)) {
      return { clarification: '请明确选择未来 7 天、未来 48 小时或已到期。' }
    }
    return { topic: 'expiry', deadline: expired ? 'EXPIRED' : soon ? 'EXPIRING_SOON' : 'EXPIRING' }
  }
  if (pending && missing) return { clarification: '请分别查询缺件和待上架明细。' }
  if (pending || missing) return { topic: 'gaps', pendingListing: pending }
  return {}
}
