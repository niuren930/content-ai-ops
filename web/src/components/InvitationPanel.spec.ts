import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import InvitationPanel from './InvitationPanel.vue'

/** 仅使用虚构账号和空间检验邀请授权与响应边界。 */
const invitation = {
  id: 'invite', workspaceId: 'a', workspaceName: '邀请空间', username: 'recipient',
  roles: ['CONSUMER'], audienceGroups: ['门店'], expiresAt: '2099-01-01T00:00:00Z',
}
const result = { items: [invitation], page: 0, size: 20, hasMore: false }

describe('站内邀请', () => {
  it('按预览提交角色和去重后的受众组，写成功后读取列表，可按签发标识撤销', async () => {
    const api = {
      invitations: vi.fn().mockResolvedValueOnce({ ...result, items: [] }).mockResolvedValueOnce(result).mockResolvedValue({ ...result, items: [] }),
      invite: vi.fn().mockResolvedValue(invitation), revokeInvitation: vi.fn(),
    }
    const wrapper = mount(InvitationPanel, { props: { api: api as unknown as PlatformApi, workspaceId: 'a' } })
    await flushPromises()
    expect(wrapper.find('input[value="OWNER"]').exists()).toBe(false)
    await wrapper.get('input[autocomplete="off"]').setValue(' recipient ')
    await wrapper.get('input[placeholder]').setValue('门店, 门店')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.invite).toHaveBeenCalledWith('a', 'recipient', ['CONSUMER'], ['门店'])
    await wrapper.findAll('button').find(button => button.text() === '撤销邀请')!.trigger('click')
    await flushPromises()
    expect(api.revokeInvitation).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text().includes('确认撤销'))!.trigger('click')
    await flushPromises()
    expect(api.revokeInvitation).toHaveBeenCalledWith(invitation)
    expect(wrapper.find('article').exists()).toBe(false)
    wrapper.unmount()
  })

  it('空收件箱支持主动核对，接受邀请只通知对应的空间', async () => {
    const api = { invitations: vi.fn().mockResolvedValueOnce({ ...result, items: [] }).mockResolvedValue(result),
      acceptInvitation: vi.fn().mockResolvedValue({ workspaceId: 'a' }) }
    const wrapper = mount(InvitationPanel, { props: { api: api as unknown as PlatformApi, first: true } })
    await flushPromises()
    expect(wrapper.get('.join-team').text()).toContain('加入已有团队')
    await wrapper.get('.join-team').trigger('click')
    await flushPromises()
    expect(api.invitations).toHaveBeenCalledTimes(2)
    await wrapper.get('article button').trigger('click')
    await flushPromises()
    expect(api.acceptInvitation).toHaveBeenCalledWith(invitation)
    expect(wrapper.emitted('joined')).toEqual([['a']])
    wrapper.unmount()
  })

  it('收件箱不能编辑角色，过期拒绝时不会切入未授权空间', async () => {
    const api = { invitations: vi.fn().mockResolvedValue(result), acceptInvitation: vi.fn().mockRejectedValue(new Error('邀请已失效')) }
    const wrapper = mount(InvitationPanel, { props: { api: api as unknown as PlatformApi } })
    await flushPromises()
    expect(api.invitations).toHaveBeenCalledWith(undefined, 0)
    expect(wrapper.find('form').exists()).toBe(false)
    await wrapper.get('article button').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('邀请已失效')
    expect(wrapper.emitted('joined')).toBeUndefined()
    wrapper.unmount()
  })
})
