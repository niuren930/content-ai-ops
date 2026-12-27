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
