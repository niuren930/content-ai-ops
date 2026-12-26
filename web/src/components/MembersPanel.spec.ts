import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { Member } from '../types/api'
import MembersPanel from './MembersPanel.vue'

const owner: Member = { workspaceId: 'a', userId: 'owner', username: 'owner', displayName: 'Owner',
  roleCode: 'OWNER', roles: ['OWNER'], permissions: ['WORKSPACE_MANAGE_MEMBERS'], status: 'ACTIVE', lockVersion: 4 }

describe('MembersPanel', () => {
  it('preserves owner identity and submits an explicit role combination with the read concurrency version', async () => {
    const wrapper = mount(MembersPanel, { props: { members: [owner], denied: false, busy: false } })
    await wrapper.get('tbody button').trigger('click')
    const form = wrapper.findAll('form')[1]!
    await form.get('input[value="OPERATOR"]').setValue(true)
    await form.trigger('submit')
    expect(wrapper.emitted('updateMember')?.[0]).toEqual(['owner', {
      roles: ['OWNER', 'OPERATOR'], status: 'ACTIVE', lockVersion: 4,
    }])
    expect(form.text()).toContain('最后一名有效管理员')
  })
})
