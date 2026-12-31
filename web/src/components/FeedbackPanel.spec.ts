import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { FeedbackDetail, FeedbackView, WorkspacePermission } from '../types/api'
import { datedFeedback, trendBuckets } from './feedbackReport'
import * as download from '../api/download'
import FeedbackPanel from './FeedbackPanel.vue'

const page = <T>(items: T[]) => ({ items, page: 0, size: 50, hasMore: false })

const feedback: FeedbackView = {
  id: 'feedback-1',
  workspaceId: 'workspace-1',
  assetId: 'asset-1',
  assetVersionId: 'version-1',
  releaseId: 'release-1',
  claimId: null,
  scenario: '顾问咨询使用',
  content: '案例内容已经过期',
  reporterId: 'user-1',
  status: 'OPEN',
  resolution: '',
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  lockVersion: 0,
}

describe('FeedbackPanel', () => {
  it('shows management actions and a permission-filtered business export for an operator', async () => {
    const detail: FeedbackDetail = { feedback, actions: [], events: [] }
    const exportResult = {
      workspaceId: 'workspace-1',
      generatedAt: '2026-12-01T00:00:00Z',
      counts: { plans: 2, releases: 1, auditEvents: 8 },
      fileManifest: [],
      fileManifestComplete: true,
    }
    const businessExport = vi.fn(async () => exportResult)
    const client = {
      listFeedback: vi.fn(async () => page([feedback])),
      getFeedback: vi.fn(async () => detail),
      listClaims: vi.fn(async () => page([])),
      listPlans: vi.fn(async () => page([])),
      businessExport,
    } as unknown as PlatformApi
    const wrapper = mount(FeedbackPanel, {
      props: {
        api: client,
        workspaceId: 'workspace-1',
        timezone: 'UTC',
        permissions: ['FEEDBACK_READ', 'FEEDBACK_MANAGE', 'EXPORT_DATA'],
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('保存分流')
    await wrapper.findAll('button').find(button => button.text() === '转为后续行动')!.trigger('click')
    expect(wrapper.text()).toContain('登记行动')
    await wrapper.findAll('button').find(button => button.text() === '业务导出')!.trigger('click')
    const exportButton = wrapper.findAll('button').find((button) => button.text() === '生成导出摘要')!
    await exportButton.trigger('click')
    await flushPromises()
    expect(businessExport).toHaveBeenCalledWith('workspace-1')
    expect(wrapper.text()).toContain('auditEvents')
    expect(wrapper.text()).toContain('8')
  })
})

/** 共享接口桩保留不同记录的真实标识和状态。 */
function panel(rows: FeedbackView[], permissions: WorkspacePermission[] = ['FEEDBACK_READ'], methods: object = {}) {
  const api = {
    listFeedback: vi.fn(async () => page(rows)),
    getFeedback: vi.fn(async (_space: string, id: string) => ({ feedback: rows.find(row => row.id === id), actions: [], events: [] })),
    ...methods,
  } as unknown as PlatformApi
  const wrapper = mount(FeedbackPanel, {
    props: { api, workspaceId: 'workspace-1', timezone: 'Asia/Shanghai', permissions, userId: 'user-1' },
  })
  /** 等待接口回执，按可见按钮名称操作。 */
  async function click(label: string) {
    await wrapper.findAll('button').find(button => button.text() === label)!.trigger('click')
    await flushPromises()
  }
  return { api, wrapper, click }
}

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe('反馈统计与记录联动', () => {
  it('跨页去重，按空间自然日汇总，分开关闭与不采纳，场景和来源可精确回查', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-12-07T15:59:00Z'))
    const rows: FeedbackView[] = [
      { ...feedback, claimId: 'mine', createdAt: '2026-11-30T16:00:00Z' },
      { ...feedback, id: 'b', scenario: '顾问咨询使用新版', status: 'CLOSED', claimId: 'other' },
      { ...feedback, id: 'c', status: 'REJECTED' },
      { ...feedback, id: 'd', status: 'ACTIONED' },
      { ...feedback, id: 'e', createdAt: '2026-11-30T15:59:59Z' },
      { ...feedback, id: 'f', workspaceId: 'other' },
    ]
    const listFeedback = vi.fn().mockResolvedValueOnce({ ...page(rows.slice(0, 2)), hasMore: true }).mockResolvedValueOnce(page(rows.slice(1)))
    const { wrapper, click } = panel(rows, ['FEEDBACK_READ'], { listFeedback })
    await flushPromises()
    expect(listFeedback).toHaveBeenLastCalledWith('workspace-1', '', 1, 100)
    expect(wrapper.findAll('.choice')).toHaveLength(5)
    await click('统计分析')
    await click('近7天')
    expect(wrapper.findAll('.figures strong').map(node => node.text())).toEqual(['4', '2', '1', '25.0%'])
    expect(wrapper.findAll('.plot button').map(node => node.get('span').text())).toEqual(['4','0','0','0','0','0','0'])
    expect(wrapper.text()).not.toContain('打印报表')
    expect(wrapper.text()).not.toContain('业务导出')
    await wrapper.get('[aria-label="反馈来源"]').setValue('linked')
    expect(wrapper.get('.figures strong').text()).toBe('2')
    await wrapper.get('.scenarios button').trigger('click')
    expect(wrapper.findAll('.choice')).toHaveLength(1)
    expect(wrapper.get('.choice strong').text()).toBe('顾问咨询使用')
    await click('返回报表')
    expect(wrapper.get('.figures strong').text()).toBe('2')
    await wrapper.get('.plot button').trigger('click')
    expect(wrapper.findAll('.choice')).toHaveLength(2)
    await click('返回报表')
    await wrapper.findAll('.distribution button')[3]!.trigger('click')
    await flushPromises()
    expect(wrapper.get('.feedback-detail h2').text()).toBe('顾问咨询使用新版')
    await click('清空筛选')
    expect(wrapper.findAll('.choice')).toHaveLength(5)
  })

  it('跨夏令时的日期连续，最后一组不超出区间', () => {
    const rows = datedFeedback([{ ...feedback, createdAt: '2026-03-09T03:30:00Z' }], 'America/New_York')
    expect(rows[0]!.date).toBe('2026-03-08')
    const { buckets } = trendBuckets(rows, { start: '2026-03-01', end: '2026-03-31', source: '' })
    expect(buckets[1]).toEqual({ start: '2026-03-05', end: '2026-03-08', count: 1 })
    expect(buckets.at(-1)?.end).toBe('2026-03-31')
  })

  it('后续页失败时不展示残缺报表，恢复查询后可以查看空状态', async () => {
    const listFeedback = vi.fn().mockResolvedValueOnce({ ...page([feedback]), hasMore: true })
      .mockRejectedValueOnce(new Error('分页失败')).mockResolvedValueOnce(page([]))
    const { wrapper, click } = panel([], ['FEEDBACK_READ'], { listFeedback })
    await flushPromises()
    await click('统计分析')
    expect(wrapper.get('[role="alert"]').text()).toContain('分页失败')
    expect(wrapper.find('.report').exists()).toBe(false)
    await click('重新读取当前状态')
    expect(wrapper.text()).toContain('暂无可统计的反馈')
    expect(wrapper.text()).not.toContain('NaN')
  })

  it('队列翻页切换详情，搜索全量，统计不受队列筛选影响', async () => {
    const rows = Array.from({ length: 13 }, (_, index) => ({ ...feedback, id: String(index), scenario: '培训场景' + index }))
    const { wrapper, click } = panel(rows)
    await flushPromises()
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('.feedback-detail h2').text()).toBe('培训场景12')
    await wrapper.get('[aria-label="搜索反馈"]').setValue('场景0')
    await flushPromises()
    expect(wrapper.get('.feedback-detail h2').text()).toBe('培训场景0')
    await click('统计分析')
    await click('全部')
    expect(wrapper.get('.figures strong').text()).toBe('13')
  })

  it('迟到的旧反馈不能覆盖新选择或切换后的工作空间', async () => {
    let finish!: (value: FeedbackDetail) => void
    const late = new Promise<FeedbackDetail>(resolve => { finish = resolve })
    const other = { ...feedback, id: 'second', scenario: '新选择' }
    const getFeedback = vi.fn().mockReturnValueOnce(late).mockResolvedValueOnce({ feedback: other, events: [], actions: [] })
    const { wrapper } = panel([feedback, other], ['FEEDBACK_READ'], { getFeedback })
    await flushPromises()
    await wrapper.findAll('.choice')[1]!.trigger('click')
    await flushPromises()
    finish({ feedback, events: [], actions: [] })
    await flushPromises()
    expect(wrapper.get('.feedback-detail h2').text()).toBe('新选择')
    await wrapper.setProps({ workspaceId: 'other' })
    await flushPromises()
    expect(wrapper.find('.feedback-detail').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('新选择')
  })
})

describe('登记、处置与权限', () => {
  it('单独启用反馈时保留版本登记，不展示清单输入或查询领取记录', async () => {
    const listClaims = vi.fn()
    const { wrapper, click } = panel([], ['FEEDBACK_READ', 'FEEDBACK_CREATE'], { listClaims })
    await flushPromises()
    await click('登记反馈')
    expect(wrapper.get('form').text()).toContain('版本 ID')
    expect(wrapper.get('form').text()).not.toContain('清单 ID')
    expect(listClaims).not.toHaveBeenCalled()
  })

  it('按需加载本人领取，锁定关联版本，失败重试复用键，修改内容后换键', async () => {
    const claim = { id: 'mine', consumerId: 'user-1', assetId: 'a', assetVersionId: 'v', releaseId: 'r', title: '本人的资料', claimedAt: feedback.createdAt }
    const listClaims = vi.fn().mockResolvedValueOnce({ ...page([{ ...claim, id: 'other', consumerId: 'user-2', title: '他人资料' }]), hasMore: true }).mockResolvedValueOnce(page([claim]))
    const createFeedback = vi.fn().mockRejectedValueOnce(new Error('失败')).mockRejectedValueOnce(new Error('失败')).mockResolvedValue({ feedback, events: [], actions: [] })
    const { wrapper, click } = panel([], ['FEEDBACK_READ', 'FEEDBACK_CREATE', 'CLAIM_READ'], { createFeedback, listClaims })
    await flushPromises()
    expect(listClaims).not.toHaveBeenCalled()
    await click('登记反馈')
    expect(wrapper.text()).not.toContain('他人资料')
    await wrapper.get('form select').setValue('mine')
    expect(wrapper.get('.binding').text()).toContain('本人的资料')
    await wrapper.get('form input').setValue(' 咨询 ')
    await wrapper.get('textarea').setValue('版本问题')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('失败')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    await wrapper.get('textarea').setValue('更新版本')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(createFeedback.mock.calls[0]![1]).toEqual(createFeedback.mock.calls[1]![1])
    expect(createFeedback.mock.calls[2]![1]).not.toEqual(createFeedback.mock.calls[0]![1])
    expect(createFeedback).toHaveBeenLastCalledWith('workspace-1', expect.any(String), {
      assetId: 'a', versionId: 'v', releaseId: 'r', claimId: 'mine', scenario: '咨询', content: '更新版本',
    })
    expect(wrapper.text()).toContain('反馈已登记并绑定具体版本')
  })

  it('切到不产生变更时不提交残留的计划和资产，更新锁版本，失败保留关闭说明', async () => {
    const listPlans = vi.fn().mockResolvedValue(page([{ id: '1', title: '草稿计划甲', status: 'DRAFT' }, { id: '2', title: '已启用计划', status: 'ACTIVE' }]))
    const feedbackAction = vi.fn().mockResolvedValueOnce({ feedback: { ...feedback, status: 'ACTIONED', lockVersion: 1 }, actions: [], events: [] }).mockRejectedValueOnce(new Error('版本冲突'))
    const { wrapper, click } = panel([feedback], ['FEEDBACK_READ', 'FEEDBACK_MANAGE', 'PLAN_READ', 'PLAN_MANAGE'], { listPlans, feedbackAction })
    await flushPromises()
    await click('转为后续行动')
    expect(listPlans).not.toHaveBeenCalled()
    await wrapper.get('form select').setValue('NEXT_ROUND')
    await flushPromises()
    expect(wrapper.text()).not.toContain('已启用计划')
    await wrapper.findAll('form select')[1]!.setValue('1')
    await wrapper.get('form select').setValue('NO_ACTION')
    await wrapper.get('textarea').setValue(' 仅记录 ')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(feedbackAction).toHaveBeenCalledWith('workspace-1', feedback.id, 'actions', { lockVersion: 0, actionType: 'NO_ACTION', summary: '仅记录' })
    expect(wrapper.get('form button[type=submit]').attributes('disabled')).toBeDefined()
    await wrapper.get('textarea').setValue('已经核实')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(feedbackAction).toHaveBeenLastCalledWith('workspace-1', feedback.id, 'close', { lockVersion: 1, resolution: '已经核实' })
    expect(wrapper.get('textarea').element.value).toBe('已经核实')
    await click('重新读取当前状态')
    expect(feedbackAction).toHaveBeenCalledTimes(2)
  })

  it('下一轮按工作空间时间提交完整需求，不发送默认修订目标，转行动后仍需关闭', async () => {
    const listPlans = vi.fn().mockResolvedValue(page([{ id: 'next', title: '下一轮', status: 'DRAFT' }]))
    const feedbackAction = vi.fn().mockResolvedValue({
      feedback: { ...feedback, status: 'ACTIONED', lockVersion: 1 },
      actions: [{ id: 'a', actionType: 'NEXT_ROUND', summary: '补全案例', planId: 'next', requirementId: 'req-01' }],
      events: [],
    })
    const { wrapper, click } = panel([feedback], ['FEEDBACK_READ', 'FEEDBACK_MANAGE', 'PLAN_READ', 'PLAN_MANAGE'], { listPlans, feedbackAction })
    await flushPromises()
    await click('转为后续行动')
    await wrapper.get('form select').setValue('NEXT_ROUND')
    await flushPromises()
    await wrapper.findAll('form select')[1]!.setValue('next')
    await wrapper.findAll('form input')[0]!.setValue('课程案例')
    await wrapper.findAll('form input')[1]!.setValue('case')
    await wrapper.get('input[type=number]').setValue(2)
    await wrapper.get('textarea').setValue('补全案例')
    expect(wrapper.get('form button[type=submit]').attributes('disabled')).toBeDefined()
    await wrapper.get('input[type=datetime-local]').setValue('2027-01-01T08:00')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(feedbackAction).toHaveBeenCalledWith('workspace-1', feedback.id, 'actions', {
      actionType: 'NEXT_ROUND', lockVersion: 0, summary: '补全案例', planId: 'next', requirementTitle: '课程案例',
      requirementType: 'case', quantity: 2, deadlineAt: '2027-01-01T00:00:00.000Z',
    })
    expect(wrapper.get('.feedback-detail .status-tag').text()).toBe('已转行动')
    expect(wrapper.text()).toContain('req-01')
    expect(wrapper.get('form h3').text()).toBe('关闭反馈')
  })

  it('文件摘要保留截断提示和原始标识，可以按文件哈希过滤', async () => {
    const businessExport = vi.fn().mockResolvedValue({
      workspaceId: 'workspace-1', generatedAt: feedback.createdAt, fileManifestComplete: false, counts: { contentFiles: 1200 },
      fileManifest: [{ fileId: 'file-1', originalName: '案例.pdf', sizeBytes: 2048, securityStatus: 'CLEAN', sha256: 'abc123' }],
    })
    const { wrapper, click } = panel([], ['EXPORT_DATA', 'FILE_READ'], { businessExport })
    await click('生成导出摘要')
    expect(wrapper.text()).toContain('摘要最多展示 1000 项')
    expect(wrapper.get('.file').text()).toContain('file-1')
    await wrapper.get('input[type=search]').setValue('missing')
    expect(wrapper.find('.file').exists()).toBe(false)
    await wrapper.get('input[type=search]').setValue('ABC123')
    expect(wrapper.get('.file').text()).toContain('案例.pdf')
  })

  it('仅导出角色不查询反馈，撤销权限后丢弃正在下载的明细', async () => {
    const save = vi.spyOn(download, 'saveBlob').mockImplementation(() => {})
    let finish!: (blob: Blob) => void
    const downloadBusinessDetails = vi.fn(() => new Promise<Blob>(resolve => { finish = resolve }))
    const { wrapper, api, click } = panel([], ['EXPORT_DATA'], { downloadBusinessDetails })
    expect(api.listFeedback).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('统计分析')
    await click('下载业务明细 JSON')
    expect(downloadBusinessDetails).toHaveBeenCalledWith('workspace-1')
    await wrapper.setProps({ permissions: ['FEEDBACK_READ'] })
    finish(new Blob())
    await flushPromises()
    expect(save).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('下载业务明细 JSON')
  })
})
