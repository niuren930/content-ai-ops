import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import { ApiError } from '../api/client'
import { canVisit } from '../constants/workspaceMenu'
import ReportCenter from './ReportCenter.vue'

/** 模拟同一份已确认的制作范围。 */
const parameters = { template: 'core.production', period: 'LAST_WEEK', typeCode: 'guide', feedback: false, details: true } as const
/** 标题与明细含不可信字符，必须由文本节点渲染。 */
const document = { title: '<img>制作', parameters, templateVersion: 1, observedAt: '2026-05-01T00:00:00Z', scope: '全部组织', notes: ['按原截止时间'], metrics: [
  { label: '首审通过率', unit: '单', metric: { key: 'core.first_pass', version: 1, unit: 'PERCENT', reason: 'NO_SAMPLE' } },
], rows: [{ sourceId: 'order', label: '说明书', detail: '<script>不可信</script>' }] }
/** 预览没有生成时间。 */
const preview = { reportId: 'first', versionId: 'first', expiresAt: '2026-05-01T00:10:00Z', document }
/** 避免测试中依赖轮询速度。 */
const completed = { kind: 'GENERATE', id: 'job', status: 'SUCCEEDED', versionId: 'first' }
/** 单个定向授权。 */
const share = { id: 'link', versionId: 'first', expiresAt: preview.expiresAt }
/** 只通过界面交互确认和重新生成。 */
async function setup() {
  const api = {
    templates: vi.fn().mockResolvedValue([{ key: 'core.production', title: '制作与审核报告' }, { key: 'core.usage', title: '清单使用报告', feedback: true }]),
    preview: vi.fn().mockResolvedValue(preview), confirm: vi.fn().mockResolvedValue(completed),
    version: vi.fn().mockResolvedValue({ ...preview, expiresAt: undefined, generatedAt: document.observedAt, versionNo: 1 }),
    shared: vi.fn().mockResolvedValue({ ...preview, expiresAt: undefined, generatedAt: document.observedAt, versionNo: 1 }),
    shares: vi.fn().mockResolvedValue({ items: [share], hasMore: false }), retry: vi.fn().mockResolvedValue(completed), feedback: vi.fn(),
  }
  const listReleases = vi.fn().mockResolvedValue({ items: [{ workspaceId: 'w', id: 'r', currentRevisionNo: 2, revision: { title: '换版', audience: '区域乙', channel: '站内' } },
    { workspaceId: 'other', id: 'secret' }], hasMore: false })
  const center = mount(ReportCenter, { props: { api: { reports: () => api, listReleases } as unknown as PlatformApi,
    workspaceId: 'w', initial: parameters, timezone: 'Asia/Shanghai', canExport: true } })
  await flushPromises()
  /** 按可见文字操作。 */
  async function click(text: string) {
    const button = center.findAll('button').find(b => b.text().includes(text))!
    await button.trigger('click')
    await flushPromises()
  }
  /** 提交报告条件。 */
  async function submit() { await center.get('form').trigger('submit'); await flushPromises() }
  return { center, api, click, submit }
}

describe('报告中心', () => {
  it('仅整包读取范围可凭清单和领取组合进入，管理或导出权限不扩大范围', () => {
    expect(canVisit('reports', ['EXPORT_DATA', 'WORKSPACE_MANAGE_MEMBERS'])).toBe(false)
    expect(canVisit('reports', ['CLAIM_READ', 'RELEASE_READ'])).toBe(false)
    expect(canVisit('reports', ['CLAIM_READ', 'RELEASE_READ'], true)).toBe(true)
    expect(canVisit('reports', ['WORK_ORDER_READ'])).toBe(true)
  })
  it('带入问答条件不触发写入，确认和重新生成使用独立预览令牌', async () => {
    const { center, api, click, submit } = await setup()
    expect(api.preview).not.toHaveBeenCalled()
    await submit()
    expect(api.preview).toHaveBeenCalledWith(parameters, undefined)
    expect(api.confirm).not.toHaveBeenCalled()
    expect(center.text()).toContain('暂无样本')
    expect(center.find('script,img').exists()).toBe(false)
    expect(center.text()).toContain('<script>不可信</script>')
    await click('确认生成报告')
    expect(api.confirm).toHaveBeenCalledWith('first', expect.any(String), undefined)
    await click('重新生成')
    expect(center.get('select').element.value).toBe('LAST_WEEK')
    api.preview.mockResolvedValueOnce({ ...preview, versionId: 'second' })
    await submit()
    expect(api.preview).toHaveBeenLastCalledWith(parameters, 'first')
    await click('确认生成新版')
    expect(api.confirm).toHaveBeenLastCalledWith('second', expect.any(String), 'first')
    center.unmount()
  })
  it('失败作业显式重试，沿用原始作业标识', async () => {
    const { center, api, click, submit } = await setup()
    api.confirm.mockResolvedValueOnce({ ...completed, status: 'FAILED' })
    await submit(); await click('确认生成报告')
    expect(api.version).not.toHaveBeenCalled()
    await click('重试作业')
    expect(api.retry).toHaveBeenCalledWith('job')
    expect(api.confirm).toHaveBeenCalledTimes(1)
    expect(center.text()).toContain('第 1 版')
    center.unmount()
  })
  it('切换到清单清除制作条件，拒绝外空间的选项', async () => {
    const { center, api, click, submit } = await setup()
    await click('清单使用报告')
    expect(center.text()).toContain('换版 · 修订 2 · 区域乙')
    expect(center.find('option[value="secret"]').exists()).toBe(false)
    await center.get('select').setValue('r')
    await center.findAll('input[type=checkbox]')[1].setValue(true)
    await submit()
    expect(api.preview).toHaveBeenCalledWith({ template: 'core.usage', sourceId: 'r', details: true, feedback: true }, undefined)
    center.unmount()
  })
  it('收件人不能转发或导出，反馈时发现撤权清除已打开内容', async () => {
    const { center, api, click } = await setup()
    await click('收到的分享'); await click('查看分享')
    expect(center.text()).toContain('说明书')
    expect(center.text()).not.toMatch(/导出 CSV|重新生成$|确认分享/)
    api.feedback.mockRejectedValueOnce(new ApiError('权限已变化', 403, 'DENIED', 'req'))
    await click('范围有误')
    expect(api.feedback).toHaveBeenCalledWith('link', 'CHECK_SCOPE')
    expect(center.text()).not.toContain('说明书')
    expect(center.get('[role=alert]').text()).toContain('权限已变化')
    center.unmount()
  })
})
