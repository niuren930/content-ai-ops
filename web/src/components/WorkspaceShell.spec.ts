import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { Asset, WorkspacePermission } from '../types/api'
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
  it('discards an unsubmitted title and selected file when the workspace changes', async () => {
    const wrapper = mount(WorkspaceShell, { props })
    await wrapper.get('input[placeholder="资产标题"]').setValue('Draft from A')
    const input = wrapper.get('input[type="file"]')
    Object.defineProperty(input.element, 'files', { value: [new File(['a'], 'a.txt')], configurable: true })
    await input.trigger('change')
    const upload = () => wrapper.findAll('button').find((button) => button.text() === '上传文件')
    expect(upload()?.attributes('disabled')).toBeUndefined()

    await wrapper.setProps({ selectedWorkspaceId: 'b', assets: [{ ...asset, id: 'asset-b', workspaceId: 'b' }], selectedAssetId: 'asset-b' })
    expect((wrapper.get('input[placeholder="资产标题"]').element as HTMLInputElement).value).toBe('')
    expect(upload()?.attributes('disabled')).toBeDefined()
  })

  it('hides unauthorized menus and write actions for a reader', () => {
    const wrapper = mount(WorkspaceShell, { props: { ...props, permissions: ['ASSET_READ', 'FILE_READ'] } })
    expect(wrapper.get('nav').text()).not.toContain('计划与缺口')
    expect(wrapper.get('nav').text()).not.toContain('制作与审核')
    expect(wrapper.get('nav').text()).not.toContain('成员与权限')
    expect(wrapper.get('nav').text()).not.toContain('审计记录')
    expect(wrapper.find('input[placeholder="资产标题"]').exists()).toBe(false)
    expect(wrapper.find('input[type="file"]').exists()).toBe(false)
  })
})
