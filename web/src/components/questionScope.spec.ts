import { describe, expect, it } from 'vitest'
import { interpretScope, type QuestionScope, type Topic } from './questionScope'

/** 只检查可观察的范围解析，不把这些语句当成模型问答准确率样本。 */
const cases: [string, Topic | undefined, QuestionScope][] = [
  ['哪些单位还没有人领齐？', undefined, { topic: 'units', everyone: false, confirmation: false }],
  ['只看全员', 'units', { topic: 'units', everyone: true, confirmation: undefined }],
  ['确认使用呢？', 'units', { topic: 'units', everyone: undefined, confirmation: true }],
  ['换成按代表', 'units', { topic: 'units', everyone: false, confirmation: undefined }],
  ['所有人确认使用呢？', 'units', { topic: 'units', everyone: true, confirmation: true }],
  ['领取情况呢？', 'units', { topic: 'units', everyone: undefined, confirmation: false }],
  ['计划还缺几份？', undefined, { topic: 'gaps', pendingListing: false }],
  ['只看待上架', 'gaps', { topic: 'gaps', pendingListing: true }],
  ['已过期的呢？', 'expiry', { topic: 'expiry', deadline: 'EXPIRED' }],
  ['未来 48 小时内到期', undefined, { topic: 'expiry', deadline: 'EXPIRING_SOON' }],
  ['只看两天内', 'expiry', { topic: 'expiry', deadline: 'EXPIRING_SOON' }],
  ['未来四十八小时内到期的呢？', 'expiry', { topic: 'expiry', deadline: 'EXPIRING_SOON' }],
  ['未来 7 天到期', undefined, { topic: 'expiry', deadline: 'EXPIRING' }],
  ['未来一周', 'expiry', { topic: 'expiry', deadline: 'EXPIRING' }],
  ['七天内到期', 'expiry', { topic: 'expiry', deadline: 'EXPIRING' }],
  ['本周按期准备率是多少？', undefined, { topic: 'gaps', week: true, pendingListing: false }],
  ['生成内容准备报告', undefined, { topic: 'gaps', week: false, pendingListing: false }],
  ['全部时间制作报告', undefined, { topic: 'production', period: 'ALL', focus: 'DELIVERY' }],
  ['生成清单使用报告', undefined, { topic: 'units', usage: true, unused: false }],
  ['有效覆盖率', undefined, { topic: 'gaps', week: false, pendingListing: false }],
  ['本周首审通过率是多少？', undefined, { topic: 'production', focus: 'FIRST_REVIEW', period: 'THIS_WEEK' }],
  ['上周呢？', 'production', { topic: 'production', period: 'LAST_WEEK' }],
  ['哪些任务逾期未合格？', 'production', { topic: 'production', focus: 'OVERDUE' }],
  ['近 30 天里哪类内容返工最多？', undefined, { topic: 'production', focus: 'REWORK', period: 'LAST_30_DAYS' }],
  ['按期交付率', undefined, { topic: 'production', focus: 'DELIVERY' }],
  ['全部时间有多少迟交？', undefined, { topic: 'production', focus: 'LATE', period: 'ALL' }],
  ['哪些资料发布后还没人确认使用？', 'units', { topic: 'units', usage: true, unused: true }],
  ['这张清单领取率是多少？', undefined, { topic: 'units', usage: true, unused: false }],
  ['近七天反馈关闭率', undefined, { topic: 'feedback', days: 7 }],
  ['近90天呢？', 'feedback', { topic: 'feedback', days: 90 }],
  ['会员价是多少？', undefined, {}],
  ['耗材更换后 48 小时可以开机吗？', undefined, {}],
]

describe('快捷问题和追问的明确条件', () => {
  it.each(cases)('%s', (text, topic, expected) => {
    expect(interpretScope(text, topic)).toEqual(expected)
  })
  it.each(['按代表还是全员？', '未领取的还有哪些缺件？', '查询待上架和缺件', '一周内和已到期', '17 天内到期', '未来 148 小时到期', '明天到期', '上次的清单', '只看上一类', '上周和本周首审通过率', '近130天制作交付率', '近17天反馈', '本周使用率', '本月准备率', '上周首审与领取率'])('存在歧义时要求明确范围 %s', text => {
    const result = interpretScope(text)
    expect(result.topic).toBeUndefined()
    expect(result.clarification).toBeTruthy()
  })
})
