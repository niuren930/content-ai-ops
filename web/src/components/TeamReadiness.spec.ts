import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { WorkspacePermission } from '../types/api'
import TeamReadiness from './TeamReadiness.vue'

/** 不依赖角色名称，仅构造本次检查实际使用的权限与受众。 */
function person(userId: string, permissions: WorkspacePermission[], workspaceId = 'a') {
  return { workspaceId, userId, permissions, status: 'ACTIVE', audienceGroups: [] }
}

/** 只给测试管理员授权，业务权限通过成员响应独立校验。 */
function render(listMembers: ReturnType<typeof vi.fn>) {
  return mount(TeamReadiness, { props: { api: { listMembers } as unknown as PlatformApi, workspaceId: 'a',
    permissions: ['WORKSPACE_MANAGE_MEMBERS'], features: ['PLANNING', 'DISTRIBUTION'] } })
}

describe('团队分工检查', () => {
  it('展开后按权限跨页检查，不能自审，不把停用、跨空间或未分组成员计为就绪', async () => {
    const author = person('author', ['ASSET_READ', 'ASSET_WRITE', 'FILE_READ', 'FILE_WRITE', 'ASSET_REVIEW'])
    const review = person('review', ['ASSET_READ', 'FILE_READ', 'ASSET_REVIEW'])
    const reader = person('reader', ['CLAIM_READ', 'CLAIM_USE'])
    const list = vi.fn().mockResolvedValueOnce({ items: [author, { ...review, status: 'DISABLED' }, reader], hasMore: true })
      .mockResolvedValueOnce({ items: [{ ...review, workspaceId: 'b' }] })
      .mockResolvedValueOnce({ items: [author, review, { ...reader, audienceGroups: ['东区'] }] })
    const wrapper = render(list)
    expect(list).not.toHaveBeenCalled()
    await wrapper.get('[aria-expanded]').trigger('click')
    await flushPromises()
    expect(list).toHaveBeenLastCalledWith('a', 1, 100)
    expect(wrapper.get('[role=status]').text()).toContain('1 / 7')
    await wrapper.findAll('button').find(button => button.text() === '重新检查')!.trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=status]').text()).toContain('3 / 7')
    await wrapper.get('.actions .secondary').trigger('click')
    expect(wrapper.emitted('manage')).toHaveLength(1)
    await wrapper.setProps({ features: ['PLANNING'] })
    expect(wrapper.get('[role=status]').text()).toContain('2 / 4')
    wrapper.unmount()
  })

  it('读取失败不显示缺岗，撤权后丢弃重试结果并停止翻页', async () => {
    let finish!: (value: unknown) => void
    const list = vi.fn().mockRejectedValueOnce(new Error('暂不可用'))
      .mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = render(list)
    await wrapper.get('[aria-expanded]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('暂不可用')
    expect(wrapper.find('li').exists()).toBe(false)
    await wrapper.get('[role=alert] button').trigger('click')
    await wrapper.setProps({ permissions: [] })
    finish({ items: [person('old', ['ASSET_PUBLISH'])], hasMore: true })
    await flushPromises()
    expect(list).toHaveBeenCalledTimes(2)
    expect(wrapper.find('section').exists()).toBe(false)
    wrapper.unmount()
  })
})
