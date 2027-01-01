import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Workspace } from '../types/api'
import { ApiError } from '../api/client'
import IndustryModules from './IndustryModules.vue'

/** 模拟同一空间两个可选行为版本。 */
const row = { key: 'demo', name: '资料匹配', version: '0.1.0', rule: 'demo.match', fields: ['region'], types: ['demo.guide'], dependencies: [], behaviors: [1, 2], epoch: 0, status: 'DISABLED' }
/** 仅根据信任的服务端返回确认，不复用修改前的参数。 */
const plan = { key: 'demo', previewId: 'preview', action: 'ENABLE', behavior: 1, epoch: 0, requirements: 2, orders: 3, releases: 4, expiresAt: '2031-01-01T00:00:00Z', blockers: [] }
/** 只通过用户可见入口操作。 */
async function setup() {
  const api = { industryModules: vi.fn().mockResolvedValue([row]), previewIndustry: vi.fn().mockResolvedValue(plan), confirmIndustry: vi.fn() }
  const workspace = { id: 'a', timezone: 'UTC', lockVersion: 2 } as Workspace
  const view = mount(IndustryModules, { props: { api: api as unknown as PlatformApi, workspace } })
  await flushPromises()
  const button = (label: string) => view.findAll('button').find(item => item.text() === label)!
  /** 等待接口完成后再核对下一步。 */
  async function click(label: string) { await button(label).trigger('click'); await flushPromises() }
  return { api, view, button, click, workspace }
}

describe('行业能力设置', () => {
  it('新选规则必须重新预检，影响范围与当前版本一起确认', async () => {
    const { api, view, click } = await setup()
    await click('预检启用')
    expect(api.confirmIndustry).not.toHaveBeenCalled()
    expect(view.text()).toContain('2 项需求、3 张在途制作单、4 份开放或待开放清单')
    await view.get('select').setValue('2')
    expect(view.find('.impact').exists()).toBe(false)
    api.previewIndustry.mockResolvedValue({ ...plan, behavior: 2 })
    await click('预检启用')
    api.confirmIndustry.mockResolvedValue({ key: row.key, behavior: 2, epoch: 1, previewId: 'preview', enabled: true })
    api.industryModules.mockResolvedValue([{ ...row, status: 'ENABLED', epoch: 1, behavior: 2 }])
    await click('确认启用')
    expect(api.confirmIndustry).toHaveBeenCalledWith('a', { ...plan, behavior: 2 }, expect.any(String))
    expect(view.text()).toContain('已启用')
    expect(view.text()).toContain('配置第 1 版')
    view.unmount()
  })
  it('依赖不满足不能确认，配置已变化则清除旧预检', async () => {
    const { api, view, click, button } = await setup()
    api.previewIndustry.mockResolvedValueOnce({ ...plan, blockers: ['请先启用计划'] })
    await click('预检启用')
    expect(button('确认启用').attributes('disabled')).toBeDefined()
    await click('取消'); await click('预检启用')
    api.confirmIndustry.mockRejectedValue(new ApiError('配置已变化', 412, 'STALE_VERSION', 'trace'))
    await click('确认启用')
    expect(view.get('[role=alert]').text()).toContain('配置已变化')
    expect(view.find('.impact').exists()).toBe(false)
    view.unmount()
  })
  it('切换空间后迟到的预检不可继续使用', async () => {
    const { api, view, button, workspace } = await setup()
    let finish!: (result: typeof plan) => void
    api.previewIndustry.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    await button('预检启用').trigger('click')
    api.industryModules.mockResolvedValue([])
    await view.setProps({ workspace: { ...workspace, id: 'b' } })
    finish(plan)
    await flushPromises()
    expect(view.text()).toContain('未安装行业扩展')
    expect(view.find('.impact').exists()).toBe(false)
    view.unmount()
  })
})
