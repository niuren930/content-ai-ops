import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { CoverageView, Plan, RequirementSnapshot } from '../types/api'
import PlanningPanel from './PlanningPanel.vue'

const workspaceId = 'workspace-a'
const plan: Plan = {
  id: 'plan-a', workspaceId, title: '期中复习资料准备', purpose: 'EXTERNAL',
  audience: 'consultants', channel: 'LOCAL', region: 'CN', timezone: 'Asia/Shanghai',
  useFrom: '2026-12-10T01:00:00Z', useUntil: '2026-12-20T01:00:00Z',
  preparationDeadline: '2026-12-07T01:00:00Z', ownerId: 'owner', status: 'ACTIVE',
  revisionNo: 2, createdBy: 'owner', createdAt: '2026-12-01T00:00:00Z',
  updatedBy: 'owner', updatedAt: '2026-12-02T00:00:00Z', lockVersion: 1,
}
const requirement: RequirementSnapshot = {
  requirementId: 'requirement-a', workspaceId, planId: plan.id, stableKey: 'guide',
  status: 'ACTIVE', revisionId: 'revision-a', revisionNo: 1, title: '期中复习指南',
  typeCode: 'guide', quantity: 2, required: true, deadlineAt: '2026-12-08T01:00:00Z',
  acceptanceItems: ['CONTENT_CORRECT'], changeReason: '首次创建',
  revisionCreatedBy: 'owner', revisionCreatedAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z', lockVersion: 0,
}
const coverage: CoverageView = {
  plan,
  run: {
    id: 'run-a', workspaceId, planId: plan.id, planRevisionNo: 2, runNumber: 1,
    rulesVersion: 'CORE-COVERAGE-1', asOf: '2026-12-03T00:00:00Z',
    inputWatermark: {}, channelReadinessStatus: 'NOT_CONNECTED',
    summary: {
      requirementCount: 1, requiredRequirementCount: 1, requiredQuantity: 2,
      eligibleQuantity: 1, readyQuantity: 1, missingQuantity: 1,
      pendingListingQuantity: 0, fullyCovered: false, emptyReason: null,
    },
    status: 'COMPLETED', createdBy: 'operator', createdAt: '2026-12-03T00:00:00Z',
  },
  lines: [{
    id: 'line-a', requirementId: requirement.requirementId,
    requirementRevisionId: requirement.revisionId, stableKey: 'guide',
    title: requirement.title, typeCode: 'guide', required: true,
    deadlineAt: requirement.deadlineAt, requiredQuantity: 2, eligibleQuantity: 1,
    readyQuantity: 1, missingQuantity: 1, pendingListingQuantity: 0,
    exclusions: [{ reason: 'DUPLICATE_CONTENT', count: 1 }],
    selectedVersionIds: ['version-a'],
    selectedAssetIds: ['asset-a'],
  }],
  gaps: [{
    id: 'gap-a', workspaceId, planId: plan.id, requirementId: requirement.requirementId,
    requirementRevisionId: requirement.revisionId, latestRunId: 'run-a', stableKey: 'guide',
    audience: 'consultants', status: 'OPEN', episode: 1, missingQuantity: 1,
    reservedQuantity: 0, fulfilledQuantity: 0, availableQuantity: 1,
    lastClosedAt: null, closedAt: null, createdAt: '2026-12-03T00:00:00Z',
    updatedAt: '2026-12-03T00:00:00Z', lockVersion: 0,
  }],
}
describe('PlanningPanel', () => {
  function deferred<T>() {
    let resolve!: (value: T) => void
    const promise = new Promise<T>((done) => { resolve = done })
    return { promise, resolve }
  }

  it('shows coverage exclusions and opens the gap work-order entry', async () => {
    const api = {
      listPlans: vi.fn().mockResolvedValue({ items: [plan], page: 0, size: 100, hasMore: false }),
      listRequirements: vi.fn().mockResolvedValue({ items: [requirement], page: 0, size: 100, hasMore: false }),
      getCoverage: vi.fn().mockResolvedValue(coverage),
    } as unknown as PlatformApi
    const wrapper = mount(PlanningPanel, {
      props: {
        api, workspaceId, timezone: 'Asia/Shanghai',
        permissions: ['PLAN_READ', 'PLAN_MANAGE', 'COVERAGE_RUN', 'WORK_ORDER_CREATE'],
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('期中复习资料准备')
    expect(wrapper.text()).toContain('同内容去重')
    expect(wrapper.text()).toContain('最新回执已核验')
    const createButton = wrapper.findAll('button').find((button) => button.text() === '创建制作单')
    await createButton!.trigger('click')
    expect(wrapper.emitted('openWorkOrder')?.[0]?.[0]).toEqual({
      gapId: 'gap-a', planId: 'plan-a', requirementRevisionId: 'revision-a',
    })
    const assetButton = wrapper.findAll('button').find((button) => button.text() === '查看资产')
    await assetButton!.trigger('click')
    expect(wrapper.emitted('openAsset')?.[0]).toEqual(['asset-a'])
  })

  it('keeps planning controls hidden for a read-only member', async () => {
    const api = {
      listPlans: vi.fn().mockResolvedValue({ items: [plan], page: 0, size: 100, hasMore: false }),
      listRequirements: vi.fn().mockResolvedValue({ items: [requirement], page: 0, size: 100, hasMore: false }),
      getCoverage: vi.fn().mockResolvedValue(coverage),
    } as unknown as PlatformApi
    const wrapper = mount(PlanningPanel, {
      props: {
        api, workspaceId, timezone: 'Asia/Shanghai', permissions: ['PLAN_READ'],
      },
    })
    await flushPromises()
    expect(wrapper.text()).not.toContain('新建计划')
    expect(wrapper.text()).not.toContain('创建制作单')
    expect(wrapper.text()).toContain('覆盖批次与缺口')
  })

  it('does not overwrite the selected plan with a late coverage response from another plan', async () => {
    const planB: Plan = { ...plan, id: 'plan-b', title: '期末复习资料准备' }
    const coverageA = { ...coverage, lines: [], gaps: [] }
    const coverageB: CoverageView = {
      ...coverageA,
      plan: planB,
      run: coverage.run
        ? {
            ...coverage.run,
            id: 'run-b',
            planId: planB.id,
            runNumber: 3,
            summary: {
              ...coverage.run.summary,
              requiredQuantity: 5,
              eligibleQuantity: 0,
              readyQuantity: 0,
              missingQuantity: 5,
            },
          }
        : null,
      lines: [],
      gaps: [],
    }
    const lateRecalculation = deferred<CoverageView>()
    const api = {
      listPlans: vi.fn().mockResolvedValue({ items: [plan, planB], page: 0, size: 100, hasMore: false }),
      listRequirements: vi.fn().mockResolvedValue({
        items: [requirement], page: 0, size: 100, hasMore: false,
      }),
      getCoverage: vi.fn().mockImplementation((_workspaceId: string, planId: string) =>
        Promise.resolve(planId === plan.id ? coverageA : coverageB)),
      recalculateCoverage: vi.fn().mockReturnValue(lateRecalculation.promise),
    } as unknown as PlatformApi
    const wrapper = mount(PlanningPanel, {
      props: {
        api, workspaceId, timezone: 'Asia/Shanghai',
        permissions: ['PLAN_READ', 'COVERAGE_RUN'],
      },
    })
    await flushPromises()

    const recalculate = wrapper.findAll('button').find((button) => button.text() === '重新计算覆盖')
    await recalculate!.trigger('click')
    const planBChoice = wrapper.findAll('.plan-choice').find((button) => button.text().includes(planB.title))
    await planBChoice!.trigger('click')
    await flushPromises()
    expect(wrapper.get('.coverage-metrics').text()).toContain('0 / 5')

    lateRecalculation.resolve({ ...coverageA, plan })
    await flushPromises()
    expect(wrapper.get('.coverage-metrics').text()).toContain('0 / 5')
  })
})

describe('计划读取失败恢复', () => {
  it('首屏失败不显示空态，显式重读仅查询且进行中冻结入口', async () => {
    let resolve!: (value: { items: Plan[]; page: number; size: number; hasMore: boolean }) => void
    const retry = new Promise<{ items: Plan[]; page: number; size: number; hasMore: boolean }>(done => { resolve = done })
    const api = {
      listPlans: vi.fn().mockRejectedValueOnce(new TypeError('Failed to fetch')).mockReturnValueOnce(retry),
      createPlan: vi.fn(), recalculateCoverage: vi.fn(),
    } as unknown as PlatformApi
    const wrapper = mount(PlanningPanel, { props: { api, workspaceId, timezone: 'UTC', permissions: ['PLAN_READ'] } })
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('无法连接服务')
    expect(wrapper.text()).not.toContain('暂无计划')
    const reload = wrapper.findAll('button').find(button => button.text() === '重新读取当前状态')!
    await reload.trigger('click')
    expect(wrapper.get('section').attributes('aria-busy')).toBe('true')
    expect(wrapper.findAll('button').some(button => button.text() === '重新读取当前状态')).toBe(false)
    expect(api.listPlans).toHaveBeenCalledTimes(2)
    resolve({ items: [], page: 0, size: 100, hasMore: false })
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('暂无计划')
    expect(api.createPlan).not.toHaveBeenCalled()
    expect(api.recalculateCoverage).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('内容计划与缺口联动', () => {
  /** 默认返回一项生效需求，不同测试仅替换需要验证的响应。 */
  function setup(view = coverage, changes: Partial<Record<keyof PlatformApi, ReturnType<typeof vi.fn>>> = {}) {
    const api = {
      listPlans: vi.fn().mockResolvedValue({ items: [view.plan] }),
      getCoverage: vi.fn().mockResolvedValue(view),
      listRequirements: vi.fn().mockResolvedValue({ items: [requirement] }),
      createPlan: vi.fn(), updateRequirement: vi.fn(), createRequirement: vi.fn(),
      recalculateCoverage: vi.fn(), listCoverageRuns: vi.fn(), listGaps: vi.fn(),
      ...changes,
    } as unknown as PlatformApi
    const wrapper = mount(PlanningPanel, { props: {
      api, workspaceId, timezone: 'UTC',
      permissions: ['PLAN_READ', 'PLAN_MANAGE', 'COVERAGE_RUN', 'WORK_ORDER_CREATE', 'GAP_READ'],
    } })
    /** 只在当前页面中操作用户可见的文字按钮。 */
    const button = (name: string) => wrapper.findAll('button').find(item => item.text().startsWith(name))!
    const input = (name: string) => wrapper.findAll('label').find(label => label.text() === name)!.get('input')
    return { api, wrapper, button, input }
  }

  it('提交时带上所选行业规则的实际配置代次，过期重读保留草稿', async () => {
    const choice = { key: 'demo', types: ['demo.guide'], name: '区域资料', behavior: 1, epoch: 4, fields: ['region'] }
    const { wrapper, api, button, input } = setup(coverage, {
      industryChoices: vi.fn().mockResolvedValueOnce([choice]).mockResolvedValue([{ ...choice, behavior: 2, epoch: 5 }]),
      createRequirement: vi.fn().mockRejectedValueOnce(new Error('请重新读取行业规则')).mockResolvedValue(requirement),
    })
    await flushPromises()
    await button('需求管理').trigger('click')
    await button('新增需求').trigger('click')
    await wrapper.get('.industry-rule select').setValue('demo.guide')
    await input('资料标题').setValue('合成区域资料')
    await input('修订原因').setValue('测试换版')
    await button('添加需求').trigger('click')
    await flushPromises()
    expect(api.createRequirement).toHaveBeenCalledWith(workspaceId, plan.id, expect.objectContaining({ bindingEpoch: 4, typeCode: 'demo.guide' }))
    await button('重读行业规则').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('配置第 5 版')
    expect((input('资料标题').element as HTMLInputElement).value).toBe('合成区域资料')
    await button('添加需求').trigger('click')
    await flushPromises()
    expect(api.createRequirement).toHaveBeenLastCalledWith(workspaceId, plan.id, expect.objectContaining({ bindingEpoch: 5, typeCode: 'demo.guide' }))
    wrapper.unmount()
  })

  it('读取多页计划与需求，按受众和类型检索，草稿默认打开需求管理', async () => {
    const draft: Plan = { ...plan, id: 'new-plan', title: '新计划', audience: 'TEAM', status: 'DRAFT' }
    const extra = { ...requirement, planId: draft.id, title: '案例手册', requirementId: 'case', typeCode: 'Case', required: false }
    const { wrapper, api } = setup(coverage, {
      listPlans: vi.fn().mockResolvedValueOnce({ items: [plan], hasMore: true }).mockResolvedValue({ items: [draft] }),
      getCoverage: vi.fn().mockResolvedValueOnce(coverage).mockResolvedValue({ plan: draft, run: null, lines: [], gaps: [] }),
      listRequirements: vi.fn().mockResolvedValueOnce({ items: [requirement] })
        .mockResolvedValueOnce({ items: [{ ...requirement, planId: draft.id }], hasMore: true }).mockResolvedValue({ items: [extra] }),
    })
    await flushPromises()
    expect(api.listPlans).toHaveBeenCalledWith(workspaceId, 1, 100)
    await wrapper.get('[aria-label="搜索计划"]').setValue('team')
    await wrapper.get('[aria-label="计划状态"]').setValue('DRAFT')
    expect(wrapper.findAll('.plan-choice')).toHaveLength(1)
    await wrapper.get('.plan-choice').trigger('click')
    await flushPromises()
    expect(api.listRequirements).toHaveBeenCalledWith(workspaceId, draft.id, 1, 100)
    expect(wrapper.findAll('.requirement-table article')).toHaveLength(2)
    await wrapper.get('[aria-label="搜索需求"]').setValue('case')
    await wrapper.get('[aria-label="需求筛选"]').setValue('optional')
    expect(wrapper.get('.requirement-table').text()).toContain('案例手册')
    expect(wrapper.get('.requirement-table').text()).not.toContain(requirement.title)
    wrapper.unmount()
  })

  it('新计划与版本共用内部用途和本地渠道，新需求自动分配稳定键并保留用户输入的自定义类型', async () => {
    const { wrapper, button, input, api } = setup(coverage, { createRequirement: vi.fn().mockRejectedValue(new Error('网络中断')) })
    await flushPromises()
    await button('新建计划').trigger('click')
    expect(wrapper.get<HTMLSelectElement>('form select').element.value).toBe('INTERNAL')
    expect(input('渠道').element.value).toBe('LOCAL')
    await button('取消').trigger('click')
    await button('需求管理').trigger('click')
    await button('新增需求').trigger('click')
    expect(input('资料类型').element.value).toBe('document')
    expect(wrapper.get('.code-field').text()).toContain('普通文档')
    const key = input('稳定键').element.value
    expect(key).toMatch(/^[a-f0-9-]{36}$/)
    await input('资料标题').setValue('商品图')
    await input('资料类型').setValue('SKU.Photo-1')
    await input('修订原因').setValue('上新')
    for (let i = 0; i < 2; i++) {
      await button('添加需求').trigger('click')
      await flushPromises()
    }
    expect(api.createRequirement).toHaveBeenCalledTimes(2)
    for (const call of vi.mocked(api.createRequirement).mock.calls) {
      expect(call[2]).toMatchObject({ typeCode: 'SKU.Photo-1', stableKey: key })
    }
    await button('取消编辑').trigger('click')
    await button('新增需求').trigger('click')
    expect(input('稳定键').element.value).not.toBe(key)
    wrapper.unmount()
  })

  it('不同需求入选同一版本时显式提示复用，搜索中文类型不会改变统计', async () => {
    const first = coverage.lines[0]!
    const { wrapper } = setup({ ...coverage, lines: [first, { ...first, id: 'other', requirementId: 'other', title: '第二个要求' }] })
    await flushPromises()
    expect(wrapper.get('.reuse').text()).toContain('有 1 个版本用于多条需求')
    expect(wrapper.get('.reuse').text()).toContain('期中复习指南、第二个要求')
    await wrapper.get('[aria-label="搜索覆盖明细"]').setValue('指南')
    expect(wrapper.findAll('.line')).toHaveLength(2)
    wrapper.unmount()
  })

  it('修改需求时按计划时区回填，并保留未改动的精确截止时间和锁版本', async () => {
    const original = { ...requirement, deadlineAt: '2026-12-08T01:00:34.234Z' }
    const { wrapper, button, input, api } = setup(coverage, {
      listRequirements: vi.fn().mockResolvedValue({ items: [original] }),
    })
    await flushPromises()
    await button('需求管理').trigger('click')
    expect(button('停用').attributes('disabled')).toBeDefined()
    await wrapper.get('.requirement-table .quiet').trigger('click')
    expect((input('交付截止').element as HTMLInputElement).value).toBe('2026-12-08T09:00')
    expect(input('稳定键').attributes('disabled')).toBeDefined()
    await input('修订原因').setValue('补充验收项')
    await input('验收项（逗号分隔）').setValue('TEXT，TEXT')
    await button('追加需求修订').trigger('click')
    expect(wrapper.get('[role="alert"]').text()).toContain('不重复')
    expect(api.updateRequirement).not.toHaveBeenCalled()
    await input('验收项（逗号分隔）').setValue('TEXT，IMAGE')
    await button('追加需求修订').trigger('click')
    await flushPromises()
    expect(api.updateRequirement).toHaveBeenCalledWith(workspaceId, plan.id, original.requirementId,
      expect.objectContaining({ deadlineAt: original.deadlineAt, lockVersion: 0, acceptanceItems: ['TEXT', 'IMAGE'] }))
    wrapper.unmount()
  })

  it('无有效需求的草稿禁止启用，交付超过使用开始时间不发起写入', async () => {
    const { wrapper, button, input, api } = setup({
      ...coverage, plan: { ...plan, status: 'DRAFT' }, run: null, gaps: [], lines: [],
    }, { listRequirements: vi.fn().mockResolvedValue({ items: [] }) })
    await flushPromises()
    expect(button('启用计划').attributes('disabled')).toBeDefined()
    await button('新增需求').trigger('click')
    await input('交付截止').setValue('2026-12-10T09:01')
    await button('添加需求').trigger('click')
    expect(wrapper.get('[role="alert"]').text()).toContain('交付截止不能晚于')
    expect(api.createRequirement).not.toHaveBeenCalled()
    await button('取消编辑').trigger('click')
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('创建计划拦截反向时间窗口，请求错误后重试复用幂等键', async () => {
    const { wrapper, button, input, api } = setup(coverage, { createPlan: vi.fn().mockRejectedValue(new Error('网络错误')) })
    await flushPromises()
    await button('新建计划').trigger('click')
    await input('计划标题').setValue('资料准备')
    await input('目标受众').setValue('consultants')
    await input('使用开始').setValue('2027-01-11T08:00')
    await input('使用结束').setValue('2027-01-09T08:00')
    await input('准备截止').setValue('2027-01-08T08:00')
    await wrapper.get('form').trigger('submit')
    expect(api.createPlan).not.toHaveBeenCalled()
    expect(wrapper.get('[role="alert"]').text()).toContain('使用结束时间')
    await input('使用结束').setValue('2027-01-15T08:00')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.createPlan).toHaveBeenCalledTimes(2)
    const calls = vi.mocked(api.createPlan).mock.calls
    expect(calls[0]![1]).toBe(calls[1]![1])
    wrapper.unmount()
  })

  it('覆盖与计划修订不一致时禁用派单，重算成功后恢复入口', async () => {
    const { wrapper, button } = setup({ ...coverage, run: { ...coverage.run!, planRevisionNo: 1 } }, {
      recalculateCoverage: vi.fn().mockResolvedValue(coverage),
    })
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('过时')
    expect(button('创建制作单').attributes('disabled')).toBeDefined()
    await button('创建制作单').trigger('click')
    expect(wrapper.emitted('openWorkOrder')).toBeUndefined()
    await button('重新计算覆盖').trigger('click')
    await flushPromises()
    expect(button('创建制作单').attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('补读后续缺口，按可派份额筛选，已关闭和全预占缺口不能派单', async () => {
    const gap = coverage.gaps[0]!
    const first = Array.from({ length: 100 }, (_, index) => ({
      ...gap, id: String(index), status: 'CLOSED' as const, availableQuantity: 0,
    }))
    const { wrapper, button, api } = setup({ ...coverage, gaps: first }, {
      listGaps: vi.fn().mockResolvedValue({ items: [gap, { ...gap, id: 'held', availableQuantity: 0, reservedQuantity: 1 }] }),
    })
    await flushPromises()
    expect(api.listGaps).toHaveBeenCalledWith(workspaceId, plan.id, 1, 100)
    expect(wrapper.findAll('.gap-table tbody tr')).toHaveLength(2)
    await wrapper.get('[aria-label="缺口状态"]').setValue('available')
    expect(wrapper.findAll('.gap-table tbody tr')).toHaveLength(1)
    await button('创建制作单').trigger('click')
    expect(wrapper.emitted('openWorkOrder')?.[0]?.[0]).toMatchObject({ gapId: gap.id })
    await wrapper.get('[aria-label="缺口状态"]').setValue('closed')
    expect(wrapper.findAll('.gap-table tbody tr')).toHaveLength(100)
    expect(wrapper.find('.gap-table button').exists()).toBe(false)
    wrapper.unmount()
  })

  it('历史批次按需加载，翻页不改写当前汇总，截止留档保留待核验状态', async () => {
    const { wrapper, button, api } = setup({
      ...coverage,
      deadlines: [{ ...requirement, requirementRevisionId: requirement.revisionId, requiredQuantity: 2, afterBaseline: true,
        status: 'UNVERIFIED', readyQuantity: null, evidenceRunId: null, frozenAt: null }],
    }, {
      listCoverageRuns: vi.fn().mockResolvedValueOnce({ items: [coverage.run], hasMore: true })
        .mockResolvedValue({ items: [{ ...coverage.run, runNumber: 7, id: 'past' }] }),
    })
    await flushPromises()
    expect(api.listCoverageRuns).not.toHaveBeenCalled()
    await button('批次历史').trigger('click')
    await flushPromises()
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(api.listCoverageRuns).toHaveBeenCalledWith(workspaceId, plan.id, 1, 5)
    expect(wrapper.get('.history').text()).toContain('第 7 批')
    expect(wrapper.get('.progress-label').text()).toContain('1 / 2')
    await button('截止留档').trigger('click')
    expect(wrapper.get('.deadline').text()).toContain('基线后新增')
    expect(wrapper.get('.deadline').text()).toContain('待核验')
    wrapper.unmount()
  })
})
