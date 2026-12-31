import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { WorkspacePermission } from '../types/api'
import OverviewPanel from './OverviewPanel.vue'

/** 使用独立的概览实例，校验不同成员不会共享任务或入口。 */
function mountOverview(permissions: WorkspacePermission[], listWorkOrders = vi.fn(), workspaceId = 'a') {
  return mount(OverviewPanel, { props: {
    workspaceId, timezone: 'Asia/Shanghai', permissions, assets: [], busy: false,
    api: { listWorkOrders } as unknown as PlatformApi,
  } })
}

describe('工作台按实际权限引导', () => {
  it('无空间时直接创建，不显示未授权指标，不发出制作单查询', async () => {
    const list = vi.fn()
    const wrapper = mountOverview([], list, '')
    expect(wrapper.get('h1').text()).toBe('创建第一个工作空间')
    expect(wrapper.text()).not.toContain('未授权')
    await wrapper.get('input').setValue('  品牌组  ')
    await wrapper.get('input').trigger('keyup', { key: 'Enter' })
    expect(wrapper.emitted('createWorkspace')).toEqual([['品牌组', { mode: 'SIMPLE', joinAsProducer: false }]])
    expect(list).not.toHaveBeenCalled()
  })

  it('管理账号只打开角色配置，不隐式授予上传权限', async () => {
    const list = vi.fn()
    const wrapper = mountOverview(['WORKSPACE_MANAGE_MEMBERS'], list)
    expect(wrapper.text()).not.toContain('上传内容')
    await wrapper.get('.welcome .primary').trigger('click')
    expect(wrapper.emitted('configureSelf')).toHaveLength(1)
    expect(list).not.toHaveBeenCalled()
  })

  it('只展示未结束的制作单，按空间时间排序并转交选中的任务', async () => {
    const list = vi.fn().mockResolvedValue({ items: [
      { id: 'late', title: '第二份', status: 'ASSIGNED', dueAt: '2026-12-03T02:00:00Z' },
      { id: 'old', title: '已结束', status: 'CANCELLED' },
      { id: 'first', title: '第一份', status: 'IN_REVIEW', dueAt: '2026-12-02T02:00:00Z' },
    ] })
    const wrapper = mountOverview(['WORK_ORDER_READ'], list)
    await flushPromises()
    expect(list).toHaveBeenCalledWith('a', '', 0, 100)
    expect(wrapper.findAll('.desk-item')).toHaveLength(2)
    expect(wrapper.get('.desk-item').text()).toContain('第一份')
    expect(wrapper.get('.desk-item').text()).toContain('2026-12-02 10:00')
    await wrapper.get('.desk-item').trigger('click')
    expect(wrapper.emitted('showOrder')).toEqual([['first']])
  })

  it('切换空间后忽略前一空间的迟到结果', async () => {
    let finish!: (value: unknown) => void
    const list = vi.fn().mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ items: [] })
    const wrapper = mountOverview(['WORK_ORDER_READ'], list)
    await wrapper.setProps({ workspaceId: 'b' })
    finish({ items: [{ id: 'old', title: '旧空间任务', status: 'ASSIGNED' }] })
    await flushPromises()
    expect(list).toHaveBeenLastCalledWith('b', '', 0, 100)
    expect(wrapper.text()).not.toContain('旧空间任务')
    expect(wrapper.text()).toContain('当前列表没有进行中的制作单')
  })

  it('读取失败可重试，失败时不误报空列表', async () => {
    const list = vi.fn().mockRejectedValueOnce(new Error('读取失败')).mockResolvedValueOnce({ items: [] })
    const wrapper = mountOverview(['WORK_ORDER_READ'], list)
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('当前列表没有进行中的制作单')
    await wrapper.get('.request-feedback button').trigger('click')
    await flushPromises()
    expect(list).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('当前列表没有进行中的制作单')
  })
})
