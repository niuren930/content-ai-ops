import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Asset, Member, WorkspacePermission } from '../types/api'
import AssetsPanel from './AssetsPanel.vue'

/** 同一空间两级目录，个人归类与共享归类使用独立接口。 */
async function openLibrary(permissions: WorkspacePermission[] = ['ASSET_READ', 'ASSET_WRITE', 'FILE_READ', 'WORKSPACE_MANAGE_MEMBERS'], audience?: string) {
  const member: Member = { workspaceId: 's', userId: 'u', username: 'lin', displayName: '林', roleCode: 'PRODUCER',
    roles: ['PRODUCER'], permissions, audienceGroups: ['教研组'], lockVersion: 0, status: 'ACTIVE' }
  const asset: Asset = { workspaceId: 's', id: 'item', title: '公开课', status: 'DRAFT', createdAt: '2026-10-01T00:00:00Z' }
  const listAssets = vi.fn().mockResolvedValue({ items: [asset], page: 0, size: 12, hasMore: false })
  const teamFolders = vi.fn().mockResolvedValue([{ id: 'root', name: '课程', audience, lockVersion: 1 }, { id: 'child', parentId: 'root', name: '讲义', lockVersion: 0 }])
  const assetMarks = vi.fn().mockResolvedValue([{ assetId: 'item', favorite: false, label: '秋季' }])
  const favoriteAsset = vi.fn().mockResolvedValue(undefined)
  const visitAsset = vi.fn().mockResolvedValue(undefined)
  const placeAssets = vi.fn().mockResolvedValue(undefined)
  const labelAssets = vi.fn().mockResolvedValue(undefined)
  const saveTeamFolder = vi.fn().mockResolvedValue({ id: 'root' })
  const api = { assetPreviews: vi.fn().mockResolvedValue([]), previewAssetFile: vi.fn(), teamFolders, assetMarks, favoriteAsset, visitAsset, placeAssets, labelAssets, saveTeamFolder,
    listAssets, assetFolders: vi.fn().mockResolvedValue([]), moveAssets: vi.fn() }
  const wrapper = mount(AssetsPanel, { props: { api: api as unknown as PlatformApi, workspaceId: 's', assets: [],
    member, members: [member], canReadFiles: permissions.includes('FILE_READ'), canCreate: permissions.includes('ASSET_WRITE'),
    selectedAssetId: '', assetFiles: [], assetFilesHasMore: false, busy: false, fileBusy: false } })
  await vi.waitFor(() => expect(wrapper.find('.team-directory nav button').exists()).toBe(true))
  /** 按名称操作当前可见的目录和批次按钮。 */
  async function click(name: string) {
    const target = wrapper.findAll('button').find(button => button.text() === name)
    expect(target, name).toBeDefined()
    await target!.trigger('click')
    await flushPromises()
  }
  return { api, wrapper, asset, click }
}

describe('团队共享与快速定位', () => {
  it('展开上级后仍可选子级，路径、空白草稿和组合检索使用同一位置', async () => {
    const { api, wrapper, click } = await openLibrary()
    await wrapper.get('.mobile-directory').trigger('click')
    await click('课程')
    expect(wrapper.get('.mobile-directory').attributes('aria-expanded')).toBe('true')
    await click('讲义')
    expect(wrapper.get('.mobile-directory').attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('.path').text()).toContain('课程')
    await wrapper.get('[aria-label="内容标题"]').setValue('新资料')
    await click('创建草稿')
    expect(wrapper.emitted('createAsset')).toEqual([['新资料', 'team:child']])
    await wrapper.get('[aria-label="文件类型"]').setValue('pdf')
    await wrapper.get('.asset-list .labels button').trigger('click')
    await wrapper.get('[type=search]').setValue(' A%_ ')
    await vi.waitFor(() => expect(api.listAssets).toHaveBeenLastCalledWith('s', 0, 12, expect.objectContaining({
      keyword: 'A%_', extension: 'pdf', label: '秋季', teamFolderId: 'child',
    })))
    await wrapper.get('.path [aria-label="课程"]').trigger('click')
    await flushPromises()
    expect(api.listAssets).toHaveBeenLastCalledWith('s', 0, 12, expect.objectContaining({ teamFolderId: 'root' }))
    wrapper.unmount()
  })

  it('只记录已核对空间和标识的访问，收藏失败不反转星标', async () => {
    const { api, wrapper, asset, click } = await openLibrary()
    api.favoriteAsset.mockRejectedValueOnce(new Error('未能更新'))
    await wrapper.get('.favorite').trigger('click')
    await flushPromises()
    expect(wrapper.get('.favorite').attributes('aria-pressed')).toBe('false')
    await wrapper.get('.favorite').trigger('click')
    await flushPromises()
    expect(api.favoriteAsset).toHaveBeenLastCalledWith('s', 'item', true)
    expect(wrapper.get('.favorite').attributes('aria-pressed')).toBe('true')
    await click('我的收藏')
    expect(api.listAssets).toHaveBeenLastCalledWith('s', 0, 12, expect.objectContaining({ view: 'FAVORITES' }))
    await click('最近访问')
    expect(api.listAssets).toHaveBeenLastCalledWith('s', 0, 12, expect.objectContaining({ view: 'RECENT' }))
    await wrapper.setProps({ selectedAssetId: 'item', detailAsset: { ...asset, workspaceId: 'other' } })
    expect(api.visitAsset).not.toHaveBeenCalled()
    await wrapper.setProps({ detailAsset: asset })
    expect(api.visitAsset).toHaveBeenCalledWith('s', 'item')
    wrapper.unmount()
  })

  it('移入受限子目录前提示顶层受众，移出时清除提示且不提前写入', async () => {
    const { api, wrapper, click } = await openLibrary(undefined, '教研组')
    await click('批量整理')
    await wrapper.get('.batch input').setValue(true)
    await wrapper.get('[aria-label="整理方式"]').setValue('team')
    await wrapper.get('[aria-label="团队移动目标"]').setValue('child')
    expect(wrapper.text()).toContain('目标目录限制浏览受众为「教研组」')
    expect(wrapper.text()).toContain('原有内容权限和分享范围不变')
    await wrapper.get('[aria-label="团队移动目标"]').setValue('outside')
    expect(wrapper.text()).not.toContain('目标目录限制浏览受众')
    expect(api.placeAssets).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('批量移动失败保留选择，团队标签操作不改个人目录', async () => {
    const { api, wrapper, click } = await openLibrary()
    await click('批量整理')
    await wrapper.get('.batch input').setValue(true)
    await wrapper.get('[aria-label="整理方式"]').setValue('team')
    await wrapper.get('[aria-label="团队移动目标"]').setValue('child')
    api.placeAssets.mockRejectedValueOnce(new Error('不可编辑'))
    await click('确认团队归类')
    expect(api.placeAssets).toHaveBeenCalledWith('s', ['item'], 'child')
    expect(wrapper.get('.batch').text()).toContain('已选 1')
    await wrapper.get('[aria-label="整理方式"]').setValue('add')
    await wrapper.get('[aria-label="分类标签"]').setValue(' 秋季 ')
    await click('确认添加')
    expect(api.labelAssets).toHaveBeenCalledWith('s', ['item'], '秋季', false)
    expect(api.moveAssets).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('只读成员可以收藏，不能按不可读附件筛选和修改团队分类', async () => {
    const { api, wrapper, click } = await openLibrary(['ASSET_READ'])
    expect(api.assetPreviews).not.toHaveBeenCalled()
    expect(api.previewAssetFile).not.toHaveBeenCalled()
    expect(wrapper.find('.favorite').exists()).toBe(true)
    expect(wrapper.find('[aria-label="文件类型"]').exists()).toBe(false)
    expect(wrapper.find('[aria-label="新建团队目录"]').exists()).toBe(false)
    await click('批量整理')
    expect(wrapper.find('[aria-label="整理方式"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('切换视图共用小图，只有主动打开才请求正文，批量模式不拦截选择', async () => {
    const { api, wrapper, click } = await openLibrary()
    const file = { workspaceId: 's', assetId: 'item', fileId: 'pic', originalName: '封面.png', mimeType: 'image/png',
      sizeBytes: 256, lifecycleStatus: 'ACTIVE', securityStatus: 'CLEAN' }
    const revoke = vi.fn()
    vi.stubGlobal('URL', class extends URL { static override createObjectURL = () => 'blob:thumb'; static override revokeObjectURL = revoke })
    try {
      api.assetPreviews.mockResolvedValue([file, { ...file, workspaceId: 'other', fileId: 'private' },
        { ...file, securityStatus: 'SCANNING', fileId: 'pending' }])
      api.previewAssetFile.mockResolvedValueOnce(new Blob(['image'], { type: 'image/jpeg' }))
        .mockResolvedValueOnce(new Blob(['原文'], { type: 'text/plain' }))
      await wrapper.get('[type=search]').setValue('课')
      await vi.waitFor(() => expect(wrapper.get('.miniature img').attributes('src')).toBe('blob:thumb'))
      expect(api.assetPreviews).toHaveBeenLastCalledWith('s', ['item'], expect.any(AbortSignal))
      expect(api.previewAssetFile).toHaveBeenCalledWith('s', 'item', 'pic', true, expect.any(AbortSignal))
      await wrapper.get('[aria-label="网格视图"]').trigger('click')
      expect(wrapper.get('.cover img').attributes('src')).toBe('blob:thumb')
      expect(api.previewAssetFile).toHaveBeenCalledTimes(1)
      const dialog = wrapper.get('dialog.preview-dialog').element as HTMLDialogElement
      dialog.showModal = vi.fn()
      await wrapper.get('.peek').trigger('click')
      expect(wrapper.emitted('selectAsset')).toBeUndefined()
      expect(api.previewAssetFile).toHaveBeenLastCalledWith('s', 'item', 'pic', false, expect.any(AbortSignal))
      await wrapper.get('.preview-dialog .close').trigger('click')
      await click('批量整理')
      expect(wrapper.find('.peek').exists()).toBe(false)
      await wrapper.get('.asset-card').trigger('click')
      expect(wrapper.get('.batch').text()).toContain('已选 1')
      expect(wrapper.emitted('selectAsset')).toBeUndefined()
      await wrapper.setProps({ canReadFiles: false })
      expect(wrapper.find('.cover img').exists()).toBe(false)
      expect(revoke).toHaveBeenCalledWith('blob:thumb')
    } finally {
      wrapper.unmount()
      vi.unstubAllGlobals()
    }
  })

  it('目录预览查询失败仍可读取标题，重试文档封面无需加载正文', async () => {
    const { api, wrapper } = await openLibrary()
    api.assetPreviews.mockRejectedValueOnce(new Error('封面读取失败')).mockResolvedValueOnce([
      { workspaceId: 's', assetId: 'item', fileId: 'doc', originalName: '提纲.docx',
        lifecycleStatus: 'ACTIVE', securityStatus: 'CLEAN' },
    ])
    await wrapper.get('[type=search]').setValue('公开')
    await vi.waitFor(() => expect(wrapper.text()).toContain('封面读取失败'))
    expect(wrapper.get('.asset-name').text()).toContain('公开课')
    await wrapper.findAll('button').find(button => button.text() === '重试预览')!.trigger('click')
    await flushPromises()
    expect(wrapper.get('.miniature').text()).toBe('DOCX')
    expect(api.previewAssetFile).not.toHaveBeenCalled()
    await wrapper.get('.asset-name').trigger('click')
    expect(wrapper.emitted('selectAsset')).toEqual([['item']])
    wrapper.unmount()
  })

  it('管理员更改根目录受众携带当前配置版本', async () => {
    const { api, wrapper, click } = await openLibrary()
    await click('课程')
    await click('编辑')
    await wrapper.get('input[list="library-groups"]').setValue('教研组')
    await wrapper.get('.team-directory form').trigger('submit')
    await flushPromises()
    expect(api.saveTeamFolder).toHaveBeenCalledWith('s', expect.objectContaining({ id: 'root', lockVersion: 1, audience: '教研组' }))
    wrapper.unmount()
  })
})
