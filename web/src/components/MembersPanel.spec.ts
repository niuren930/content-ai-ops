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
    const form = wrapper.findAll('form')[1]!
    await form.get('input[value="OPERATOR"]').setValue(true)
    await form.trigger('submit')
    expect(wrapper.emitted('updateMember')?.[0]).toEqual(['owner', {
      deniedPermissions: [], roles: ['OWNER', 'OPERATOR'], status: 'ACTIVE', lockVersion: 4,
    }])
    expect(form.text()).toContain('最后一名有效管理员')
  })

  it('saves explicit audience groups separately with the membership lock version', async () => {
    const wrapper = mount(MembersPanel, { props: { members: [owner], denied: false, busy: false } })
    await wrapper.get('tbody button').trigger('click')
    const form = wrapper.findAll('form')[1]!
    const audienceInput = form.find('input[placeholder*="consultants-east"]')
    await audienceInput.setValue('consultants-east, internal-review')
    const saveAudiences = form.findAll('button').find((button) => button.text() === '仅保存受众组')!
    await saveAudiences.trigger('click')
    expect(wrapper.emitted('updateMemberAudiences')?.[0]).toEqual(['owner', {
      audienceGroups: ['consultants-east', 'internal-review'], lockVersion: 4,
    }])
  })
  it('submits explicit denials together with the original lock version', async () => {
    const wrapper = mount(MembersPanel, { props: { members: [owner], denied: false, busy: false } })
    await wrapper.get('tbody button').trigger('click')
    const form = wrapper.findAll('form')[1]!
    await form.get('input[placeholder*="FILE_READ"]').setValue('FILE_READ, EXPORT_DATA')
    await form.trigger('submit')
    expect(wrapper.emitted('updateMember')?.[0]).toEqual(['owner', {
      deniedPermissions: ['FILE_READ', 'EXPORT_DATA'], roles: ['OWNER'], status: 'ACTIVE', lockVersion: 4,
    }])
  })
})
