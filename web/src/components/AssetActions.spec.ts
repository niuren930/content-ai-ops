import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { createWorkspaceRouter } from '../router'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetFile } from '../types/api'
import AssetActions from './AssetActions.vue'
import AssetDetailPanel from './AssetDetailPanel.vue'

/** 资产正文、旧页面查询参数均不能混入分享链接。 */
const asset: Asset = { id: 'd1', workspaceId: 'studio', title: '合同样稿', status: 'DRAFT', lockVersion: 3, createdAt: '2026-01-01T00:00:00Z' }

/** jsdom 缺少原生弹窗，仅替代浏览器打开和关闭行为。 */
function dialogStub(element: Element) {
  const dialog = element as HTMLDialogElement
  dialog.showModal = vi.fn()
  dialog.close = vi.fn()
  return dialog
}

afterEach(() => { vi.unstubAllGlobals() })

describe('轻量资产操作', () => {
  it('只分享部署路径下的已鉴权详情地址，剪贴板受限时保留手动复制入口', async () => {
    const router = createWorkspaceRouter(createMemoryHistory('/ops/'))
    await router.push('/workspaces/studio/assets?query=private#fragment')
    const writeText = vi.fn().mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('拒绝'))
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    const wrapper = mount(AssetActions, { global: { plugins: [router] }, props: { asset, workspaceId: 'studio' } })
    dialogStub(wrapper.get('dialog').element)
    await wrapper.get('.share-trigger').trigger('click')
    const link = window.location.origin + '/ops/workspaces/studio/assets/d1'
    expect(wrapper.get<HTMLInputElement>('input[readonly]').element.value).toBe(link)
    await wrapper.get('footer .primary').trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalledWith(link)
    expect(wrapper.get('[role=status]').text()).toContain('已复制')
    await wrapper.get('footer .primary').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=status]').text()).toContain('手动复制')
    await wrapper.setProps({ workspaceId: 'other' })
    expect(wrapper.find('.share-trigger').exists()).toBe(false)
    await wrapper.setProps({ workspaceId: 'studio', asset: { ...asset, status: 'WITHDRAWN' } })
    expect(wrapper.find('.share-trigger').exists()).toBe(false)
    wrapper.unmount()
  })

  it('标题提交使用原始版本，冲突保留输入，重新打开读取新版本，正式资产禁止编辑', async () => {
    const updated = { ...asset, title: '课程资料', lockVersion: 5 }
    const renameAsset = vi.fn().mockRejectedValueOnce(new Error('版本冲突')).mockResolvedValueOnce(updated)
    const wrapper = mount(AssetActions, { props: { asset, workspaceId: 'studio', api: { renameAsset } as unknown as PlatformApi } })
    expect(wrapper.find('.edit-title').exists()).toBe(false)
    await wrapper.setProps({ writable: true })
    const dialog = dialogStub(wrapper.get('dialog').element)
    await wrapper.get('.edit-title').trigger('click')
    await wrapper.get('input').setValue('  课程资料  ')
    await wrapper.setProps({ asset: { ...asset, lockVersion: 4 } })
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(renameAsset).toHaveBeenCalledWith('studio','d1','课程资料',3)
    expect(wrapper.get('[role=alert]').text()).toContain('版本冲突')
    expect(wrapper.get('input').element.value).toBe('  课程资料  ')
    expect(dialog.close).not.toHaveBeenCalled()
    await wrapper.get('.edit-title').trigger('click')
    await wrapper.get('input').setValue('课程资料')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(renameAsset).toHaveBeenLastCalledWith('studio','d1','课程资料',4)
    expect(wrapper.emitted('renamed')).toEqual([[updated]])
    await wrapper.setProps({ asset: { ...asset, currentVersionId: 'v1' } })
    expect(wrapper.find('.edit-title').exists()).toBe(false)
    wrapper.unmount()
  })

  it('简洁模式按需展开技术信息，只有可用且扫描通过的当前资产文件可主动预览', async () => {
    const previewAssetFile = vi.fn().mockResolvedValue(new Blob(['课程内容'], { type: 'text/plain' }))
    const file = { workspaceId: 'studio', assetId: 'd1', fileId: 'f', originalName: '课程.png',
      mimeType: 'text/plain', sizeBytes: 12, securityStatus: 'CLEAN', lifecycleStatus: 'ACTIVE' } as AssetFile
    const wrapper = mount(AssetDetailPanel, { props: { api: { previewAssetFile } as unknown as PlatformApi, workspaceId: 'studio',
      simple: true, asset, fileBusy: false, canReadFiles: true, assetFilesHasMore: false, assetFiles: [
        file, { ...file, fileId: 'g', securityStatus: 'SCANNING' }, { ...file, fileId: 'h', lifecycleStatus: 'ARCHIVED' },
        { ...file, fileId: 'i', assetId: 'other' },
      ] } })
    expect(wrapper.find('[data-label="关联时间"]').exists()).toBe(false)
    await wrapper.get('.file-upload .quiet').trigger('click')
    expect(wrapper.find('[data-label="关联时间"]').exists()).toBe(true)
    expect(wrapper.findAll('.preview-link')).toHaveLength(1)
    expect(previewAssetFile).not.toHaveBeenCalled()
    dialogStub(wrapper.get('.preview-dialog').element)
    await wrapper.get('.preview-link').trigger('click')
    await vi.waitFor(() => expect(wrapper.get('pre').text()).toBe('课程内容'))
    expect(previewAssetFile).toHaveBeenCalledWith('studio', 'd1', 'f', false, expect.any(AbortSignal))
    wrapper.unmount()
  })
})
