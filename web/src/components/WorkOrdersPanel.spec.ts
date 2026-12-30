import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { CoverageView, Plan, WorkOrder, WorkOrderDetail, WorkspacePermission } from '../types/api'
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

  it('修订资产按标题查询，禁止选择已撤回资产，提交所选标识', async () => {
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({ items: [] }),
      listWorkOrderCandidates: vi.fn().mockResolvedValue({ items: [{ userId: 'reviewer', canReview: true }] }),
      listPlans: vi.fn().mockResolvedValue({ items: [activePlan] }),
      getCoverage: vi.fn().mockResolvedValue(coverage),
      listAssets: vi.fn().mockResolvedValueOnce({ items: [], hasMore: true })
        .mockResolvedValue({ items: [
          { id: 'old', title: '案例旧版', status: 'WITHDRAWN' },
          { id: 'chosen', title: '案例手册', status: 'PUBLISHED' },
        ], hasMore: false }),
      createWorkOrder: vi.fn().mockResolvedValue(order),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: {
      api, workspaceId, timezone: 'Asia/Shanghai', userId: 'operator',
      permissions: ['WORK_ORDER_READ', 'WORK_ORDER_CREATE', 'ASSET_READ'],
      prefill: { gapId: 'gap-a', planId: 'plan-a', requirementRevisionId: 'revision-a' },
    } })
    await flushPromises()
    const form = wrapper.get('.planning-form')
    expect(api.listAssets).not.toHaveBeenCalled()
    await form.findAll('select').find(select => select.text().includes('修订既有资产'))!.setValue('REVISE')
    await flushPromises()
    await form.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(api.listAssets).toHaveBeenCalledWith(workspaceId, 1, 6, { title: '' })
    await form.get('.asset-picker input').setValue('案例')
    await vi.waitFor(() => expect(api.listAssets).toHaveBeenCalledWith(workspaceId, 0, 6, { title: '案例' }))
    const results = form.findAll('.target')
    expect(results[0]!.attributes('disabled')).toBeDefined()
    await results[1]!.trigger('click')
    expect(form.get('.selected-target').text()).toContain('案例手册')
    await form.get('.primary').trigger('click')
    await flushPromises()
    expect(api.createWorkOrder).toHaveBeenCalledWith(workspaceId, expect.any(String),
      expect.objectContaining({ path: 'REVISE', targetAssetId: 'chosen' }))
    expect(wrapper.emitted('openOrder')).toEqual([[order.id]])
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

    expect(api.getWorkOrder).not.toHaveBeenCalled()
    await wrapper.get('.board-card').trigger('click')
    expect(wrapper.emitted('openOrder')).toEqual([[order.id]])
    await wrapper.setProps({ orderId: order.id })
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
        api, workspaceId, timezone: 'Asia/Shanghai', userId: 'producer', orderId: order.id,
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

    await wrapper.findAll('.board-card')[0]!.trigger('click')
    expect(wrapper.emitted('openOrder')).toEqual([[orderA.id]])
    await wrapper.setProps({ orderId: orderA.id })
    expect(api.getWorkOrder).toHaveBeenCalledWith(workspaceId, orderA.id)
    await wrapper.setProps({ orderId: '' })
    await flushPromises()
    const cardB = wrapper.findAll('.board-card').find((card) => card.text().includes('制作单 B'))
    await cardB!.trigger('click')
    expect(wrapper.emitted('openOrder')?.[1]).toEqual([orderB.id])
    await wrapper.setProps({ orderId: orderB.id })
    expect(api.getWorkOrder).toHaveBeenCalledWith(workspaceId, orderB.id)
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
      permissions: ['WORK_ORDER_READ'], orderId: order.id,
    } })
    await flushPromises()
    expect(getWorkOrder).toHaveBeenCalledWith(workspaceId, order.id)
    expect(wrapper.get('.work-order-summary').text()).toContain(order.title)
    expect(api.listWorkOrders).not.toHaveBeenCalled()
    await wrapper.get('.detail-nav button').trigger('click')
    expect(wrapper.emitted('openOrder')).toEqual([['']])
    await wrapper.setProps({ orderId: '' })
    await flushPromises()
    expect(wrapper.findAll('.board-column')).toHaveLength(1)
    expect(wrapper.findAll('.board-card')).toHaveLength(2)
  })
})

describe('制作单筛选与逐项审核', () => {
  const reviewOrder: WorkOrder = {
    ...order, status: 'IN_REVIEW', approvedDeliverableId: null,
    acceptanceItems: ['CONTENT_CORRECT', 'FORMAT_READABLE'],
  }
  const submitted = {
    ...detail.deliverables[0]!, status: 'SUBMITTED' as const,
    evidence: { CONTENT_CORRECT: '内容已核对', FORMAT_READABLE: '已检查可读性' },
  }
  const pendingReview = { ...detail, order: reviewOrder, deliverables: [submitted], reviews: [] }
  const reviewer = {
    userId: 'reviewer', workspaceId, timezone: 'Asia/Shanghai', orderId: order.id,
    permissions: ['WORK_ORDER_READ', 'WORK_ORDER_REVIEW'] as WorkspacePermission[],
  }

  it('跨页汇总待办与期限，列表和看板共享搜索，返回后保留条件', async () => {
    const after = (hours: number) => new Date(Date.now() + hours * 3600000).toISOString()
    const first = [
      { ...order, id: 'closed', status: 'PUBLISHED', dueAt: after(-1) },
      { ...order, id: 'cancelled', status: 'CANCELLED', dueAt: after(12) },
      { ...reviewOrder, id: 'other', reviewerId: 'other', title: '其他人审核', dueAt: after(-1) },
      { ...order, id: 'later', status: 'IN_PROGRESS', dueAt: after(49) },
    ]
    const api = {
      listWorkOrders: vi.fn().mockImplementation((_space, _status, page) => page
        ? { items: [{ ...reviewOrder, dueAt: after(47) }], hasMore: false }
        : { items: first, hasMore: true }),
      getWorkOrder: vi.fn().mockResolvedValue(pendingReview),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: { ...reviewer, api, orderId: '' } })
    await flushPromises()
    expect(api.listWorkOrders).toHaveBeenCalledWith(workspaceId, '', 1, 100)
    const choose = (name: string) => wrapper.findAll('.scopes button').find(item => item.text().startsWith(name))!.trigger('click')
    await choose('待审核')
    expect(wrapper.findAll('.board-card')).toHaveLength(2)
    await choose('已逾期')
    expect(wrapper.get('.work-board').text()).toContain('其他人审核')
    expect(wrapper.findAll('.board-card')).toHaveLength(1)
    await choose('即将到期')
    expect(wrapper.findAll('.board-card')).toHaveLength(1)
    expect(wrapper.get('.board-card').text()).toContain(order.title)
    await choose('我的待办')
    expect(wrapper.findAll('.board-card')).toHaveLength(1)
    await wrapper.get('[aria-label="列表视图"]').trigger('click')
    await wrapper.get('[aria-label="搜索制作单"]').setValue('期中')
    await wrapper.get('tbody button').trigger('click')
    expect(wrapper.emitted('openOrder')).toEqual([[order.id]])
    await wrapper.setProps({ orderId: order.id })
    await flushPromises()
    await wrapper.setProps({ orderId: '' })
    await flushPromises()
    expect(wrapper.findAll('tbody tr')).toHaveLength(1)
    expect(wrapper.get<HTMLInputElement>('[aria-label="搜索制作单"]').element.value).toBe('期中')
    await wrapper.get('[aria-label="制作单状态"]').setValue('ASSIGNED')
    expect(wrapper.text()).toContain('没有匹配的制作单')
    await wrapper.get('.empty-state button').trigger('click')
    expect(wrapper.findAll('tbody tr')).toHaveLength(5)
    wrapper.unmount()
  })

  it('错误空间的详情不展示内容，也不打开列表中的其他任务', async () => {
    const api = {
      getWorkOrder: vi.fn().mockResolvedValue({ ...detail, order: { ...order, workspaceId: 'b' } }),
      listWorkOrders: vi.fn(),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: { ...reviewer, api } })
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('不匹配')
    expect(wrapper.text()).not.toContain(order.title)
    expect(api.listWorkOrders).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it.each([true, false])('逐项选择结论并填写说明后提交，批准=%s', async approved => {
    const api = {
      getWorkOrder: vi.fn().mockResolvedValue(pendingReview),
      reviewDeliverable: vi.fn().mockResolvedValue({}),
      downloadDeliverableFile: vi.fn().mockResolvedValue(new Blob(['正文'], { type: 'text/plain' })),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: { ...reviewer, api } })
    await flushPromises()
    const form = wrapper.get('.review-form')
    const approve = form.get('.primary')
    const reject = form.get('.danger-button')
    expect(form.text()).toContain('已检查 0 / 2')
    expect(form.text()).toContain('已检查可读性')
    expect(api.downloadDeliverableFile).not.toHaveBeenCalled()
    form.get<HTMLDialogElement>('dialog').element.showModal = vi.fn()
    await form.get('.preview-link').trigger('click')
    await vi.waitFor(() => expect(form.get('pre').text()).toBe('正文'))
    expect(api.downloadDeliverableFile).toHaveBeenCalledWith(workspaceId, order.id, submitted.id, 'file-a')
    await form.get('dialog').trigger('close')
    await form.get('[aria-label="CONTENT_CORRECT"]').setValue('PASS')
    expect(form.text()).toContain('已检查 1 / 2')
    expect(approve.attributes('disabled')).toBeDefined()
    expect(reject.attributes('disabled')).toBeDefined()
    const verdict = approved ? 'PASS' : 'ISSUE'
    await form.get('[aria-label="FORMAT_READABLE"]').setValue(verdict)
    expect(approve.attributes('disabled')).toBeDefined()
    expect(reject.attributes('disabled')).toBeDefined()
    const reason = approved ? '逐项通过' : '请修正排版'
    await form.get('textarea').setValue(reason)
    expect(approve.attributes('disabled') === undefined).toBe(approved)
    expect(reject.attributes('disabled')).toBeUndefined()
    await (approved ? approve : reject).trigger('click')
    await flushPromises()
    expect(api.reviewDeliverable).toHaveBeenCalledWith(workspaceId, order.id, submitted.id, {
      lockVersion: order.lockVersion, approved, reason, checks: { CONTENT_CORRECT: 'PASS', FORMAT_READABLE: verdict },
    })
    wrapper.unmount()
  })

  it('提交人即使具备审核权限也不能自审', async () => {
    const api = { getWorkOrder: vi.fn().mockResolvedValue({
      ...pendingReview, deliverables: [{ ...submitted, submittedBy: reviewer.userId }],
    }) } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: { ...reviewer, api } })
    await flushPromises()
    expect(wrapper.find('.review-form').exists()).toBe(false)
    expect(wrapper.get('.deliverable-history').text()).toContain('首稿')
    wrapper.unmount()
  })

  it('返工入口显示最近一版退回意见，保留旧版本及各自的结论', async () => {
    const api = {
      getWorkOrder: vi.fn().mockResolvedValue({
        ...detail, order: { ...order, status: 'CHANGES_REQUESTED', currentDeliverableId: 'v2' },
        deliverables: [submitted, { ...submitted, id: 'v2', submissionNumber: 2, status: 'CHANGES_REQUESTED' }],
        reviews: [...detail.reviews, { ...detail.reviews[0], deliverableId: 'v2', approved: false, reason: '补充案例来源', checks: { CONTENT_CORRECT: 'ISSUE' } }],
      }),
      listAssetFiles: vi.fn().mockResolvedValue({ items: [] }),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: {
      ...reviewer, api, userId: 'producer', permissions: ['WORK_ORDER_READ', 'WORK_ORDER_EXECUTE', 'FILE_READ'],
    } })
    await flushPromises()
    expect(wrapper.get('.return-note').text()).toContain('补充案例来源')
    expect(wrapper.get('.return-note').text()).toContain('有问题')
    const versions = wrapper.findAll('.deliverable-card')
    expect(versions[0]!.text()).toContain('第 2 版')
    expect(versions[1]!.text()).toContain('逐项检查通过')
    wrapper.unmount()
  })
})

describe('制作单预填时重新核对缺口', () => {
  it('从计划进入后发现覆盖已过时，阻止预占并提示重新计算', async () => {
    const api = {
      listWorkOrders: vi.fn().mockResolvedValue({ items: [] }),
      listWorkOrderCandidates: vi.fn().mockResolvedValue({ items: [{ userId: 'reviewer', canReview: true }] }),
      listPlans: vi.fn().mockResolvedValue({ items: [activePlan] }),
      getCoverage: vi.fn().mockResolvedValue({ ...coverage, stale: true }),
      createWorkOrder: vi.fn(),
    } as unknown as PlatformApi
    const wrapper = mount(WorkOrdersPanel, { props: {
      api, workspaceId, timezone: 'Asia/Shanghai', userId: 'operator',
      permissions: ['WORK_ORDER_READ', 'WORK_ORDER_CREATE'],
      prefill: { gapId: 'gap-a', planId: 'plan-a', requirementRevisionId: 'revision-a' },
    } })
    await flushPromises()
    expect(wrapper.get('.planning-form [role="alert"]').text()).toContain('覆盖结果已过时')
    const submit = wrapper.get('.planning-form .primary')
    expect(submit.attributes('disabled')).toBeDefined()
    await submit.trigger('click')
    expect(api.createWorkOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
