import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Asset } from '../types/api'
import AssetsPanel from './AssetsPanel.vue'

const folder = { id: 'folder-1', name: '素材', lockVersion: 3 }

/** 模拟两页不同的可见内容，确保跨页移动提交的是实际勾选的 ID。 */
async function library() {
  const listAssets = vi.fn(async (workspaceId: string, page: number) => {
    const item: Asset = { workspaceId, id: 'a' + page, title: '海报' + page, status: 'DRAFT', createdAt: '2026-12-01T00:00:00Z' }
    return { items: [item], page, size: 12, hasMore: page === 0 }
  })
  const assetFolders = vi.fn().mockResolvedValue([folder])
  const saveAssetFolder = vi.fn().mockResolvedValue({ ...folder, name: '新素材', lockVersion: 4 })
  const deleteAssetFolder = vi.fn().mockResolvedValue(undefined)
  const moveAssets = vi.fn().mockResolvedValue(undefined)
  const api = { listAssets, assetFolders, saveAssetFolder, deleteAssetFolder, moveAssets } as unknown as PlatformApi
  const wrapper = mount(AssetsPanel, { props: { api, workspaceId: 'space', assets: [], selectedAssetId: '', assetFiles: [],
    assetFilesHasMore: false, canCreate: true, busy: false, fileBusy: false } })
  await vi.waitFor(() => expect(wrapper.find('.organizer').exists()).toBe(true))
  /** 等待目录和资产两个独立请求完成。 */
  async function click(text: string) {
    const button = wrapper.findAll('.organizer button').find(item => item.text() === text)
    expect(button, text).toBeDefined()
    await button!.trigger('click')
    await flushPromises()
  }
  return { wrapper, click, listAssets, assetFolders, saveAssetFolder, deleteAssetFolder, moveAssets }
}

describe('个人文件夹', () => {
  it('按需加载目录，筛选条件和分页由服务端统一处理，空白草稿携带当前文件夹', async () => {
    const { wrapper, click, listAssets, assetFolders } = await library()
    expect(assetFolders).not.toHaveBeenCalled()
    await click('我创建的')
    expect(listAssets).toHaveBeenLastCalledWith('space', 0, 12, expect.objectContaining({ mine: true }))
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    await click('未归类')
    expect(listAssets).toHaveBeenLastCalledWith('space', 0, 12, expect.objectContaining({ unfiled: true }))
    await click('我的文件夹')
    await click('素材')
    await wrapper.get('[aria-label="筛选资产状态"]').setValue('草稿')
    expect(listAssets).toHaveBeenLastCalledWith('space', 0, 12, expect.objectContaining({ folderId: folder.id, publication: 'PENDING' }))
    await wrapper.get('[aria-label="内容标题"]').setValue('新文件')
    await wrapper.get('.inline-form button').trigger('click')
    expect(wrapper.emitted('createAsset')).toEqual([['新文件', folder.id]])
    wrapper.unmount()
  })

  it('列表和网格跨页勾选不会打开详情，失败保留选择，成功后可以直达目标', async () => {
    const { wrapper, click, moveAssets, listAssets } = await library()
    moveAssets.mockRejectedValueOnce(new Error('归类失败'))
    await click('批量整理')
    await wrapper.get('.asset-name').trigger('click')
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    await wrapper.get('[aria-label="网格视图"]').trigger('click')
    await wrapper.get('.asset-card').trigger('click')
    expect(wrapper.emitted('selectAsset')).toBeUndefined()
    expect(wrapper.findAll('.chosen button')).toHaveLength(2)
    await wrapper.get('[aria-label="移动目标"]').setValue(folder.id)
    await click('确认移动')
    expect(moveAssets).toHaveBeenCalledWith('space', ['a0','a1'], folder.id)
    expect(wrapper.get('[role=alert]').text()).toContain('归类失败')
    expect(wrapper.findAll('.chosen button')).toHaveLength(2)
    await wrapper.get('[aria-label="取消选择 海报0"]').trigger('click')
    await click('确认移动')
    expect(moveAssets).toHaveBeenLastCalledWith('space', ['a1'], folder.id)
    await click('查看目标位置')
    expect(listAssets).toHaveBeenLastCalledWith('space', 0, 12, expect.objectContaining({ folderId: folder.id }))
    wrapper.unmount()
  })

  it('重命名沿用旧版本，删除二次确认并跳到未归类', async () => {
    const { wrapper, click, saveAssetFolder, deleteAssetFolder, listAssets } = await library()
    await click('我的文件夹')
    await click('素材')
    await click('重命名')
    await wrapper.get('[aria-label="文件夹名称"]').setValue(' 新素材 ')
    await wrapper.get('.organizer form').trigger('submit')
    await flushPromises()
    expect(saveAssetFolder).toHaveBeenCalledWith('space', '新素材', folder)
    await click('删除文件夹')
    expect(deleteAssetFolder).not.toHaveBeenCalled()
    await click('确认删除')
    expect(deleteAssetFolder).toHaveBeenCalledWith('space', { ...folder, name: '新素材', lockVersion: 4 })
    expect(listAssets).toHaveBeenLastCalledWith('space', 0, 12, expect.objectContaining({ unfiled: true }))
    wrapper.unmount()
  })

  it('批量整理时可直接新建目的文件夹，取消不移动内容', async () => {
    const { wrapper, click, saveAssetFolder, moveAssets } = await library()
    saveAssetFolder.mockResolvedValue({ name: '活动', id: 'new', lockVersion: 0 })
    await click('批量整理')
    await wrapper.get('.batch input').setValue(true)
    await click('新建文件夹')
    await wrapper.get('[aria-label="文件夹名称"]').setValue('活动')
    await wrapper.get('.organizer form').trigger('submit')
    await flushPromises()
    expect(saveAssetFolder).toHaveBeenCalledWith('space', '活动', undefined)
    expect(wrapper.get<HTMLSelectElement>('[aria-label="移动目标"]').element.value).toBe('new')
    await click('取消整理')
    expect(moveAssets).not.toHaveBeenCalled()
    expect(wrapper.find('.asset-entry input').exists()).toBe(false)
    wrapper.unmount()
  })
})
