import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { CoverageView, Plan, WorkOrder, WorkOrderDetail } from '../types/api'
import WorkOrdersPanel from './WorkOrdersPanel.vue'

const workspaceId = 'workspace-a'
const order: WorkOrder = {
  id: 'order-a', workspaceId, planId: 'plan-a', requirementId: 'requirement-a',
  requirementRevisionId: 'revision-a', coverageRunId: 'run-a', gapId: 'gap-a',
  path: 'CREATE', title: '补充期中案例', typeCode: 'case', formatSpec: 'PDF',
  quantity: 1, purpose: 'EXTERNAL', audience: 'consultants', channel: 'LOCAL',
  region: 'CN', useFrom: '2026-12-10T01:00:00Z', useUntil: '2026-12-20T01:00:00Z',
  assigneeId: 'producer', assigneeDisplayName: '制作人', reviewerId: 'reviewer',
  reviewerDisplayName: '审核人', dueAt: '2026-12-08T01:00:00Z',
  requirementDeadlineAt: '2026-12-09T01:00:00Z',
  acceptanceItems: ['CONTENT_CORRECT'], stagingAssetId: 'staging-a', targetAssetId: null,
  status: 'APPROVED', currentDeliverableId: 'deliverable-a',
  approvedDeliverableId: 'deliverable-a', publishedVersionId: null,
  rejectedReason: null, cancelReason: null, acceptedAt: '2026-12-02T00:00:00Z',
  submittedAt: '2026-12-03T00:00:00Z', approvedAt: '2026-12-04T00:00:00Z',
  publishedAt: null, createdBy: 'operator', createdAt: '2026-12-01T00:00:00Z',
  updatedBy: 'reviewer', updatedAt: '2026-12-04T00:00:00Z', lockVersion: 4,
}
const detail: WorkOrderDetail = {
  order,
  deliverables: [{
    id: 'deliverable-a', workOrderId: order.id, submissionNumber: 1,
    title: '补充期中案例', fileIds: ['file-a'], fileDigests: { 'file-a': 'a'.repeat(64) },
    sourceLicense: {
      sourceType: '自制', sourceName: '教研组', author: '运营团队', acquisitionMethod: '自制',
      acquiredAt: '2026-12-01T00:00:00Z', reference: 'REF-1', evidence: '授权书',
      purposes: ['EXTERNAL'], audiences: ['consultants'], channels: ['LOCAL'], regions: ['CN'],
      validFrom: '2026-12-01T00:00:00Z', validUntil: '2026-12-30T00:00:00Z',
    },
    evidence: { CONTENT_CORRECT: '内容已核对' }, notes: '首稿',
    status: 'APPROVED', submittedBy: 'producer', submittedAt: '2026-12-03T00:00:00Z',
    lockVersion: 1,
  }],
  reviews: [{
    id: 'review-a', workOrderId: order.id, deliverableId: 'deliverable-a',
    reviewerId: 'reviewer', approved: true, reason: '逐项检查通过',
    checks: { CONTENT_CORRECT: 'PASS' }, createdAt: '2026-12-04T00:00:00Z',
  }],
  timeline: [{
    id: 'event-a', actorId: 'reviewer', eventType: 'DELIVERABLE_APPROVED',
    detail: '稿件逐项审核通过', createdAt: '2026-12-04T00:00:00Z',
  }],
}
const activePlan: Plan = {
  id: 'plan-a', workspaceId, title: '期中复习资料准备', purpose: 'EXTERNAL',
  audience: 'consultants', channel: 'LOCAL', region: 'CN', timezone: 'Asia/Shanghai',
  useFrom: '2026-12-10T01:00:00Z', useUntil: '2026-12-20T01:00:00Z',
  preparationDeadline: '2026-12-07T01:00:00Z', ownerId: 'operator', status: 'ACTIVE',
  revisionNo: 1, createdBy: 'operator', createdAt: '2026-12-01T00:00:00Z',
  updatedBy: 'operator', updatedAt: '2026-12-01T00:00:00Z', lockVersion: 1,
}
const coverage: CoverageView = {
  plan: activePlan,
  run: null,
  lines: [],
  gaps: [{
    id: 'gap-a', workspaceId, planId: activePlan.id, requirementId: 'requirement-a',
    requirementRevisionId: 'revision-a', latestRunId: 'run-a', stableKey: 'case',
    audience: 'consultants', status: 'OPEN', episode: 1, missingQuantity: 1,
    reservedQuantity: 0, fulfilledQuantity: 0, availableQuantity: 1,
    lastClosedAt: null, closedAt: null, createdAt: '2026-12-01T00:00:00Z',
    updatedAt: '2026-12-01T00:00:00Z', lockVersion: 0,
  }],
}

describe('WorkOrdersPanel', () => {
  function deferred<T>() {
    let resolve!: (value: T) => void
    const promise = new Promise<T>((done) => { resolve = done })
    return { promise, resolve }
  }

  it('缺口预填未完成前冻结创建表单，加载完成后的自定义标题必须原样提交', async () => {
    const pending = deferred<CoverageView>()
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({ items: [], page: 0, size: 100, hasMore: false }),
      listWorkOrderCandidates: vi.fn().mockResolvedValue({ items: [{ userId: 'reviewer', username: 'reviewer', displayName: '审核人', canProduce: false, canReview: true }], page: 0, size: 100, hasMore: false }),
      listPlans: vi.fn().mockResolvedValue({ items: [activePlan], page: 0, size: 100, hasMore: false }),
      getCoverage: vi.fn().mockReturnValue(pending.promise),
      createWorkOrder: vi.fn().mockResolvedValue(order),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: {
      api, workspaceId, timezone: 'Asia/Shanghai', userId: 'operator',
      permissions: ['WORK_ORDER_READ', 'WORK_ORDER_CREATE'],
      prefill: { gapId: 'gap-a', planId: 'plan-a', requirementRevisionId: 'revision-a' },
    } })
    await flushPromises()
    const form = wrapper.get('.planning-form')
    const submit = form.findAll('button').find(button => button.text() === '创建并预占份额')!
    expect(wrapper.get('section').attributes('aria-busy')).toBe('true')
    expect(form.findAll('input, select').every(input => input.attributes('disabled') !== undefined)).toBe(true)
    expect(submit.attributes('disabled')).toBeDefined()
    await submit.trigger('click')
    expect(api.createWorkOrder).not.toHaveBeenCalled()
    pending.resolve(coverage)
    await flushPromises()
    expect(wrapper.get('section').attributes('aria-busy')).toBe('false')
    expect(submit.attributes('disabled')).toBeUndefined()
    const title = form.findAll('label').find(label => label.text() === '目标标题')!.get('input')
    await title.setValue('自定义标题不被默认值覆盖')
    await submit.trigger('click')
    await flushPromises()
    expect(api.createWorkOrder).toHaveBeenCalledWith(workspaceId, expect.any(String), expect.objectContaining({ title: '自定义标题不被默认值覆盖' }))
    wrapper.unmount()
  })

  it('shows immutable review history and lets a publisher publish through the API', async () => {
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({ items: [order], page: 0, size: 100, hasMore: false }),
      getWorkOrder: vi.fn().mockResolvedValue(detail),
      workOrderAction: vi.fn().mockResolvedValue({ ...order, status: 'PUBLISHED', lockVersion: 5 }),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, {
      props: {
        api, workspaceId, timezone: 'Asia/Shanghai', userId: 'publisher',
        permissions: ['WORK_ORDER_READ', 'ASSET_PUBLISH'],
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('补充期中案例')
    expect(wrapper.text()).toContain('逐项检查通过')
    expect(wrapper.text()).toContain('已通过')
    const publish = wrapper.findAll('button').find((button) => button.text() === '核验并发布入库')
    await publish!.trigger('click')
    await flushPromises()
    expect(api.workOrderAction).toHaveBeenCalledWith(
      workspaceId, order.id, 'publish', { lockVersion: 4 },
    )
  })

  it('shows the producer upload entry only for the assigned maker', async () => {
    const working = { ...order, status: 'IN_PROGRESS' as const, approvedDeliverableId: null }
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({ items: [working], page: 0, size: 100, hasMore: false }),
      getWorkOrder: vi.fn().mockResolvedValue({ ...detail, order: working, deliverables: [], reviews: [] }),
      listAssetFiles: vi.fn().mockResolvedValue({ items: [], page: 0, size: 100, hasMore: false }),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, {
      props: {
        api, workspaceId, timezone: 'Asia/Shanghai', userId: 'producer',
        permissions: ['WORK_ORDER_READ', 'WORK_ORDER_EXECUTE', 'FILE_READ', 'FILE_WRITE'],
      },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('上传并提交稿件')
    expect(wrapper.find('input[aria-label="选择制作稿件文件"]').exists()).toBe(true)
  })

  it('reuses the same idempotency key when a create retry follows a network failure', async () => {
    const created = { ...order, id: 'order-created', status: 'ASSIGNED' as const, lockVersion: 0 }
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({ items: [], page: 0, size: 100, hasMore: false }),
      listWorkOrderCandidates: vi.fn().mockResolvedValue({
        items: [{
          userId: 'reviewer', username: 'reviewer', displayName: '审核人', canProduce: false, canReview: true,
        }],
        page: 0, size: 100, hasMore: false,
      }),
      listPlans: vi.fn().mockResolvedValue({ items: [activePlan], page: 0, size: 100, hasMore: false }),
      getCoverage: vi.fn().mockResolvedValue(coverage),
      createWorkOrder: vi.fn()
        .mockRejectedValueOnce(new Error('网络超时'))
        .mockResolvedValue(created),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, {
      props: {
        api, workspaceId, timezone: 'Asia/Shanghai', userId: 'operator',
        permissions: ['WORK_ORDER_READ', 'WORK_ORDER_CREATE'],
        prefill: { gapId: 'gap-a', planId: 'plan-a', requirementRevisionId: 'revision-a' },
      },
    })
    await flushPromises()
    const submit = () => wrapper.findAll('button').find((button) => button.text() === '创建并预占份额')!
    await submit().trigger('click')
    await flushPromises()
    await submit().trigger('click')
    await flushPromises()

    expect(api.createWorkOrder).toHaveBeenCalledTimes(2)
    const firstKey = vi.mocked(api.createWorkOrder).mock.calls[0]![1]
    const secondKey = vi.mocked(api.createWorkOrder).mock.calls[1]![1]
    expect(secondKey).toBe(firstKey)
  })

  it('keeps the latest selected order when an older detail response arrives late', async () => {
    const orderA = { ...order, id: 'order-a-race', title: '制作单 A' }
    const orderB = { ...order, id: 'order-b-race', title: '制作单 B' }
    const detailA = deferred<WorkOrderDetail>()
    const detailB = deferred<WorkOrderDetail>()
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({
        items: [orderA, orderB], page: 0, size: 100, hasMore: false,
      }),
      getWorkOrder: vi.fn().mockImplementation((_workspaceId: string, orderId: string) =>
        orderId === orderA.id ? detailA.promise : detailB.promise),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, {
      props: {
        api, workspaceId, timezone: 'Asia/Shanghai', userId: 'reader',
        permissions: ['WORK_ORDER_READ'],
      },
    })
    await flushPromises()

    const cardB = wrapper.findAll('.board-card').find((card) => card.text().includes('制作单 B'))
    await cardB!.trigger('click')
    detailB.resolve({ ...detail, order: orderB, deliverables: [], reviews: [], timeline: [] })
    await flushPromises()
    expect(wrapper.get('.work-order-summary h2').text()).toBe('制作单 B')

    detailA.resolve({ ...detail, order: orderA, deliverables: [], reviews: [], timeline: [] })
    await flushPromises()
    expect(wrapper.get('.work-order-summary h2').text()).toBe('制作单 B')
  })
})

describe('工作台进入制作看板', () => {
  it('打开指定的可见任务，保留同状态任务并收起空列', async () => {
    const getWorkOrder = vi.fn().mockResolvedValue(detail)
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({ items: [{ ...order, id: 'other' }, order] }),
      getWorkOrder,
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: {
      api, workspaceId, timezone: 'Asia/Shanghai', userId: 'reviewer',
      permissions: ['WORK_ORDER_READ'], initialOrderId: order.id,
    } })
    await flushPromises()
    expect(getWorkOrder).toHaveBeenCalledWith(workspaceId, order.id)
    expect(wrapper.findAll('.board-column')).toHaveLength(1)
    expect(wrapper.findAll('.board-card')).toHaveLength(2)
    expect(wrapper.get('.work-order-summary').text()).toContain(order.title)
  })
})
