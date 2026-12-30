import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { Asset, AssetFile } from '../types/api'
import AssetsPanel from './AssetsPanel.vue'

const asset: Asset = {
  id: 'asset-1',
  workspaceId: 'workspace-1',
  title: '课程资产',
  status: 'DRAFT',
  createdAt: '2026-01-01T00:00:00Z',
}

const file: AssetFile = {
  workspaceId: 'workspace-1',
  assetId: 'asset-1',
  fileId: 'file-1',
  originalName: 'lesson.pdf',
  sizeBytes: 2048,
  mimeType: 'application/pdf',
  sha256: '2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824',
  uploadStatus: 'UPLOADED',
  securityStatus: 'CLEAN',
  contentProcessingStatus: 'NOT_STARTED',
  storageRevision: 1,
  createdAt: '2026-01-01T00:00:00Z',
}

describe('AssetsPanel', () => {
  it('emits asset selection and file download actions', async () => {
    const wrapper = mount(AssetsPanel, {
      props: {
        assets: [asset],
        selectedAssetId: '',
        assetFiles: [file],
        assetFilesHasMore: false,
        busy: false,
        fileBusy: false,
      },
    })

    const selectButton = wrapper.findAll('button').find((button) => button.text() === '管理文件')
    await selectButton?.trigger('click')
    expect(wrapper.emitted('selectAsset')?.[0]).toEqual(['asset-1'])

    await wrapper.setProps({ selectedAssetId: 'asset-1' })
    const refreshButton = wrapper.findAll('button').find((button) => button.text() === '刷新状态')
    await refreshButton?.trigger('click')
    expect(wrapper.emitted('refreshAssetFiles'))?.toHaveLength(1)

    const downloadButton = wrapper.findAll('button').find((button) => button.text() === '下载')
    await downloadButton?.trigger('click')
    expect(wrapper.emitted('downloadAssetFile')?.[0]).toEqual([file])
  })

  it('requests the next file page when more files are available', async () => {
    const wrapper = mount(AssetsPanel, {
      props: {
        assets: [asset],
        selectedAssetId: 'asset-1',
        assetFiles: [file],
        assetFilesHasMore: true,
        busy: false,
        fileBusy: false,
      },
    })

    const loadMoreButton = wrapper.findAll('button').find((button) => button.text() === '加载更多')
    await loadMoreButton?.trigger('click')

    expect(wrapper.emitted('loadMoreAssetFiles'))?.toHaveLength(1)
  })
})

describe('资产创建失败恢复', () => {
  it('提交后保留原输入，失败结束忙碌后可原样重试，避免丢失命令参数', async () => {
    const wrapper = mount(AssetsPanel, { props: { assets: [asset], selectedAssetId: asset.id, assetFiles: [], assetFilesHasMore: false, busy: false, fileBusy: false, canCreate: true } })
    await wrapper.get('input[aria-label="资产标题"]').setValue('待确认的草稿')
    const submit = wrapper.findAll('button').find(button => button.text() === '新增资产')!
    await submit.trigger('click')
    await wrapper.setProps({ busy: true })
    expect((wrapper.get('input[aria-label="资产标题"]').element as HTMLInputElement).value).toBe('待确认的草稿')
    expect(wrapper.get('input[aria-label="资产标题"]').attributes('disabled')).toBeDefined()
    await wrapper.setProps({ busy: false })
    await submit.trigger('click')
    expect(wrapper.emitted('createAsset')).toEqual([['待确认的草稿'], ['待确认的草稿']])
    wrapper.unmount()
  })
})

describe('资产筛选和状态', () => {
  it('组合筛选不改变上传目标，撤回与待发布分别标识', async () => {
    const wrapper = mount(AssetsPanel, { props: {
      assets: [asset, { ...asset, id: 'retired', title: '旧版 PDF', status: 'WITHDRAWN' }],
      selectedAssetId: asset.id, assetFiles: [file], assetFilesHasMore: false, busy: false, fileBusy: false,
    } })
    expect(wrapper.get('.asset-list .pending').text()).toBe('待版本发布')
    expect(wrapper.get('.asset-list .danger').text()).toBe('资产已撤回')
    expect(wrapper.get('.file-table').text()).toContain('扫描通过')
    expect(wrapper.get('.file-table').text()).toContain('未开始')
    await wrapper.get('input[type="search"]').setValue('pdf')
    await wrapper.get('select').setValue('待版本发布')
    expect(wrapper.get('.asset-list').text()).toContain('没有匹配的资产')
    expect(wrapper.get('.file-panel').text()).toContain('课程资产')
    expect(wrapper.emitted('selectAsset')).toBeUndefined()
    await wrapper.get('.asset-list .quiet').trigger('click')
    expect(wrapper.findAll('.asset-list tbody tr')).toHaveLength(2)
  })
})
