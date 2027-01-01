import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { CoverageRun } from '../types/api'
import type { PlatformApi } from '../api/platform'
import { ApiError } from '../api/client'
import IndustryInsights from './IndustryInsights.vue'
import ReportSetup from './ReportSetup.vue'

/** 原计划与可复核的覆盖批次。 */
const run: CoverageRun = {
  id: 'r1', planId: 'p', workspaceId: 'w', status: 'COMPLETED', runNumber: 1, planRevisionNo: 2, inputWatermark: { industrySnapshots: 1 },
  rulesVersion: 'CORE-COVERAGE-4', asOf: '2026-01-01T00:00:00Z', createdBy: 'operator', createdAt: '2026-01-01T00:00:00Z', channelReadinessStatus: 'READY',
  summary: { requirementCount: 2, requiredRequirementCount: 2, requiredQuantity: 5, eligibleQuantity: 2, readyQuantity: 0, missingQuantity: 3, pendingListingQuantity: 2, fullyCovered: false },
}
/** 只读模板，预览不产生确认作业。 */
const option = { key: 'demo.preparation', title: '区域备齐报告', feedback: false, units: false } as const
/** 以组内和总计不同的比例验证前端不会平均百分比。 */
function metric(value: number) { return { key: 'demo.rate', version: 1, unit: 'PERCENT', value } }
/** 仅允许西区使用第一条缺件证据。 */
const snapshot = {
  name: '区域资料', module: 'demo', epoch: 3, behavior: 1,
  policy: { dimensions: { region: '地区' }, formulas: [{ key: 'demo.rate', label: '合格率', unit: '份' }],
    templates: [option], tools: [{ key: 'demo.query', description: '查询缺件' }] },
  totals: [metric(40)], groups: [{ values: { region: '西区' }, metrics: [metric(0)], revisionIds: ['west'] },
    { values: { region: '东区' }, metrics: [metric(100)], revisionIds: ['east'] }],
}
/** 各组证据属于同一批次。 */
const data = { runId: 'r1', runNumber: 1, asOf: '2026-01-01T00:00:00Z', timezone: 'UTC', snapshots: [snapshot], stale: false,
  evidence: [{ revisionId: 'west', title: '西区手册', missing: 3, pending: 0, exclusions: [{ reason: 'INDUSTRY_REVIEW', count: 2 }] },
    { revisionId: 'east', title: '东区手册', missing: 0, pending: 2, exclusions: [] }] }
/** 隔离每次查询与目录权限。 */
function client() {
  const industryInsights = vi.fn().mockResolvedValue(data)
  const queryIndustry = vi.fn()
  const templates = vi.fn().mockResolvedValue([option])
  const api = { industryInsights, queryIndustry, reports: () => ({ templates }),
    listPlans: vi.fn().mockResolvedValue({ items: [{ id: 'p', workspaceId: 'w', title: '计划' }] }),
    listCoverageRuns: vi.fn().mockResolvedValue({ items: [{ ...run, id: 'foreign', workspaceId: 'other' }, run] }) } as unknown as PlatformApi
  return { api, industryInsights, queryIndustry, templates }
}

describe('行业统计与报告', () => {
  it('按原条件核对证据，切换后不接收迟到的上一组答案，报告使用整份配置', async () => {
    const { api, queryIndustry } = client()
    const page = mount(IndustryInsights, { props: { api, run, busy: false } })
    await flushPromises()
    expect(page.text()).toContain('40.0%')
    await page.get('select').setValue('0')
    expect(page.get('details').text()).toContain('行业证据待核验 × 2')
    expect(page.get('details').text()).not.toContain('东区手册')
    let finish!: (value: object) => void
    queryIndustry.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    await page.get('.query button').trigger('click')
    expect(queryIndustry).toHaveBeenCalledWith('w', 'p', 'r1', { key: 'demo.query', epoch: 3, group: 0, status: 'MISSING' })
    await page.get('select').setValue('1')
    finish({ runId: 'r1', key: 'demo.query', epoch: 3, behavior: 1, status: 'MISSING', revisionIds: ['west'] })
    await flushPromises()
    expect(page.text()).toContain('100.0%')
    expect(page.find('.answer').exists()).toBe(false)
    expect(page.get('.secondary').text()).toContain('全部分组')
    await page.get('.secondary').trigger('click')
    expect(page.emitted('prepareReport')).toEqual([[{ template: option.key, bindingEpoch: 3, sourceId: 'p', runId: 'r1', details: true, feedback: false }]])
    page.unmount()
  })
  it('历史只在展开时读取，过时和停用时不提供查询或报告入口', async () => {
    const { api, templates, industryInsights } = client()
    templates.mockResolvedValue([])
    const page = mount(IndustryInsights, { props: { api, run, busy: false, collapsed: true, stale: true } })
    expect(industryInsights).not.toHaveBeenCalled()
    await page.get('button').trigger('click'); await flushPromises()
    expect(page.text()).toContain('历史数据')
    expect(page.text()).toContain('40.0%')
    expect(page.find('.query,.secondary').exists()).toBe(false)
    page.unmount()
  })
  it('撤权后清除证据，不能把 403 显示为暂无缺件', async () => {
    const { api, queryIndustry } = client()
    queryIndustry.mockRejectedValue(new ApiError('读取权限已变化', 403, 'FORBIDDEN', 'test'))
    const page = mount(IndustryInsights, { props: { api, run, busy: false } })
    await flushPromises()
    await page.get('.query button').trigger('click'); await flushPromises()
    expect(page.get('[role=alert]').text()).toContain('读取权限已变化')
    expect(page.text()).not.toMatch(/西区手册|40.0%|没有符合条件/)
    page.unmount()
  })
  it('报告带入原代次，多个配置不可默认合并，排除其他空间批次', async () => {
    const { api, industryInsights } = client()
    industryInsights.mockResolvedValue({ ...data, snapshots: [snapshot, { ...snapshot, epoch: 4, behavior: 2 }] })
    const props = { api, workspaceId: 'w', options: [option], initial: { template: option.key, sourceId: 'p', runId: 'r1', bindingEpoch: 4, details: true, feedback: false }, regenerate: false, busy: false }
    const form = mount(ReportSetup, { props })
    await flushPromises()
    expect(form.find('[value="foreign"]').exists()).toBe(false)
    expect(form.emitted('preview')).toBeUndefined()
    await form.get('form').trigger('submit')
    expect(form.emitted('preview')).toEqual([[props.initial]])
    form.unmount()
    const other = mount(ReportSetup, { props: { ...props, initial: { ...props.initial, bindingEpoch: undefined } } })
    await flushPromises()
    expect(other.get('button[type=submit]').attributes('disabled')).toBeDefined()
    await other.get('form').trigger('submit')
    expect(other.emitted('preview')).toBeUndefined()
    other.unmount()
  })
})
