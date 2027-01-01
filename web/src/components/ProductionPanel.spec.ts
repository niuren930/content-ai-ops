import { mount, flushPromises } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Metric, ProductionReport } from '../types/api'
import ProductionPanel from './ProductionPanel.vue'
import ReadinessOverview from './ReadinessOverview.vue'

/** 演示有样本的零分，避免与未知混淆。 */
const zero: Metric = { key: 'core.first_pass', version: 1, unit: 'PERCENT', numerator: 0, denominator: 2, value: 0 }
/** 同一空间业务时区下的观察范围。 */
const window = { period: 'THIS_WEEK' as const, timezone: 'UTC', observedAt: '2027-01-01T00:00:00Z' }
/** 分页只保留当前页的任务显示名。 */
const report: ProductionReport = {
  workspaceId: 'w', window, restricted: false, focus: 'DELIVERY', firstPass: zero,
  delivery: { ...zero, key: 'core.delivery_ontime', numerator: 1, value: 50 },
  rework: { ...zero, key: 'core.rework_mean', unit: 'MEAN', numerator: 3, value: 1.5 },
  late: 0, overdue: 1, upcoming: 0, inProgress: 1, assignees: { p: '制作甲' },
  byType: ['guide', 'case'].map(typeCode => ({ typeCode, due: 1, onTime: 0, late: 0, overdue: 1, reviewed: 1, firstPassed: 0, returns: 1, inProgress: 1 })),
  evidence: { page: 0, size: 10, hasMore: true, items: [{ id: 'a', title: '甲校区期中资料', typeCode: 'guide', status: 'IN_PROGRESS', assigneeId: 'p', dueAt: window.observedAt, returns: 1 }] },
}

describe('运营指标与原始证据', () => {
  it('显示并列首位，翻页后更换周期会取消旧请求，不能显示旧人员或任务', async () => {
    let finish!: (data: ProductionReport) => void
    const later = new Promise<ProductionReport>(resolve => { finish = resolve })
    const productionReport = vi.fn().mockResolvedValueOnce(report).mockReturnValueOnce(later).mockResolvedValueOnce({ ...report, window: { ...window, period: 'LAST_WEEK' }, evidence: { ...report.evidence, items: [] } })
    const view = mount(ProductionPanel, { props: { api: { productionReport } as unknown as PlatformApi, workspaceId: 'w' } })
    await flushPromises()
    expect(view.text()).toContain('指南（guide）、案例（case）')
    expect(view.text()).toContain('制作甲')
    await view.get('[aria-label=下一页]').trigger('click')
    expect(view.text()).not.toContain('制作甲')
    await view.get('select').setValue('LAST_WEEK')
    await flushPromises()
    expect(productionReport.mock.calls[1]![4].aborted).toBe(true)
    expect(productionReport).toHaveBeenLastCalledWith('w', { period: 'LAST_WEEK', focus: 'DELIVERY', typeCode: '' }, 0, 10, expect.any(AbortSignal))
    finish({ ...report, evidence: { ...report.evidence, page: 1 } })
    await flushPromises()
    expect(view.text()).toContain('上周制作与审核')
    expect(view.text()).not.toContain('甲校区期中资料')
    view.unmount()
  })
  it('不同空间的响应不展示，刷新后可以选择具体类型和任务', async () => {
    const productionReport = vi.fn().mockResolvedValueOnce({ ...report, workspaceId: 'other' }).mockResolvedValueOnce(report)
      .mockResolvedValueOnce({ ...report, typeCode: 'guide' })
    const view = mount(ProductionPanel, { props: { api: { productionReport } as unknown as PlatformApi, workspaceId: 'w' } })
    await flushPromises()
    expect(view.text()).not.toContain('制作甲')
    expect(view.get('[role=alert]').text()).toContain('与当前查询范围不符')
    await view.get('.inline-form button').trigger('click')
    await flushPromises()
    await view.get('.types button').trigger('click')
    await flushPromises()
    expect(productionReport.mock.calls.at(-1)?.[1].typeCode).toBe('guide')
    await view.get('article button').trigger('click')
    expect(view.emitted('open')).toEqual([['a']])
    view.unmount()
  })
  it('本周留档待核验时不展示部分比率，过时批次另标', async () => {
    const baseline = { window, due: 2, upcoming: 1, unverified: 1, added: 1, onTime: { ...zero, key: 'core.ontime_rate' } }
    const view = mount(ReadinessOverview, { props: { week: true, stale: true, metrics: {
      coverage: { ...zero, key: 'core.coverage_rate' }, readiness: { ...zero, key: 'core.readiness_rate' },
      gapUnits: { ...zero, key: 'core.gap_units', value: 3 }, gapItems: { ...zero, key: 'core.gap_items', value: 2 },
      all: baseline, week: { ...baseline, onTime: { key: 'core.ontime_rate', unit: 'PERCENT', version: 1, reason: 'UNVERIFIED' } },
    } } })
    expect(view.text()).toContain('上次覆盖率')
    expect(view.text()).toContain('发放缺口 2 项 · 3 份')
    expect(view.get('[data-metric="core.ontime_rate"]').text()).toContain('待核验')
    expect(view.get('[data-metric="core.ontime_rate"]').text()).not.toContain('%')
    await view.setProps({ week: false })
    expect(view.get('[data-metric="core.ontime_rate"]').text()).toContain('0.0%')
    view.unmount()
  })
})
