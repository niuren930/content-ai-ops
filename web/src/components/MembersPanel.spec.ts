import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { Member } from '../types/api'
import MembersPanel from './MembersPanel.vue'

const owner: Member = { workspaceId: 'a', userId: 'owner', username: 'owner', displayName: 'Owner',
  roleCode: 'OWNER', roles: ['OWNER'], permissions: ['WORKSPACE_MANAGE_MEMBERS'], audienceGroups: [], status: 'ACTIVE', lockVersion: 4 }

describe('MembersPanel', () => {
  it('preserves owner identity and submits an explicit role combination with the read concurrency version', async () => {
    const wrapper = mount(MembersPanel, { props: { members: [owner], denied: false, busy: false } })
    await wrapper.get('tbody button').trigger('click')
    const form = wrapper.get('form')
    await form.get('input[value="OPERATOR"]').setValue(true)
    await form.trigger('submit')
    expect(wrapper.emitted('updateMember')?.[0]).toEqual(['owner', {
      deniedPermissions: [], roles: ['OWNER', 'OPERATOR'], status: 'ACTIVE', lockVersion: 4,
    }])
    expect(form.text()).toContain('最后一名有效管理员')
  })

  it('saves explicit audience groups separately with the membership lock version', async () => {
    const wrapper = mount(MembersPanel, { attachTo: document.body, props: { members: [owner], denied: false, busy: false } })
    await wrapper.get('tbody button').trigger('click')
    const form = wrapper.get('form')
    await form.findAll('button').find(button => button.text() === '受众组')!.trigger('click')
    const audienceInput = form.find('input[placeholder*="consultants-east"]')
    await audienceInput.setValue('consultants-east, internal-review')
    const saveAudiences = form.findAll('button').find((button) => button.text() === '仅保存受众组')!
    await saveAudiences.trigger('click')
    expect(wrapper.emitted('updateMemberAudiences')?.[0]).toEqual(['owner', {
      audienceGroups: ['consultants-east', 'internal-review'], lockVersion: 4,
    }])
    expect(wrapper.emitted('updateMember')).toBeUndefined()
    wrapper.unmount()
  })
  it('submits explicit denials together with the original lock version', async () => {
    const wrapper = mount(MembersPanel, { props: { members: [owner], denied: false, busy: false } })
    await wrapper.get('tbody button').trigger('click')
    const form = wrapper.get('form')
    await form.get('input[value="FILE_READ"]').setValue(true)
    await form.get('input[value="EXPORT_DATA"]').setValue(true)
    await form.trigger('submit')
    expect(wrapper.emitted('updateMember')?.[0]).toEqual(['owner', {
      deniedPermissions: ['FILE_READ', 'EXPORT_DATA'], roles: ['OWNER'], status: 'ACTIVE', lockVersion: 4,
    }])
  })
})

describe('成员权限边界', () => {
  it('保护最后一名管理员，撤销管理能力和停用均不能提交', async () => {
    const wrapper = mount(MembersPanel, { props: { members: [owner], denied: false, busy: false, initialMember: owner } })
    const deny = wrapper.get('input[value=WORKSPACE_MANAGE_MEMBERS]')
    await deny.setValue(true)
    await wrapper.get('form').trigger('submit')
    expect(wrapper.emitted('updateMember')).toBeUndefined()
    expect(wrapper.get('button[type=submit]').attributes('disabled')).toBeDefined()
    await deny.setValue(false)
    await wrapper.get('select').setValue('DISABLED')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.emitted('updateMember')).toBeUndefined()
    expect(wrapper.text()).toContain('请先为其他成员分配管理权限')
  })

  it('筛选未分组使用者并确认停用，重新修改配置后原确认失效', async () => {
    const consumer: Member = { ...owner, username: 'alice', displayName: '用户甲', userId: 'u2', roleCode: 'CONSUMER', roles: ['CONSUMER'], permissions: ['CLAIM_USE'] }
    const wrapper = mount(MembersPanel, { props: { members: [owner, consumer], denied: false, busy: false } })
    await wrapper.get('[aria-label="筛选成员"]').setValue('unassigned')
    expect(wrapper.findAll('tbody tr')).toHaveLength(1)
    await wrapper.get('[aria-label="搜索成员"]').setValue('ALICE')
    await wrapper.get('tbody button').trigger('click')
    await wrapper.get('.state select').setValue('DISABLED')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.emitted('updateMember')).toBeUndefined()
    await wrapper.get('.warning input').setValue(true)
    await wrapper.get('input[value=EXPORT_DATA]').setValue(true)
    expect(wrapper.get('button[type=submit]').attributes('disabled')).toBeDefined()
    await wrapper.get('.warning input').setValue(true)
    await wrapper.get('form').trigger('submit')
    expect(wrapper.emitted('updateMember')).toEqual([['u2', { lockVersion: 4, roles: ['CONSUMER'], status: 'DISABLED', deniedPermissions: ['EXPORT_DATA'] }]])
  })

  it('权限被拒绝后不展示任何成员和授权表单', async () => {
    const wrapper = mount(MembersPanel, { props: { members: [owner], initialMember: owner, denied: false, busy: false } })
    await wrapper.setProps({ denied: true })
    expect(wrapper.text()).not.toContain('Owner')
    expect(wrapper.find('form').exists()).toBe(false)
  })
})
