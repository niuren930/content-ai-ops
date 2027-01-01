import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Member, WorkspaceUnit } from '../types/api'
import WorkspaceUnits from './WorkspaceUnits.vue'

/** 演示未分配、已调动、已停用和其他空间的成员。 */
function member(id: string, unitId?: string, status: Member['status'] = 'ACTIVE', workspaceId = 'ws'): Member {
  return { userId: id, username: id, displayName: '同事' + id, workspaceId, unitId, lockVersion: 9, status,
    roleCode: 'CONSUMER', roles: ['CONSUMER'], permissions: ['CLAIM_USE'], audienceGroups: ['直营店'] }
}
/** 单位设置和成员设置分别持有版本。 */
const unit: WorkspaceUnit = { id: 'east', workspaceId: 'ws', name: '东街店', enabled: true, lockVersion: 4 }
/** 跨页目录和成员操作使用相同工作空间。 */
async function open() {
  const members = [member('A', 'east', 'DISABLED'), member('B', 'west'), member('C', undefined, 'DISABLED'),
    member('D', undefined, 'ACTIVE', 'other'), ...Array.from({ length: 11 }, (_, i) => member('U' + i))]
  const api = {
    units: vi.fn().mockResolvedValueOnce({ items: [unit], hasMore: true })
      .mockResolvedValue({ items: [{ ...unit, name: '西街店', id: 'west' }], hasMore: false }),
    saveUnit: vi.fn(), changeUnitMembers: vi.fn(),
  }
  const wrapper = mount(WorkspaceUnits, { props: { api: api as unknown as PlatformApi, workspaceId: 'ws', members, pending: false } })
  await flushPromises()
  /** 通过按钮可见名称触发，核对页与选择页的操作明确区分。 */
  const click = (title: string) => wrapper.findAll('button').find(button => button.text() === title)!.trigger('click')
  return { wrapper, members, api, click }
}

describe('组织单位成员管理', () => {
  it('仅选择未分配的有效成员，跨页保留版本并核对后提交', async () => {
    const { wrapper, api, click } = await open()
    expect(api.units.mock.calls).toEqual([['ws', 0, 100], ['ws', 1, 100]])
    await click('分配成员')
    expect(wrapper.text()).toContain('未分配的有效成员 · 11 人')
    expect(wrapper.text()).not.toMatch(/同事[A-D]/)
    await wrapper.get('input[type=checkbox]').setValue(true)
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await wrapper.get('input[type=checkbox]').setValue(true)
    await click('核对加入名单（2）')
    expect(wrapper.text()).toContain('同事U0')
    expect(wrapper.text()).toContain('同事U10')
    expect(api.changeUnitMembers).not.toHaveBeenCalled()
    await click('确认加入')
    await flushPromises()
    expect(api.changeUnitMembers).toHaveBeenCalledExactlyOnceWith('ws', unit, true, [member('U0'), member('U10')])
    expect(wrapper.emitted('changed')).toEqual([[['U0', 'U10']]])
    wrapper.unmount()
  })
  it('停用账号仍能移出，有成员不能停用单位，冲突时不自动重放', async () => {
    const { wrapper, api, click, members } = await open()
    await click('编辑单位')
    expect(wrapper.get('input[type=checkbox]').attributes('disabled')).toBeDefined()
    await click('取消')
    await wrapper.get('input[type=checkbox]').setValue(true)
    await click('核对移出名单（1）')
    api.changeUnitMembers.mockRejectedValueOnce(new Error('成员已修改'))
    await click('确认移出')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('成员已修改')
    expect(api.changeUnitMembers).toHaveBeenCalledExactlyOnceWith('ws', unit, false, [members[0]])
    expect(wrapper.emitted('changed')).toBeUndefined()
    await wrapper.setProps({ members: members.slice(1) })
    expect(wrapper.text()).not.toContain('确认移出')
    expect(wrapper.text()).toContain('成员名单已更新')
    wrapper.unmount()
  })
  it('改名时保留原始单位版本，重名错误保留输入，取消后不污染目录', async () => {
    const { wrapper, api, click } = await open()
    await click('编辑单位')
    await wrapper.get('form input').setValue(' 西街店 ')
    api.saveUnit.mockRejectedValueOnce(new Error('单位重名'))
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.saveUnit).toHaveBeenCalledExactlyOnceWith('ws', '西街店', unit)
    expect(wrapper.text()).toContain('单位重名')
    expect((wrapper.get('form input').element as HTMLInputElement).value).toBe(' 西街店 ')
    await click('取消')
    expect(wrapper.get('option').text()).toContain('东街店')
    wrapper.unmount()
  })
})
