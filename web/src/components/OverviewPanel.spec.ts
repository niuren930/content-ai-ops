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
  it('个人入口与团队入口可分别确认空间时区，不沿用其他表单的选择', async () => {
    const wrapper = mountOverview([], vi.fn(), '')
    await wrapper.get('.first-use select[aria-label="工作空间时区"]').setValue('America/New_York')
    await wrapper.get('.personal').trigger('click')
    await wrapper.get('.space-create summary').trigger('click')
    await wrapper.get('.creation-fields select[aria-label="工作空间时区"]').setValue('Asia/Shanghai')
    await wrapper.get('input[aria-label="工作空间名称"]').setValue('课程')
    await wrapper.get('.creation-fields button.primary').trigger('click')
    expect(wrapper.emitted('createWorkspace')).toEqual([
      ['我的空间', { mode: 'SIMPLE', joinAsProducer: true, timezone: 'America/New_York' }],
      ['课程', { mode: 'TEAM', joinAsProducer: false, timezone: 'Asia/Shanghai' }],
    ])
    wrapper.unmount()
  })

  it('无空间时直接创建，不显示未授权指标，不发出制作单查询', async () => {
    const list = vi.fn()
    const wrapper = mountOverview([], list, '')
    expect(wrapper.get('h1').text()).toBe('你想怎么开始？')
    expect(wrapper.emitted('createWorkspace')).toBeUndefined()
    await wrapper.get('.space-create summary').trigger('click')
    await wrapper.get('button[aria-label="简洁"]').trigger('click')
    expect(wrapper.text()).not.toContain('未授权')
    await wrapper.get('input').setValue('  品牌组  ')
    await wrapper.get('input').trigger('keyup', { key: 'Enter' })
    expect(wrapper.emitted('createWorkspace')).toEqual([['品牌组', { mode: 'SIMPLE', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, joinAsProducer: false }]])
    expect(list).not.toHaveBeenCalled()
  })

  it('个人入口仅在明确点击后以简洁模式创建并兼任制作人，忙碌时防止重复创建', async () => {
    const wrapper = mountOverview([], vi.fn(), '')
    expect(wrapper.get('.space-create').attributes('open')).toBeUndefined()
    expect(wrapper.emitted('createWorkspace')).toBeUndefined()
    await wrapper.get('.personal').trigger('click')
    expect(wrapper.emitted('createWorkspace')).toEqual([['我的空间', { mode: 'SIMPLE', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, joinAsProducer: true }]])
    await wrapper.setProps({ busy: true })
    expect(wrapper.get('.personal').attributes('disabled')).toBeDefined()
    await wrapper.get('.personal').trigger('click')
    expect(wrapper.emitted('createWorkspace')).toHaveLength(1)
  })

  it('团队入口默认仅管理空间，不把授予制作权限设为必选项', async () => {
    const wrapper = mountOverview([], vi.fn(), '')
    await wrapper.get('summary').trigger('click')
    await wrapper.get('input[aria-label="工作空间名称"]').setValue('编辑部')
    await wrapper.get('.creation-fields button.primary').trigger('click')
    expect(wrapper.emitted('createWorkspace')).toEqual([['编辑部', { mode: 'TEAM', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, joinAsProducer: false }]])
  })

  it('本人待办由服务端提前到首屏，即使仍有后续页也只请求一次并排除同事任务', async () => {
    const task = { status: 'IN_REVIEW', dueAt: '2026-12-03T02:00:00Z' }
    const list = vi.fn().mockResolvedValueOnce({ hasMore: true, items: [
      { ...task, title: '等待我审核', id: 'mine', reviewerId: 'me', dueAt: '2026-12-04T02:00:00Z' },
      { ...task, title: '同事的任务', id: 'other', reviewerId: 'other' },
    ] })
    const wrapper = mountOverview(['WORK_ORDER_READ','WORK_ORDER_REVIEW'], list)
    await wrapper.setProps({ userId: 'me' })
    await flushPromises()
    expect(list).toHaveBeenCalledExactlyOnceWith('a', '', 0, 4, true)
    expect(wrapper.text()).toContain('我的待办')
    expect(wrapper.text()).not.toContain('同事的任务')
    expect(wrapper.get('.desk-item').text()).toContain('等待我审核')
    await wrapper.get('.desk-item').trigger('click')
    expect(wrapper.emitted('showOrder')).toEqual([['mine']])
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
    expect(list).toHaveBeenCalledExactlyOnceWith('a', '', 0, 4, true)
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
    expect(list).toHaveBeenLastCalledWith('b', '', 0, 4, true)
    expect(wrapper.text()).not.toContain('旧空间任务')
    expect(wrapper.text()).toContain('暂无进行中的任务')
  })

  it('读取失败可重试，失败时不误报空列表', async () => {
    const list = vi.fn().mockRejectedValueOnce(new Error('读取失败')).mockResolvedValueOnce({ items: [] })
    const wrapper = mountOverview(['WORK_ORDER_READ'], list)
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('暂无进行中的任务')
    await wrapper.get('.request-feedback button').trigger('click')
    await flushPromises()
    expect(list).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('暂无进行中的任务')
  })
})
