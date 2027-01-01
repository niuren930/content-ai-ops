import { mount, flushPromises } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { scanConfigKey } from '../composables/useScanner'
import { ApiError } from '../api/client'
import type { PlatformApi } from '../api/platform'
import type { WorkspacePermission } from '../types/api'
import WorkspaceQuestions from './WorkspaceQuestions.vue'

/** 只在本轮查询可见的合成引文，包含可能被误作页面标记的原文。 */
const citation = { assetId: 'a', versionId: 'v2', versionNumber: 2, title: '保养', fileName: '检查.pdf', fileId: 'f', revision: 3, start: 30, quote: '<b>关闭电源</b>', ocrPage: 2, ocrConfidence: 89 }
/** 时间与正文来自同一结果。 */
const answer = { mode: 'MATCH', asOf: '2028-01-01T19:00:00Z', terms: ['设备'], citations: [citation] }
/** 弹窗只在页面有相应权限时才挂出入口。 */
function setup(permissions: WorkspacePermission[], model = false, embeddingEnabled = false) {
  Object.defineProperties(HTMLDialogElement.prototype, {
    showModal: { configurable: true, value(this: HTMLDialogElement) { this.open = true } },
    close: { configurable: true, value(this: HTMLDialogElement) { this.open = false; this.dispatchEvent(new Event('close')) } },
  })
  const api = { askLibrary: vi.fn().mockResolvedValue(answer), getCoverage: vi.fn(), listPlans: vi.fn(), listReleases: vi.fn(), inbox: vi.fn(), unitProgress: vi.fn(), productionReport: vi.fn(), feedbackReport: vi.fn(), usageReport: vi.fn() }
  const view = mount(WorkspaceQuestions, {
    props: { api: api as unknown as PlatformApi, workspaceId: 'w', name: '甲空间', timezone: 'Asia/Shanghai', permissions, showTargets: true, busy: false },
    global: { stubs: { teleport: true }, provide: { [scanConfigKey]: ref({ metadataMode: model ? 'MODEL' : 'OFF', embeddingEnabled }) } },
  })
  /** 用表单提交，等待异步结果渲染。 */
  async function submit() { await view.get('form').trigger('submit'); await flushPromises() }
  /** 只从对外开放的入口进入。 */
  async function show() { await view.get('.ask').trigger('click'); await flushPromises() }
  return { view, api, submit, show }
}

afterEach(() => {
  Reflect.deleteProperty(HTMLDialogElement.prototype, 'showModal')
  Reflect.deleteProperty(HTMLDialogElement.prototype, 'close')
})

describe('工作空间问答', () => {
  it('单独具备资产和领取读取权限时不能查询原件或单位名单', async () => {
    const { view } = setup(['ASSET_READ', 'CLAIM_READ'])
    expect(view.find('.ask').exists()).toBe(false)
    await view.setProps({ permissions: ['CLAIM_READ', 'RELEASE_READ'], showTargets: false })
    expect(view.find('.ask').exists()).toBe(false)
    view.unmount()
  })
  it('不开启模型，只渲染原文并跳回选中的版本', async () => {
    const { view, api, show, submit } = setup(['ASSET_READ', 'FILE_READ'])
    await show()
    expect(api.askLibrary).not.toHaveBeenCalled()
    expect(view.find('[type=checkbox]').exists()).toBe(false)
    await view.get('input').setValue('  设备保养  ')
    await submit()
    expect(api.askLibrary).toHaveBeenCalledWith('w', '设备保养', false, expect.any(AbortSignal))
    expect(view.get('blockquote').text()).toBe(citation.quote)
    expect(view.find('blockquote b').exists()).toBe(false)
    expect(view.text()).toContain('扫描件第 2 页')
    expect(view.text()).toContain('2028-01-02 03:00:00')
    await view.get('article button').trigger('click')
    expect(view.emitted('visit')).toEqual([[{ page: 'assets', id: 'a', versionId: 'v2' }]])
    expect(view.find('blockquote').exists()).toBe(false)
    view.unmount()
  })
  it('逐次确认模型选段，关闭、改问和切换空间都不会复现迟到的内容', async () => {
    const { view, api, show, submit } = setup(['ASSET_READ', 'FILE_READ'], true)
    for (const action of ['close', 'edit', 'switch']) {
      await show()
      await view.get('input').setValue('设备保养')
      expect(view.get<HTMLInputElement>('[type=checkbox]').element.checked).toBe(false)
      await view.get('[type=checkbox]').setValue(true)
      let finish!: (response: typeof answer) => void
      api.askLibrary.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      await submit()
      expect(api.askLibrary).toHaveBeenLastCalledWith('w', '设备保养', true, expect.any(AbortSignal))
      if (action === 'close') await view.get('[aria-label=关闭问答]').trigger('click')
      if (action === 'edit') await view.get('input').setValue('操作手册')
      if (action === 'switch') await view.setProps({ workspaceId: 'other' })
      expect(api.askLibrary.mock.calls.at(-1)![3].aborted).toBe(true)
      finish(answer)
      await flushPromises()
      expect(view.find('blockquote').exists()).toBe(false)
      expect(view.get<HTMLInputElement>('[type=checkbox]').element.checked).toBe(false)
      if (action === 'edit') await view.get('[aria-label=关闭问答]').trigger('click')
    }
    view.unmount()
  })
  it('仅按次开启近义检索，保持原件范围，展示实际回退原因', async () => {
    const { view, api, show, submit } = setup(['ASSET_READ', 'FILE_READ'], false, true)
    await show()
    await view.get('input').setValue('谁负责分发习题本？')
    // 提交时表单分支会更新，始终读取当前渲染中的复选框。
    const option = () => view.get<HTMLInputElement>('[type=checkbox]')
    expect(option().element.checked).toBe(false)
    await option().setValue(true)
    api.askLibrary.mockResolvedValueOnce({ ...answer, retrieval: 'HYBRID' })
    await submit()
    expect(api.askLibrary).toHaveBeenLastCalledWith('w', '谁负责分发习题本？', false, expect.any(AbortSignal), undefined, true)
    expect(option().element.checked).toBe(false)
    expect(view.text()).toContain('已合并原文和语义检索')
    await view.get('article .secondary').trigger('click')
    await view.get('input').setValue('保养操作')
    await option().setValue(true)
    await view.get('input').setValue('更换滤网')
    expect(option().element.checked).toBe(false)
    await option().setValue(true)
    api.askLibrary.mockResolvedValueOnce({ ...answer, retrieval: 'NOT_READY' })
    await submit()
    expect(api.askLibrary).toHaveBeenLastCalledWith('w', '更换滤网', false, expect.any(AbortSignal), { assetId: 'a', versionId: 'v2', fileId: 'f', revision: 3 }, true)
    expect(view.text()).toContain('当前范围没有就绪的语义索引')
    expect(view.get('blockquote').text()).toBe(citation.quote)
    view.unmount()
  })
  it('追问时只沿用指定原件，模型须重新授权，换版和跨空间响应不可展示', async () => {
    const { view, api, show, submit } = setup(['ASSET_READ', 'FILE_READ', 'ASSET_PUBLISH'], true)
    await show()
    await view.get('input').setValue('保养步骤')
    await view.get('[type=checkbox]').setValue(true)
    await submit()
    expect(api.askLibrary).toHaveBeenLastCalledWith('w', '保养步骤', true, expect.any(AbortSignal))
    await view.get('article .secondary').trigger('click')
    expect(view.get<HTMLInputElement>('[type=checkbox]').element.checked).toBe(false)
    expect(view.text()).not.toContain('关闭电源')
    await view.get('input').setValue('保养到期时间')
    api.askLibrary.mockResolvedValueOnce({ ...answer, citations: [{ ...citation, versionId: 'v3' }] })
    await submit()
    expect(api.askLibrary).toHaveBeenLastCalledWith('w', '保养到期时间', false, expect.any(AbortSignal), { assetId: 'a', versionId: 'v2', fileId: 'f', revision: 3 })
    expect(api.inbox).not.toHaveBeenCalled()
    expect(view.get('[role=alert]').text()).toContain('与选定来源不符')
    expect(view.find('blockquote').exists()).toBe(false)
    api.askLibrary.mockResolvedValueOnce({ ...answer, mode: 'NO_ANSWER', citations: [] })
    await submit()
    expect(view.text()).toContain('选中附件内没有可核实的依据')
    await view.setProps({ workspaceId: 'other' })
    await show()
    expect(view.text()).not.toContain('只在选中附件追问')
    await view.get('input').setValue('刚才这份资料呢？')
    await submit()
    expect(view.text()).toContain('没有可沿用')
    expect(api.askLibrary).toHaveBeenCalledTimes(3)
    await view.get('input').setValue('保养步骤')
    await submit()
    expect(api.askLibrary).toHaveBeenLastCalledWith('other', '保养步骤', false, expect.any(AbortSignal))
    view.unmount()
  })
  it('领取追问连续切换全员、确认与代表，清单沿用，拒绝后不复现旧明细', async () => {
    const { view, api, show, submit } = setup(['CLAIM_READ', 'RELEASE_READ', 'ASSET_READ', 'FILE_READ'])
    api.listReleases.mockResolvedValue({ items: [{ workspaceId: 'w', id: 'r', status: 'OPEN', revision: { title: '培训包' } }] })
    const counts = { expected: 4, complete: 3, confirmed: 2, allComplete: 2, allConfirmed: 1, capturedAt: answer.asOf, unassigned: 0 }
    api.unitProgress.mockResolvedValue({ counts, units: { items: [{ name: '西街店', unitId: 'west', complete: 1, confirmed: 0, expected: 2 }] } })
    await show()
    await view.get('input').setValue('哪些单位没有人领齐？')
    await flushPromises()
    await view.get('select').setValue('r')
    await submit()
    await view.get('input').setValue('全员呢？')
    expect(view.text()).not.toContain('西街店')
    await submit()
    expect(api.unitProgress).toHaveBeenLastCalledWith('w', 'r', 0, 10, 'INCOMPLETE')
    await view.get('section .follow button:last-child').trigger('click')
    expect(api.unitProgress).toHaveBeenCalledTimes(2)
    await submit()
    expect(api.unitProgress).toHaveBeenLastCalledWith('w', 'r', 0, 10, 'NOT_ALL_CONFIRMED')
    expect(view.text()).toContain('3 / 4 个单位尚未全员确认使用')
    expect(view.text()).toContain('确认使用 0 / 2 人')
    await view.get('input').setValue('按代表呢？')
    await submit()
    expect(api.unitProgress).toHaveBeenLastCalledWith('w', 'r', 0, 10, 'NO_CONFIRMATION')
    expect(view.text()).toContain('2 / 4 个单位无人确认使用')
    api.unitProgress.mockRejectedValueOnce(new ApiError('授权已变更', 403, 'FORBIDDEN', 't'))
    await submit()
    expect(view.text()).toContain('授权已变更')
    expect(view.text()).not.toContain('西街店')
    expect(view.text()).not.toContain('培训包')
    expect(view.text()).not.toContain('沿用已选清单')
    expect(api.askLibrary).not.toHaveBeenCalled()
    view.unmount()
  })
  it('计划追问按同一类型重查最新批次，类型退出时不放宽范围', async () => {
    const { view, api, show, submit } = setup(['PLAN_READ'])
    const plan = { workspaceId: 'w', id: 'p', title: '资料准备', revisionNo: 3 }
    const run = { id: 'one', workspaceId: 'w', planId: 'p', planRevisionNo: 3, runNumber: 1, status: 'COMPLETED', asOf: answer.asOf, summary: { requiredQuantity: 4, eligibleQuantity: 2, missingQuantity: 2, pendingListingQuantity: 2 } }
    const guide = { id: 'guide', title: '课程讲义', typeCode: 'guide', required: true, missingQuantity: 1, pendingListingQuantity: 1, exclusions: [] }
    const manual = { ...guide, id: 'manual', title: '设备资料', typeCode: 'manual' }
    api.listPlans.mockResolvedValue({ items: [plan] })
    api.getCoverage.mockResolvedValue({ plan, run, lines: [guide, manual] })
    await show()
    await view.get('select').setValue('p')
    await submit()
    await view.get('input').setValue('只看上一类')
    await submit()
    expect(api.getCoverage).toHaveBeenCalledTimes(1)
    await view.get('[aria-label=选择资料类型]').setValue('guide')
    await submit()
    expect(view.text()).toContain('课程讲义 · 缺 1 份')
    expect(view.text()).not.toContain('设备资料')
    await view.get('section .follow button').trigger('click')
    api.getCoverage.mockResolvedValueOnce({ plan, run: { ...run, id: 'two', runNumber: 2 }, lines: [guide, manual] })
    await submit()
    expect(view.text()).toContain('第 2 批重新核对')
    expect(view.text()).toContain('课程讲义 · 待上架 1 份')
    expect(view.text()).not.toContain('设备资料')
    await view.get('input').setValue('只看上一类')
    api.getCoverage.mockResolvedValueOnce({ plan, run, lines: [manual] })
    await submit()
    expect(view.text()).toContain('本批没有所选类型')
    expect(view.text()).not.toContain('设备资料')
    expect(api.getCoverage).toHaveBeenCalledTimes(4)
    expect(api.getCoverage).toHaveBeenLastCalledWith('w', 'p')
    view.unmount()
  })
  it('到期条件冲突时要求确认，使用快捷问题后只查询未来四十八小时', async () => {
    const { view, api, show, submit } = setup(['ASSET_READ', 'FILE_READ', 'ASSET_PUBLISH'])
    api.inbox.mockResolvedValue({ items: [] })
    await show()
    await view.get('input').setValue('未来 7 天到期')
    await submit()
    await view.get('input').setValue('未来 30 天到期')
    await submit()
    expect(view.get('[role=alert]').text()).toContain('请明确选择')
    expect(api.inbox).toHaveBeenCalledTimes(1)
    await view.get('input').setValue('只看 48 小时')
    await submit()
    expect(api.inbox).toHaveBeenLastCalledWith('w', 'EXPIRING_SOON', 0, 10)
    await view.get('form .scope button').trigger('click')
    expect(view.find('section h3').exists()).toBe(false)
    expect(view.get<HTMLInputElement>('input').element.value).toBe('')
    await view.get('input').setValue('设备手册')
    await submit()
    expect(api.askLibrary).toHaveBeenCalledWith('w', '设备手册', false, expect.any(AbortSignal))
    view.unmount()
  })
  it('按上周首审队列查看返工，周期沿用，打开原单独立重新鉴权', async () => {
    const { view, api, show, submit } = setup(['WORK_ORDER_READ', 'ASSET_READ', 'FILE_READ'])
    const metric = { version: 1, unit: 'PERCENT', numerator: 0, denominator: 1, value: 0 }
    const report = { workspaceId: 'w', window: { timezone: 'Asia/Shanghai', period: 'LAST_WEEK', observedAt: answer.asOf }, restricted: true,
      delivery: { ...metric, key: 'core.delivery_ontime', numerator: 1, value: 100 }, firstPass: { ...metric, key: 'core.first_pass' },
      rework: { ...metric, key: 'core.rework_mean', unit: 'MEAN', numerator: 2, value: 2 }, late: 0, overdue: 0, upcoming: 0, inProgress: 0,
      byType: [{ typeCode: 'guide', returns: 2, reviewed: 1, firstPassed: 0 }], assignees: { me: '张老师' },
      evidence: { items: [{ id: 'o', title: '课程资料', status: 'APPROVED', typeCode: 'guide', assigneeId: 'me', dueAt: answer.asOf, firstReviewedAt: answer.asOf, firstPassed: false, returns: 2 }], page: 0, size: 10, hasMore: false } }
    api.productionReport.mockResolvedValueOnce({ ...report, focus: 'FIRST_REVIEW' }).mockResolvedValueOnce({ ...report, focus: 'REWORK' })
    await show()
    await view.get('input').setValue('上周首审通过率是多少？')
    await submit()
    expect(view.text()).toContain('本人可见的部分任务')
    expect(view.get('[data-metric="core.first_pass"]').text()).toContain('0.0%')
    expect(view.get('[data-metric="core.rework_mean"]').text()).toContain('2.0 次/单')
    await view.get('input').setValue('返工呢？')
    expect(view.text()).not.toContain('张老师')
    await submit()
    expect(api.productionReport).toHaveBeenLastCalledWith('w', { period: 'LAST_WEEK', focus: 'REWORK', typeCode: '' }, 0, 10, expect.any(AbortSignal))
    expect(api.askLibrary).not.toHaveBeenCalled()
    await view.get('.production article button').trigger('click')
    expect(view.emitted('openOrder')).toEqual([['o']])
    expect(view.text()).not.toContain('课程资料')
    view.unmount()
  })
  it('使用率区分确认与下载，返回其他清单修订时清除旧结果', async () => {
    const { view, api, show, submit } = setup(['CLAIM_READ', 'RELEASE_READ'])
    api.listReleases.mockResolvedValue({ items: [{ workspaceId: 'w', id: 'r', currentRevisionNo: 1, status: 'OPEN', revision: { title: '活动', id: 'v' } }] })
    const metric = { version: 1, key: 'core.use_rate', unit: 'PERCENT', numerator: 1, denominator: 3, value: 33.3 }
    const data = { workspaceId: 'w', releaseId: 'r', revisionId: 'v', revisionNo: 1, observedAt: answer.asOf, capturedAt: answer.asOf,
      claimRate: metric, useRate: metric, downloaded: 1, complete: 0, allConfirmed: 0,
      items: [{ itemId: '1', title: '没确认的讲义', claimed: 1, downloaded: 1, confirmed: 0 }, { itemId: '2', title: '已用案例', claimed: 1, downloaded: 0, confirmed: 1 }] }
    api.usageReport.mockResolvedValueOnce(data).mockResolvedValueOnce({ ...data, revisionId: 'changed' })
    await show()
    await view.get('select').setValue('r')
    await view.get('input').setValue('哪些资料还没人确认使用？')
    await submit()
    expect(view.text()).toContain('没确认的讲义')
    expect(view.text()).not.toContain('已用案例')
    expect(view.text()).toContain('下载过 1 人 · 领齐 0 人 · 整包确认 0 人')
    expect(api.unitProgress).not.toHaveBeenCalled()
    await submit()
    expect(view.text()).toContain('清单修订已变化')
    expect(view.text()).not.toContain('没确认的讲义')
    view.unmount()
  })
  it('受限反馈只显示本人结果，按登记周期进入统计页', async () => {
    const { view, api, show, submit } = setup(['FEEDBACK_READ'])
    api.feedbackReport.mockResolvedValue({ personal: true, timezone: 'Asia/Shanghai', observedAt: answer.asOf, scenarios: [],
      closedRate: { key: 'core.feedback_closed', version: 1, unit: 'PERCENT', reason: 'NO_SAMPLE', denominator: 0, numerator: 0 } })
    await show()
    await view.get('input').setValue('近7天反馈关闭率')
    await submit()
    expect(api.feedbackReport).toHaveBeenCalledWith('w', 7, '')
    expect(view.text()).toContain('本人登记的反馈')
    expect(view.text()).toContain('暂无样本')
    expect(view.text()).not.toContain('0.0%')
    await view.get('section button').trigger('click')
    expect(view.emitted('visit')).toEqual([[{ page: 'feedback', id: '', period: 7 }]])
    view.unmount()
  })
  it('选项请求中继续输入仍可选择计划，明确标出旧批次和必需缺件', async () => {
    const { view, api, show, submit } = setup(['ASSET_READ', 'FILE_READ', 'PLAN_READ'])
    const plan = { workspaceId: 'w', id: 'p', title: '春季培训', revisionNo: 3 }
    let finish!: () => void
    api.listPlans.mockReturnValue(new Promise(resolve => { finish = () => resolve({ items: [plan, { ...plan, workspaceId: 'other', id: 'other', title: '不可见' }] }) }))
    await show()
    await view.get('input').setValue('还缺')
    await view.get('input').setValue('还缺哪些资料')
    finish()
    await flushPromises()
    expect(view.text()).not.toContain('不可见')
    expect(view.get<HTMLButtonElement>('[type=submit]').element.disabled).toBe(true)
    await view.get('select').setValue('p')
    api.getCoverage.mockResolvedValue({ plan, run: { workspaceId: 'w', planId: 'p', planRevisionNo: 2, status: 'COMPLETED', asOf: answer.asOf, summary: { requiredQuantity: 3, eligibleQuantity: 1, missingQuantity: 2, pendingListingQuantity: 1 } },
      lines: [{ id: 'one', title: '讲义', required: true, missingQuantity: 2, exclusions: [{ reason: 'TYPE_MISMATCH', count: 1 }] }] })
    await submit()
    expect(view.text()).toContain('结果已过时')
    expect(view.text()).toContain('讲义 · 缺 2 份')
    expect(view.text()).toContain('类型不符 × 1')
    expect(api.askLibrary).not.toHaveBeenCalled()
    await view.get('section button').trigger('click')
    expect(view.emitted('visit')).toEqual([[{ page: 'planning', id: 'p', versionId: undefined }]])
    view.unmount()
  })
  it('代表与全员分别按服务端分页，只有汇总时不显示单位名称', async () => {
    const { view, api, show, submit } = setup(['CLAIM_READ', 'RELEASE_READ'])
    const counts = { expected: 12, complete: 1, allComplete: 0, capturedAt: answer.asOf, unassigned: 1 }
    api.listReleases.mockResolvedValue({ items: [{ workspaceId: 'w', id: 'r', status: 'OPEN', revision: { title: '培训包' } }] })
    api.unitProgress.mockResolvedValueOnce({ counts, units: { items: [{ name: '西街店', unitId: 'west', complete: 0, expected: 1 }], hasMore: true } }).mockResolvedValue({ counts })
    await show()
    await view.get('select').setValue('r')
    await submit()
    expect(view.text()).toContain('11 / 12 个单位无人领齐')
    await view.get('[aria-label=下一页]').trigger('click')
    await flushPromises()
    expect(api.unitProgress).toHaveBeenCalledWith('w', 'r', 1, 10, 'NO_RECIPIENT')
    expect(view.text()).not.toContain('西街店')
    expect(view.text()).toContain('成员管理权限')
    await view.get('[type=checkbox]').setValue(true)
    await submit()
    expect(api.unitProgress).toHaveBeenLastCalledWith('w', 'r', 0, 10, 'INCOMPLETE')
    expect(view.text()).toContain('12 / 12 个单位尚未全员领齐')
    await view.get('section button').trigger('click')
    expect(view.emitted('visit')).toEqual([[{ page: 'distribution', id: 'r', versionId: undefined }]])
    view.unmount()
  })
  it('到期只显示有来源和截止时间的正式版，切换条件清空旧结果', async () => {
    const { view, api, show, submit } = setup(['ASSET_READ', 'ASSET_PUBLISH'])
    api.inbox.mockResolvedValueOnce({ items: [{ kind: 'VERSION_EXPIRY', detailId: 'v', targetId: 'a', dueAt: answer.asOf, title: '即将结束' }, { kind: 'ORDER_REVIEW', title: '无关任务' }] }).mockResolvedValue({ items: [] })
    await show()
    await submit()
    expect(api.inbox).toHaveBeenCalledWith('w', 'EXPIRING', 0, 10)
    expect(view.text()).toContain('即将结束')
    expect(view.text()).not.toContain('无关任务')
    await view.get('[type=checkbox]').setValue(true)
    expect(view.text()).not.toContain('即将结束')
    await submit()
    expect(api.inbox).toHaveBeenLastCalledWith('w', 'EXPIRED', 0, 10)
    expect(view.text()).toContain('暂无对应的正式版提醒')
    view.unmount()
  })
})
