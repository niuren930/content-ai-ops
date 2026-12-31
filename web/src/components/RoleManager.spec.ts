import { mount, flushPromises } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { CustomRole, Member, RoleCatalog } from '../types/api'
import { catalogKey } from '../composables/useRoleOptions'
import MemberRoles from './MemberRoles.vue'
import MembersPanel from './MembersPanel.vue'
import RoleManager from './RoleManager.vue'

/** 模拟从当前空间读取的目录，内置模板也由服务端下发。 */
const role: CustomRole = {
  id: 'clip', code: 'R_clip', name: '剪辑师', description: '制作短片', enabled: true,
  scope: 'RELATED', permissions: ['ASSET_READ', 'FILE_WRITE'], lockVersion: 4,
}
const catalog: RoleCatalog = {
  customRoles: [role], relatedPermissions: ['ASSET_READ', 'FILE_WRITE'],
  builtIns: { VIEWER: ['ASSET_READ', 'PLAN_READ'], ADMIN: ['WORKSPACE_MANAGE_MEMBERS'] },
}
const member: Member = {
  workspaceId: 'team', userId: 'editor', username: 'editor', displayName: '编辑',
  roleCode: role.code, roles: [role.code], permissions: role.permissions, audienceGroups: [], status: 'ACTIVE', lockVersion: 1,
}

/** 独立的写入接口便于检查失败重试、关联确认与提交版本。 */
function setup(members: Member[] = []) {
  const saveRole = vi.fn().mockResolvedValue(role)
  const deleteRole = vi.fn().mockResolvedValue(undefined)
  const api = { saveRole, deleteRole } as unknown as PlatformApi
  const wrapper = mount(RoleManager, { props: { workspaceId: 'team', catalog, api, members, pending: false } })
  return { wrapper, saveRole, deleteRole }
}

describe('工作空间角色管理', () => {
  it('默认只允许本人及受派权限，成员管理不可选，保存前去除首尾空格', async () => {
    const { wrapper, saveRole } = setup()
    expect(wrapper.find('option[value="ADMIN"]').exists()).toBe(false)
    await wrapper.get('.tools button').trigger('click')
    expect(wrapper.find('input[value="WORKSPACE_MANAGE_MEMBERS"]').exists()).toBe(false)
    expect(wrapper.get('input[value="PLAN_READ"]').attributes('disabled')).toBeDefined()
    await wrapper.get('.fields input').setValue('  新剪辑师  ')
    await wrapper.get('form').trigger('submit')
    expect(saveRole).not.toHaveBeenCalled()
    await wrapper.get('input[value="ASSET_READ"]').setValue(true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(saveRole).toHaveBeenCalledWith('team', {
      name: '新剪辑师', description: '', permissions: ['ASSET_READ'], scope: 'RELATED', enabled: true,
    }, undefined)
    expect(wrapper.emitted('changed')).toEqual([[role.code]])
  })

  it('收窄内置模板范围时保留冲突项，必须由用户解除后才能保存', async () => {
    const { wrapper, saveRole } = setup()
    await wrapper.get('select').setValue('VIEWER')
    await wrapper.get('.tools button').trigger('click')
    await wrapper.get('input[value="RELATED"]').setValue()
    expect(wrapper.get('[role="alert"]').text()).toContain('查看计划')
    await wrapper.get('form').trigger('submit')
    expect(saveRole).not.toHaveBeenCalled()
    await wrapper.get('input[value="PLAN_READ"]').setValue(false)
    await wrapper.get('form').trigger('submit')
    expect(saveRole).toHaveBeenCalledWith('team', expect.objectContaining({ permissions: ['ASSET_READ'] }), undefined)
  })

  it('复制角色创建独立草稿，不带原角色标识和版本', async () => {
    const { wrapper, saveRole } = setup()
    await wrapper.get('article .actions button:nth-child(3)').trigger('click')
    await wrapper.get('input[value="FILE_WRITE"]').setValue(false)
    await wrapper.get('form').trigger('submit')
    expect(saveRole).toHaveBeenCalledWith('team', expect.objectContaining({
      name: '剪辑师 副本', permissions: ['ASSET_READ'], lockVersion: undefined,
    }), undefined)
    expect(role.permissions).toEqual(['ASSET_READ', 'FILE_WRITE'])
  })

  it('停用前须确认影响，保存冲突后不丢失输入，重新编辑后须再次确认', async () => {
    const { wrapper, saveRole } = setup([member])
    saveRole.mockRejectedValueOnce(new Error('版本冲突'))
    expect(wrapper.find('.danger').exists()).toBe(false)
    await wrapper.get('article .actions button').trigger('click')
    expect(wrapper.emitted('members')).toEqual([[role.code]])
    await wrapper.get('article .secondary').trigger('click')
    await wrapper.get('fieldset > label input').setValue(false)
    await wrapper.get('form').trigger('submit')
    expect(saveRole).not.toHaveBeenCalled()
    await wrapper.get('form > label input').setValue(true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(saveRole).toHaveBeenCalledWith('team', expect.objectContaining({ enabled: false, lockVersion: 4 }), 'clip')
    expect(wrapper.get('[role="alert"]').text()).toBeTruthy()
    expect(wrapper.get<HTMLInputElement>('fieldset > label input').element.checked).toBe(false)
    await wrapper.get('.fields input').setValue('新剪辑师')
    expect(wrapper.get('button[type="submit"]').attributes('disabled')).toBeDefined()
    expect(wrapper.emitted('changed')).toBeUndefined()
  })

  it('删除没有关联成员的角色也需要二次确认', async () => {
    const { wrapper, deleteRole } = setup()
    await wrapper.get('article .danger').trigger('click')
    expect(deleteRole).not.toHaveBeenCalled()
    await wrapper.get('.confirm .danger').trigger('click')
    await flushPromises()
    expect(deleteRole).toHaveBeenCalledWith('team', role)
    expect(wrapper.emitted('changed')).toEqual([[role.code]])
  })

  it('选择时显示操作范围，排除禁止项，禁止新增停用角色或超过数量上限', async () => {
    const paused: CustomRole = { ...role, code: 'R_paused', id: 'paused', enabled: false }
    const wrapper = mount(MemberRoles, {
      props: { modelValue: [role.code], denied: ['FILE_WRITE'], limit: 1 },
      global: { provide: { [catalogKey]: ref({ ...catalog, customRoles: [role, paused] }) } },
    })
    expect(wrapper.get('.grant-preview').text()).toContain('剪辑师 · 本人及受派')
    expect(wrapper.get('.grant-preview').text()).toContain('读取资产')
    expect(wrapper.get('.grant-preview').text()).not.toContain('上传文件')
    expect(wrapper.get('input[value="VIEWER"]').attributes('disabled')).toBeDefined()
    await wrapper.setProps({ modelValue: [] })
    expect(wrapper.get('input[value="VIEWER"]').attributes('disabled')).toBeUndefined()
    expect(wrapper.get('input[value="R_paused"]').attributes('disabled')).toBeDefined()
    await wrapper.setProps({ modelValue: ['R_paused'] })
    expect(wrapper.get('input[value="R_paused"]').attributes('disabled')).toBeUndefined()
    expect(wrapper.get('.grant-preview').text()).toContain('无可用权限')
  })

  it('没有权限不读取目录，旧空间迟到的结果不覆盖当前目录', async () => {
    let finish!: (value: RoleCatalog) => void
    const roleCatalog = vi.fn().mockReturnValueOnce(new Promise<RoleCatalog>(resolve => { finish = resolve }))
      .mockResolvedValue({ ...catalog, customRoles: [] })
    const api = { roleCatalog } as unknown as PlatformApi
    const wrapper = mount(MembersPanel, { props: { denied: true, busy: false, members: [], api, workspaceId: 'old' } })
    expect(roleCatalog).not.toHaveBeenCalled()
    await wrapper.setProps({ denied: false })
    await wrapper.setProps({ workspaceId: 'team' })
    await flushPromises()
    finish(catalog)
    await flushPromises()
    expect(roleCatalog.mock.calls).toEqual([['old'], ['team']])
    await wrapper.get('nav button:nth-child(2)').trigger('click')
    await vi.waitFor(() => expect(wrapper.find('.roles').exists()).toBe(true))
    expect(wrapper.get('.roles').text()).not.toContain('制作短片')
  })
})
