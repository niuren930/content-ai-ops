import { flushPromises, mount } from '@vue/test-utils'
import { ref } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import { audienceNamesKey } from '../constants/memberRoles'
import type { Member } from '../types/api'
import AudienceGroups from './AudienceGroups.vue'
import AudiencePicker from './AudiencePicker.vue'
import MembersPanel from './MembersPanel.vue'
import PlanAudience from './PlanAudience.vue'

/** 模拟不同分配和版本，默认具备查看与领取权限。 */
function member(id: number, groups: string[] = []): Member {
  return {
    workspaceId: 'studio', userId: String(id), username: 'store' + id, displayName: '成员' + id,
    roles: ['CONSUMER'], roleCode: 'CONSUMER', status: 'ACTIVE', permissions: ['CLAIM_READ', 'CLAIM_USE'],
    audienceGroups: groups, lockVersion: id + 10,
  }
}

/** 每个场景独立保存写入参数，模拟父组件刷新名单。 */
function setup(members: Member[]) {
  const changeAudienceMembers = vi.fn().mockResolvedValue(undefined)
  const api = { changeAudienceMembers } as unknown as PlatformApi
  const wrapper = mount(AudienceGroups, { props: { workspaceId: 'studio', members, pending: false, api } })
  /** 按用户可见按钮文字执行操作。 */
  async function click(label: string) {
    const button = wrapper.findAll('button').find(item => item.text() === label)
    expect(button, label).toBeDefined()
    await button!.trigger('click')
  }
  return { wrapper, changeAudienceMembers, click }
}

describe('受众组批量管理', () => {
  it('空目录支持新建，校验组名并在提交前核对名单和缺失的权限', async () => {
    const { wrapper, click, changeAudienceMembers } = setup([{ ...member(1), permissions: ['CLAIM_READ'] }])
    await click('创建第一个受众组')
    const name = wrapper.get('input[placeholder="例如 华东门店"]')
    await name.setValue('东,南')
    await wrapper.get('.person input').setValue(true)
    expect(wrapper.get('[role=alert]').text()).toContain('英文逗号')
    expect(wrapper.get('.selection .primary').attributes('disabled')).toBeDefined()
    await name.setValue('  华东  ')
    await click('核对并加入')
    expect(changeAudienceMembers).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('1 人缺少查看或领取权限')
    await click('确认加入')
    await flushPromises()
    expect(changeAudienceMembers).toHaveBeenCalledWith('studio', {
      audience: '华东', action: 'ADD', members: [{ userId: '1', lockVersion: 11 }],
    })
    expect(wrapper.emitted('changed')).toEqual([[['1']]])
    expect(wrapper.emitted('busy')).toEqual([[true], [false]])
  })

  it('选择本页忽略已停用成员，跨搜索和分页保留已选版本，返回核对不写入', async () => {
    const list = Array.from({ length: 11 }, (_, i) => member(i + 1))
    list[0]!.status = 'DISABLED'
    const { wrapper, click, changeAudienceMembers } = setup([member(0, ['华东']), ...list])
    await click('添加成员')
    expect(wrapper.get('.person input').attributes('disabled')).toBeDefined()
    await wrapper.get('.selection input').setValue(true)
    expect(wrapper.text()).toContain('已选 9 / 100')
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await wrapper.get('.person input').setValue(true)
    await wrapper.get('[aria-label="搜索组成员"]').setValue('store2')
    expect(wrapper.findAll('.person')).toHaveLength(1)
    await click('核对并加入')
    expect(wrapper.findAll('li')).toHaveLength(10)
    await click('返回修改')
    expect(changeAudienceMembers).not.toHaveBeenCalled()
    await click('核对并加入')
    await click('确认加入')
    expect(changeAudienceMembers).toHaveBeenCalledWith('studio', {
      audience: '华东', action: 'ADD',
      members: list.slice(1).map(({ userId, lockVersion }) => ({ userId, lockVersion })),
    })
  })

  it('禁止超额和重复建组，切换目标会清除跨组选择', async () => {
    const full = member(1, Array.from({ length: 100 }, (_, index) => '原组' + index))
    const { wrapper, click } = setup([member(0, ['A']), full, member(2, ['B'])])
    await click('新建组')
    const input = wrapper.get('input[placeholder="例如 华东门店"]')
    await input.setValue('A')
    expect(wrapper.text()).toContain('此组已存在')
    await input.setValue('a')
    expect(wrapper.find('[role=alert]').exists()).toBe(false)
    expect(wrapper.findAll('.person input')[1]?.attributes('disabled')).toBeDefined()
    await wrapper.get('.person input').setValue(true)
    await wrapper.get('.group').trigger('click')
    expect(wrapper.text()).toContain('已选 0 / 100')
  })

  it('移出只指定目标组，版本冲突保留核对内容，刷新后不自动重放', async () => {
    const { wrapper, click, changeAudienceMembers } = setup([member(2, ['A', 'B'])])
    changeAudienceMembers.mockRejectedValueOnce(new Error('成员版本冲突'))
    await wrapper.get('.person input').setValue(true)
    await click('核对并移出')
    expect(wrapper.text()).toContain('领取与使用资格')
    await click('确认移出')
    await flushPromises()
    expect(changeAudienceMembers).toHaveBeenCalledWith('studio', {
      audience: 'A', action: 'REMOVE', members: [{ userId: '2', lockVersion: 12 }],
    })
    expect(wrapper.get('[role=alert]').text()).toContain('成员版本冲突')
    expect(wrapper.get('li').text()).toContain('成员2')
    expect(wrapper.emitted('changed')).toBeUndefined()
    await click('刷新名单')
    expect(wrapper.emitted('refresh')).toHaveLength(1)
    await wrapper.setProps({ pending: true, members: [] })
    await wrapper.setProps({ pending: false, members: [{ ...member(2, ['B']), lockVersion: 13 }] })
    expect(wrapper.find('li').exists()).toBe(false)
    expect(wrapper.text()).toContain('请重新选择')
    expect(changeAudienceMembers).toHaveBeenCalledTimes(1)
  })

  it('管理页按需打开受众组，调整本人分组后刷新当前身份', async () => {
    const api = {
      roleCatalog: vi.fn().mockResolvedValue({ customRoles: [], builtIns: {}, relatedPermissions: [] }),
      changeAudienceMembers: vi.fn().mockResolvedValue(undefined),
    } as unknown as PlatformApi
    const wrapper = mount(MembersPanel, { props: {
      workspaceId: 'studio', userId: '1', api, members: [member(1, ['华东'])], denied: false, busy: false,
    } })
    expect(wrapper.find('.audiences').exists()).toBe(false)
    await wrapper.findAll('button').find(button => button.text() === '受众组')!.trigger('click')
    await vi.waitFor(() => expect(wrapper.find('.person').exists()).toBe(true))
    await wrapper.get('.person input').setValue(true)
    await wrapper.get('.selection .remove').trigger('click')
    await wrapper.get('.actions .primary').trigger('click')
    await flushPromises()
    expect(wrapper.emitted('refreshSelf')).toHaveLength(1)
    expect(wrapper.emitted('refresh')).toBeUndefined()
  })

  it('没有完整名单时不展示可提交操作，读取失败可刷新', async () => {
    const { wrapper, click } = setup([member(1, ['A'])])
    await wrapper.setProps({ failure: '成员读取失败' })
    expect(wrapper.get('[role=alert]').text()).toContain('成员读取失败')
    expect(wrapper.find('.person').exists()).toBe(false)
    await click('刷新名单')
    expect(wrapper.emitted('refresh')).toHaveLength(1)
  })
})

describe('受众组复用', () => {
  afterEach(() => { vi.useRealTimers() })
  it('增量选择、去重和移除保留其他手填组名', async () => {
    const wrapper = mount(AudiencePicker, {
      props: { modelValue: '自填, North, 自填' },
      global: { provide: { [audienceNamesKey]: ref(['North', 'north']) } },
    })
    expect(wrapper.findAll('option').map(item => item.text())).toEqual(['添加已有受众组', 'north'])
    await wrapper.get('select').setValue('north')
    expect(wrapper.emitted('update:modelValue')?.[0]).toEqual(['自填, North, north'])
    await wrapper.get('[aria-label="移除受众组 North"]').trigger('click')
    expect(wrapper.emitted('update:modelValue')?.[1]).toEqual(['自填, north'])
    await wrapper.get('[aria-label="移除受众组 north"]').trigger('click')
    expect(wrapper.emitted('update:modelValue')?.[2]).toEqual(['自填'])
  })

  it('计划按需检索名称，迟到的旧空间建议不能覆盖已切换的空间', async () => {
    vi.useFakeTimers()
    let finish!: (names: string[]) => void
    const audienceNames = vi.fn().mockReturnValueOnce(new Promise<string[]>(resolve => { finish = resolve }))
      .mockResolvedValueOnce(['东区']).mockRejectedValueOnce(new Error('断网'))
    const api = { audienceNames } as unknown as PlatformApi
    const wrapper = mount(PlanAudience, { props: { api, workspaceId: 'old', modelValue: '' } })
    expect(audienceNames).not.toHaveBeenCalled()
    await wrapper.get('input').trigger('focus')
    await vi.advanceTimersByTimeAsync(1)
    await wrapper.setProps({ workspaceId: 'new', modelValue: '东' })
    await vi.advanceTimersByTimeAsync(280)
    finish(['旧空间'])
    await flushPromises()
    expect(audienceNames.mock.calls).toEqual([['old', ''], ['new', '东']])
    expect(wrapper.get('option').attributes('value')).toBe('东区')
    await wrapper.setProps({ modelValue: '自填' })
    await vi.advanceTimersByTimeAsync(280)
    expect(wrapper.find('option').exists()).toBe(false)
    expect(wrapper.get('[role=status]').text()).toContain('手动填写')
    expect(wrapper.get<HTMLInputElement>('input').element.value).toBe('自填')
    wrapper.unmount()
  })
})
