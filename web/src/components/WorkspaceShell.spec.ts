import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import UploadsPanel from './UploadsPanel.vue'
import type { Asset, Member, WorkspacePermission } from '../types/api'
import WorkspaceShell from './WorkspaceShell.vue'

const asset: Asset = { id: 'asset-a', workspaceId: 'a', title: 'A asset', status: 'DRAFT', createdAt: '2026-01-01T00:00:00Z' }
const props = {
  user: null, workspaces: [], selectedWorkspaceId: 'a', selectedWorkspace: null,
  page: 'assets' as const, assets: [asset], selectedAssetId: asset.id, assetFiles: [], assetFilesHasMore: false,
  members: [], auditEvents: [], membersDenied: false, auditDenied: false, errorMessage: '',
  busy: false, fileBusy: false, memberBusy: false, workspaceLoading: false,
  permissions: ['ASSET_READ', 'ASSET_WRITE', 'FILE_READ', 'FILE_WRITE'] as WorkspacePermission[],
}

describe('WorkspaceShell context', () => {
  it('成员身份确认后才加载目录，忽略前一空间迟到的错误并在刷新后重读', async () => {
    const user = { id: 'owner', username: 'owner', displayName: '负责人', status: 'ACTIVE' as const }
    const member = { userId: user.id, workspaceId: 'a', status: 'ACTIVE', roles: [], permissions: [] } as unknown as Member
    let rejectFirst!: (reason: Error) => void
    const contentTypes = vi.fn().mockReturnValueOnce(new Promise((_, reject) => { rejectFirst = reject })).mockResolvedValue([])
    const wrapper = mount(WorkspaceShell, { props: { ...props, user, workspaceLoading: true, api: { contentTypes } as unknown as PlatformApi } })
    await wrapper.setProps({ currentMembership: { ...member, userId: 'other' } })
    await wrapper.setProps({ currentMembership: { ...member, status: 'DISABLED' } })
    expect(contentTypes).not.toHaveBeenCalled()
    await wrapper.setProps({ currentMembership: member })
    await wrapper.setProps({ selectedWorkspaceId: 'b' })
    expect(contentTypes).toHaveBeenCalledExactlyOnceWith('a')
    await wrapper.setProps({ currentMembership: { ...member, workspaceId: 'b' } })
    rejectFirst(new Error('上个空间的错误'))
    await flushPromises()
    expect(wrapper.text()).not.toContain('上个空间的错误')
    await wrapper.setProps({ currentMembership: null })
    await wrapper.setProps({ currentMembership: { ...member, workspaceId: 'b' } })
    expect(contentTypes.mock.calls).toEqual([['a'], ['b'], ['b']])
    wrapper.unmount()
  })

  it('有反馈读取权限时显示反馈与统计，只有导出权限时只显示业务导出', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, page: 'overview', permissions: ['FEEDBACK_READ', 'EXPORT_DATA'] } })
    expect(wrapper.get('nav').text()).toContain('反馈与统计')
    await wrapper.setProps({ permissions: ['EXPORT_DATA'] })
    expect(wrapper.get('nav').text()).not.toContain('反馈与统计')
    expect(wrapper.get('nav').text()).toContain('业务导出')
    wrapper.unmount()
  })

  it('按空间名搜索时保留当前选择，用户确认后才切换到第 101 个空间', async () => {
    const workspaces = Array.from({ length: 101 }, (_, i) => ({
      id: i ? String(i + 1) : 'a', name: '部门' + (i + 1), timezone: 'UTC', createdAt: asset.createdAt,
    }))
    const wrapper = mount(WorkspaceShell, { props: { ...props, page: 'overview', workspaces } })
    await wrapper.get('input[aria-label="按名称查找工作空间"]').setValue('部门101')
    expect(wrapper.findAll('.workspace-picker option').map(item => item.text())).toEqual(['请选择工作空间', '部门1', '部门101'])
    expect(wrapper.emitted('switchWorkspace')).toBeUndefined()
    await wrapper.get('.workspace-picker select').setValue('101')
    expect(wrapper.emitted('switchWorkspace')).toEqual([['101']])
    wrapper.unmount()
  })

  it('创建时明确选择模式和制作人身份，系统设置只由管理员进入', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, page: 'overview', permissions: ['ASSET_READ', 'EXPORT_DATA'] } })
    expect(wrapper.get('nav').text()).not.toContain('系统设置')
    expect(wrapper.get('nav').text()).toContain('业务导出')
    expect(wrapper.get('nav').text()).not.toContain('反馈与统计')
    expect(wrapper.get('details.space-create').attributes('open')).toBeUndefined()
    await wrapper.get('.space-create summary').trigger('click')
    await wrapper.get('input[aria-label="工作空间名称"]').setValue('  内容组  ')
    await wrapper.get('button[aria-label="团队协作"]').trigger('click')
    await wrapper.get('input[type=checkbox]').setValue(true)
    await wrapper.get('.creation-fields .primary').trigger('click')
    expect(wrapper.emitted('createWorkspace')).toEqual([['内容组', { mode: 'TEAM', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, joinAsProducer: true }]])
    wrapper.unmount()
  })

  it('简洁空间合并设置入口，独立审计权限不能进入成员和系统设置', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, page: 'overview',
      permissions: ['ASSET_READ', 'ASSET_WRITE', 'FILE_WRITE', 'WORKSPACE_MANAGE_MEMBERS', 'WORKSPACE_VIEW_AUDIT'] } })
    expect(wrapper.findAll('.sidebar nav button').map(button => button.text())).toEqual(['首页', '内容库', '上传记录', '设置'])
    await wrapper.get('.settings-link').trigger('click')
    expect(wrapper.emitted('setPage')).toEqual([['settings']])
    await wrapper.setProps({ page: 'members' })
    expect(wrapper.findAll('.settings-sections button').map(button => button.text())).toEqual(['系统设置', '成员与权限', '审计记录'])
    await wrapper.findAll('button').find(button => button.text() === '角色管理')!.trigger('click')
    expect(wrapper.get('.role-guide').text()).toContain('空间所有者')
    expect(wrapper.get('.role-guide').text()).toContain('制作人')
    expect(wrapper.findAll('.role-guide dt')).toHaveLength(8)
    await wrapper.setProps({ page: 'overview', permissions: ['WORKSPACE_VIEW_AUDIT'] })
    await wrapper.get('.settings-link').trigger('click')
    expect(wrapper.emitted('setPage')?.at(-1)).toEqual(['audit'])
    await wrapper.setProps({ page: 'audit' })
    expect(wrapper.get('.settings-sections').text()).toBe('审计记录')
    wrapper.unmount()
  })

  it('首页按标题搜索进入内容库，切换空间后不沿用原关键词', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, page: 'overview', selectedAssetId: '' } })
    await wrapper.get('.library-search input').setValue('  A asset ')
    await wrapper.get('.library-search').trigger('submit')
    expect(wrapper.emitted('setPage')).toEqual([['assets']])
    await wrapper.setProps({ page: 'assets' })
    expect(wrapper.get<HTMLInputElement>('.search-field input').element.value).toBe('A asset')
    await wrapper.setProps({ selectedWorkspaceId: 'b', assets: [] })
    expect(wrapper.get<HTMLInputElement>('.search-field input').element.value).toBe('')
    await wrapper.setProps({ page: 'overview', permissions: ['CLAIM_READ'] })
    expect(wrapper.find('.library-search').exists()).toBe(false)
    expect(wrapper.get('.sidebar nav').text()).toContain('领取中心')
    expect(wrapper.get('.sidebar nav').text()).not.toContain('设置')
    expect(wrapper.find('.more-nav').exists()).toBe(false)
    wrapper.unmount()
  })

  it('上传登记仅刷新资产选项，不卸载导入面板或触发整个空间重载', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, page: 'uploads', api: {} as PlatformApi },
      global: { stubs: { UploadsPanel: true } } })
    const panel = wrapper.getComponent(UploadsPanel)
    panel.vm.$emit('changed')
    await flushPromises()
    expect(wrapper.emitted('refreshAssets')).toHaveLength(1)
    expect(wrapper.emitted('refreshWorkspace')).toBeUndefined()
    expect(wrapper.getComponent(UploadsPanel).vm).toBe(panel.vm)
    wrapper.unmount()
  })

  it('discards an unsubmitted title and selected file when the workspace changes', async () => {
    const wrapper = mount(WorkspaceShell, { props })
    await wrapper.get('input[placeholder="内容标题"]').setValue('Draft from A')
    const input = wrapper.get('input[type="file"]')
    Object.defineProperty(input.element, 'files', { value: [new File(['a'], 'a.txt')], configurable: true })
    await input.trigger('change')
    const upload = () => wrapper.findAll('button').find((button) => button.text() === '上传文件')
    expect(upload()?.attributes('disabled')).toBeUndefined()

    await wrapper.setProps({ selectedWorkspaceId: 'b', assets: [{ ...asset, id: 'asset-b', workspaceId: 'b' }], selectedAssetId: 'asset-b' })
    expect((wrapper.get('input[placeholder="内容标题"]').element as HTMLInputElement).value).toBe('')
    expect(upload()?.attributes('disabled')).toBeDefined()
  })

  it('hides unauthorized menus and write actions for a reader', () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, permissions: ['ASSET_READ', 'FILE_READ'] } })
    expect(wrapper.get('nav').text()).not.toContain('内容计划')
    expect(wrapper.get('nav').text()).not.toContain('协作任务')
    expect(wrapper.get('nav').text()).not.toContain('成员与权限')
    expect(wrapper.get('nav').text()).not.toContain('审计记录')
    expect(wrapper.find('input[placeholder="内容标题"]').exists()).toBe(false)
    expect(wrapper.find('input[type="file"]').exists()).toBe(false)
  })
})

// 焦点与恢复出口使用真实 DOM 验证，避免仅检查样式类名。
describe('工作区键盘与失败出口', () => {
  it('跳过导航和切页都将焦点送入正文，并标记当前页面', async () => {
    const wrapper = mount(WorkspaceShell, { props, attachTo: document.body })
    const main = wrapper.get('main')
    await wrapper.get('.skip-link').trigger('click')
    expect(document.activeElement).toBe(main.element)
    expect(wrapper.get('nav [aria-current="page"]').text()).toBe('内容库')
    const overview = wrapper.findAll('nav button').find(button => button.text() === '首页')!
    ;(overview.element as HTMLButtonElement).focus()
    await wrapper.setProps({ page: 'overview' })
    expect(document.activeElement).toBe(main.element)
    expect(wrapper.get('nav [aria-current="page"]').text()).toBe('首页')
    wrapper.unmount()
  })

  it('宽表格提供具名键盘滚动入口，内容标题和空间选择器有可访问名称', () => {
    const wrapper = mount(WorkspaceShell, { props })
    expect(wrapper.get('[role="region"][tabindex="0"]').attributes('aria-label')).toContain('可横向滚动')
    expect(wrapper.get('input[placeholder="内容标题"]').attributes('aria-label')).toBe('内容标题')
    expect(wrapper.get('.workspace-picker').element.tagName).toBe('LABEL')
    expect(wrapper.find('.workspace-picker select').exists()).toBe(true)
    wrapper.unmount()
  })

  it('失败不伪装成空资产列表，重读按钮只发出查询事件', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, assets: [], workspaceLoadFailed: true, errorMessage: '服务暂时不可用' } })
    expect(wrapper.text()).toContain('工作空间数据加载失败')
    expect(wrapper.text()).not.toContain('暂无内容')
    expect(wrapper.get('[role="alert"]').text()).toBe('服务暂时不可用')
    await wrapper.findAll('button').find(button => button.text() === '重新读取工作空间')!.trigger('click')
    expect(wrapper.emitted('refreshWorkspace')).toHaveLength(1)
    expect(wrapper.emitted('createAsset')).toBeUndefined()
    await wrapper.setProps({ workspaceLoading: true })
    expect(wrapper.get('main').attributes('aria-busy')).toBe('true')
    expect(wrapper.findAll('button').find(button => button.text() === '重新读取工作空间')!.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('无权访问保留返回首页的可操作出口', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, permissions: [] } })
    expect(wrapper.get('[role="alert"]').text()).toContain('无权打开此页面')
    await wrapper.findAll('button').find(button => button.text() === '返回首页')!.trigger('click')
    expect(wrapper.emitted('setPage')).toEqual([['overview']])
    wrapper.unmount()
  })
})

describe('空间创建失败恢复', () => {
  it('创建失败后保留空间名称，忙碌期间输入和重复提交均冻结', async () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, page: 'overview' } })
    await wrapper.get('input[aria-label="工作空间名称"]').setValue('新教研组')
    await wrapper.findAll('button').find(button => button.text() === '创建')!.trigger('click')
    await wrapper.setProps({ busy: true })
    expect(wrapper.get('input[aria-label="工作空间名称"]').attributes('disabled')).toBeDefined()
    await wrapper.get('input[aria-label="工作空间名称"]').trigger('keyup', { key: 'Enter' })
    expect(wrapper.emitted('createWorkspace')).toHaveLength(1)
    await wrapper.setProps({ busy: false, errorMessage: '创建失败' })
    expect((wrapper.get('input[aria-label="工作空间名称"]').element as HTMLInputElement).value).toBe('新教研组')
    wrapper.unmount()
  })
})
