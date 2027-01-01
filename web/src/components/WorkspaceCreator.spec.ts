import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { WorkspaceTemplate } from '../types/api'
import WorkspaceCreator from './WorkspaceCreator.vue'
import OverviewPanel from './OverviewPanel.vue'

/** 目录可增加服务端场景，无需前端硬编码行业。 */
const template: WorkspaceTemplate = {
  code: 'COURSE', name: '教学团队', summary: '准备教学内容', features: ['PLANNING', 'WORK_ORDERS'],
  roles: [
    { name: '教研主管', scope: 'WORKSPACE', description: '指导选题', preset: 'OPERATOR' },
    { name: '课程设计师', scope: 'RELATED', description: '制作课件', preset: 'PRODUCER' },
  ],
  samples: ['[示例] 课程讲义'], audiences: ['校区'],
}

/** 各用例使用不同本机账号。 */
function creator(userId: string) {
  return mount(WorkspaceCreator, { props: { templates: [template], busy: false, userId } })
}

describe('空间初始化', () => {
  it('复制场景后显式选择身份与示例，只提交选中的原型', async () => {
    const wrapper = creator('choices')
    await wrapper.get('.scenes button:nth-child(2)').trigger('click')
    expect(wrapper.get('.preview').text()).toContain('校区')
    await wrapper.get('.title input').setValue('  教学  ')
    const [creatorRole, sample] = wrapper.findAll('.consent input')
    expect(sample.attributes('disabled')).toBeDefined()
    await creatorRole.setValue(true)
    expect((sample.element as HTMLInputElement).checked).toBe(false)
    await sample.setValue(true)
    await wrapper.get('.role input').setValue(false)
    await wrapper.get('.primary').trigger('click')
    expect(wrapper.emitted('create')).toEqual([['教学', {
      mode: 'TEAM', templateCode: 'COURSE', templateRoles: ['PRODUCER'],
      enabledFeatures: ['PLANNING', 'WORK_ORDERS'], timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, joinAsProducer: true, includeSamples: true,
    }]])
    await creatorRole.setValue(false)
    expect((sample.element as HTMLInputElement).checked).toBe(false)
    await wrapper.get('.scenes button').trigger('click')
    await wrapper.get('.primary').trigger('click')
    expect(wrapper.emitted('create')?.[1]).toEqual(['教学', { mode: 'TEAM', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, joinAsProducer: false }])
  })

  it('自定义从基础内容库开始，开启分发自动补齐计划依赖', async () => {
    const wrapper = creator('blank')
    await wrapper.get('.scenes button:last-child').trigger('click')
    await wrapper.get('.title input').setValue('门店')
    const [planning, , delivery] = wrapper.findAll('.choices input')
    expect((planning.element as HTMLInputElement).checked).toBe(false)
    await delivery.setValue(true)
    expect(planning.attributes('disabled')).toBeDefined()
    expect((planning.element as HTMLInputElement).checked).toBe(true)
    await wrapper.get('.primary').trigger('click')
    expect(wrapper.emitted('create')?.[0]).toEqual(['门店', { mode: 'SIMPLE', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, joinAsProducer: false, enabledFeatures: ['PLANNING', 'DISTRIBUTION'] }])
  })

  it('本机组合按用户隔离，副本不带成员身份、示例授权或名称，可删除', async () => {
    const wrapper = creator('copy')
    await wrapper.get('.scenes button:nth-child(2)').trigger('click')
    await wrapper.get('.title input').setValue('不应复制的名称')
    await wrapper.get('.consent input').setValue(true)
    await wrapper.findAll('.consent input')[1].setValue(true)
    await wrapper.get('.role input').setValue(false)
    await wrapper.get('.copy-form input').setValue('仅制作')
    await wrapper.get('.copy-form button').trigger('click')
    wrapper.unmount()
    expect(creator('other').find('.copies').exists()).toBe(false)
    const copy = creator('copy')
    await copy.get('.copies button').trigger('click')
    expect((copy.get('.title input').element as HTMLInputElement).value).toBe('')
    expect(copy.findAll('.consent input').every(row => !(row.element as HTMLInputElement).checked)).toBe(true)
    expect(copy.findAll('.role input').map(row => (row.element as HTMLInputElement).checked)).toEqual([false, true])
    await copy.get('[aria-label="删除本机模板 仅制作"]').trigger('click')
    expect(creator('copy').find('.copies').exists()).toBe(false)
  })

  it('按任务推荐协作模块，套用前只在本机预览，不能从文件导入授权', async () => {
    const wrapper = creator('import')
    await wrapper.get('.scenes button:last-child').trigger('click')
    await wrapper.get('.title input').setValue('编辑部')
    await wrapper.findAll('button').find(button => button.text() === '定向发放和跟进')!.trigger('click')
    expect(wrapper.findAll('.choices input').map(item => (item.element as HTMLInputElement).checked)).toEqual([true, false, true, true, false])
    await wrapper.get('.consent input').setValue(true)
    const input = wrapper.get('input[aria-label="选择团队模板文件"]')
    const recipe = { format: 'content-ai-ops.workspace.v1', label: '异地套用', code: 'COURSE', mode: 'TEAM', enabled: ['PLANNING'], roles: ['PRODUCER'] }
    /** 模拟本地文件选择，不经过上传接口。 */
    async function load(value: object) {
      Object.defineProperty(input.element, 'files', { value: [new File([JSON.stringify(value)], 'recipe.json')], configurable: true })
      await input.trigger('change')
      await flushPromises()
    }
    for (const invalid of [{ joinAsProducer: true }, { roles: ['OWNER'] }, { enabled: ['DISTRIBUTION'] }, { format: 'v999' }]) {
      await load({ ...recipe, ...invalid })
      expect(wrapper.find('.import-recipe .preview').exists()).toBe(false)
      expect(wrapper.get('[role=status]').text()).toMatch(/不受支持|请核对/)
    }
    await load(recipe)
    expect(wrapper.get('.import-recipe .preview').text()).toContain('课程设计师')
    expect(wrapper.get<HTMLInputElement>('.consent input').element.checked).toBe(true)
    await wrapper.get('.import-recipe button.secondary').trigger('click')
    expect(wrapper.get<HTMLInputElement>('.consent input').element.checked).toBe(false)
    expect(wrapper.emitted('create')).toBeUndefined()
    await wrapper.get('.primary').trigger('click')
    expect(wrapper.emitted('create')![0]).toEqual(['编辑部', expect.objectContaining({ templateRoles: ['PRODUCER'], enabledFeatures: ['PLANNING'], joinAsProducer: false, includeSamples: false })])
    wrapper.unmount()
  })

  it('忽略不存在的模板与异常缓存', () => {
    localStorage.setItem('workspace-recipes.v1.expired', JSON.stringify([{ label: '失效', code: 'REMOVED', mode: 'SIMPLE', enabled: [], roles: [] }, null]))
    expect(creator('expired').find('.copies').exists()).toBe(false)
    localStorage.setItem('workspace-recipes.v1.corrupt', 'invalid')
    expect(creator('corrupt').text()).toContain('仍可直接创建')
  })

  it('目录首次失败后仍可使用通用模式，支持重试恢复', async () => {
    const listWorkspaceTemplates = vi.fn().mockRejectedValueOnce(new Error('offline')).mockResolvedValue([template])
    const wrapper = mount(OverviewPanel, { props: { api: { listWorkspaceTemplates } as unknown as PlatformApi,
      workspaceId: '', timezone: 'UTC', busy: false, permissions: [], assets: [] } })
    expect(listWorkspaceTemplates).not.toHaveBeenCalled()
    const panel = wrapper.get('.space-create')
    await panel.trigger('toggle')
    await panel.get('summary').trigger('click')
    await panel.trigger('toggle')
    await flushPromises()
    expect(wrapper.text()).toContain('行业模板暂不可用')
    expect(wrapper.get('.mode-picker').text()).toContain('团队协作')
    await wrapper.get('.space-create [role=status] button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.scenes').text()).toContain('教学团队')
  })

  it('按实时权限推荐下一步，关闭仅作用于当前用户的当前空间', async () => {
    const api = { listWorkspaceTemplates: vi.fn().mockResolvedValue([template]) } as unknown as PlatformApi
    const wrapper = mount(OverviewPanel, { props: { api, workspaceId: 'a', userId: 'u', templateCode: template.code,
      timezone: 'UTC', busy: false, permissions: ['CLAIM_READ', 'CLAIM_USE'], assets: [] } })
    await flushPromises()
    expect(wrapper.get('.guide').text()).toContain('查看可领取内容')
    expect(wrapper.get('.guide').text()).not.toContain('分配团队角色')
    await wrapper.get('.guide .secondary').trigger('click')
    expect(wrapper.emitted('setPage')).toEqual([['distribution']])
    await wrapper.setProps({ permissions: ['WORKSPACE_MANAGE_MEMBERS'] })
    expect(wrapper.get('.guide').text()).toContain('分配团队角色')
    await wrapper.get('[aria-label="关闭场景引导"]').trigger('click')
    expect(wrapper.find('.guide').exists()).toBe(false)
    await wrapper.setProps({ workspaceId: 'b' })
    expect(wrapper.find('.guide').exists()).toBe(true)
    await wrapper.setProps({ workspaceId: 'a' })
    expect(wrapper.find('.guide').exists()).toBe(false)
  })
})
