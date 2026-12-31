import { flushPromises, mount } from '@vue/test-utils'
import { ApiClient } from '../api/client'
import { PlatformApi } from '../api/platform'
import { describe, expect, it, vi } from 'vitest'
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
  it('跨日时列表、详情和附件使用同一空间日期，读取失败不误报无文件', async () => {
    const createdAt = '2026-12-30T16:30:00Z'
    const wrapper = mount(AssetsPanel, { props: {
      timezone: 'Asia/Shanghai', assets: [{ ...asset, createdAt }], selectedAssetId: '',
      assetFiles: [{ ...file, createdAt }], assetFilesHasMore: false, busy: false, fileBusy: false, canReadFiles: true,
    } })
    expect(wrapper.get('time').text()).toContain('2026-12-31')
    await wrapper.setProps({ selectedAssetId: asset.id })
    expect(wrapper.get('.detail-meta time').text()).toContain('2026-12-31 00:30:00 · Asia/Shanghai')
    expect(wrapper.get('[data-label="关联时间"]').text()).toBe('2026-12-31 00:30:00')
    await wrapper.setProps({ assetFiles: [], assetFilesError: '服务暂不可用' })
    expect(wrapper.get('.file-panel [role="alert"]').text()).toContain('服务暂不可用')
    expect(wrapper.text()).not.toContain('该资产尚未上传文件')
    wrapper.unmount()
  })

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
    await wrapper.get('input[aria-label="内容标题"]').setValue('待确认的草稿')
    const submit = wrapper.findAll('button').find(button => button.text() === '创建草稿')!
    await submit.trigger('click')
    await wrapper.setProps({ busy: true })
    expect((wrapper.get('input[aria-label="内容标题"]').element as HTMLInputElement).value).toBe('待确认的草稿')
    expect(wrapper.get('input[aria-label="内容标题"]').attributes('disabled')).toBeDefined()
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
    expect(wrapper.get('.asset-list .pending').text()).toBe('草稿')
    expect(wrapper.get('.asset-list .danger').text()).toBe('资产已撤回')
    expect(wrapper.get('.file-table').text()).toContain('扫描通过')
    expect(wrapper.get('.file-table').text()).toContain('未开始')
    await wrapper.get('input[type="search"]').setValue('pdf')
    await wrapper.get('select').setValue('草稿')
    expect(wrapper.get('.asset-list').text()).toContain('没有匹配的内容')
    expect(wrapper.get('.file-panel').text()).toContain('课程资产')
    expect(wrapper.emitted('selectAsset')).toBeUndefined()
    await wrapper.get('.asset-list .quiet').trigger('click')
    expect(wrapper.findAll('.asset-list tbody tr')).toHaveLength(2)
  })
})

describe('远程资产目录', () => {
  /** 挂载带服务端分页的目录，工作台首批故意不包含目标资产。 */
  function catalog(fetchImpl: typeof fetch) {
    return mount(AssetsPanel, { attachTo: document.body, props: {
      api: new PlatformApi(new ApiClient({ fetchImpl })), workspaceId: asset.workspaceId, assets: [],
      selectedAssetId: '', assetFiles: [], assetFilesHasMore: false, busy: false, fileBusy: false,
    } })
  }

  it('分页、组合搜索与网格切换保留查询条件，返回目录仍可继续浏览', async () => {
    const fetchImpl = vi.fn<typeof fetch>(async input => {
      const page = Number(new URL(String(input), 'http://localhost').searchParams.get('page'))
      return Response.json({ data: { items: [asset], size: 12, page, hasMore: page === 0 } })
    })
    const wrapper = catalog(fetchImpl)
    await flushPromises()
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(String(fetchImpl.mock.calls.at(-1)![0])).toContain('page=1&size=12')
    await wrapper.get('select[aria-label="资产排序"]').setValue('TITLE')
    await wrapper.get('select[aria-label="筛选资产状态"]').setValue('草稿')
    await wrapper.get('input[type="search"]').setValue(' A%_& ')
    await vi.waitFor(() => expect(String(fetchImpl.mock.calls.at(-1)![0])).toBe(
      '/api/v1/workspaces/workspace-1/assets?page=0&size=12&title=A%25_%26&publication=PENDING&sort=TITLE',
    ))
    await wrapper.get('[aria-label="网格视图"]').trigger('click')
    await wrapper.get('.asset-card').trigger('click')
    expect(wrapper.emitted('selectAsset')).toEqual([[asset.id]])
    await wrapper.setProps({ selectedAssetId: asset.id, detailAsset: asset })
    expect(wrapper.get('.asset-list').isVisible()).toBe(false)
    expect(wrapper.get('.detail-heading h1').text()).toBe(asset.title)
    await wrapper.get('.detail-switch button:last-child').trigger('click')
    expect(wrapper.get('.file-panel').isVisible()).toBe(false)
    await wrapper.get('.page-section > .quiet').trigger('click')
    expect(wrapper.emitted('selectAsset')?.at(-1)).toEqual([''])
    await wrapper.setProps({ selectedAssetId: '', detailAsset: null })
    await flushPromises()
    expect(wrapper.get('.asset-card').isVisible()).toBe(true)
    expect((wrapper.get('input[type="search"]').element as HTMLInputElement).value).toBe(' A%_& ')
    expect(String(fetchImpl.mock.calls.at(-1)![0])).toContain('publication=PENDING&sort=TITLE')
    wrapper.unmount()
  })

  it('翻页后定位新结果，返回时恢复到原内容，内容移除后回到搜索', async () => {
    let removed = false
    const wrapper = catalog(async input => {
      const page = Number(new URL(String(input), 'http://localhost').searchParams.get('page'))
      return Response.json({ data: { items: removed ? [] : [asset], size: 12, page, hasMore: page === 0 } })
    })
    try {
      await flushPromises()
      const next = wrapper.get<HTMLButtonElement>('[aria-label="下一页"]')
      next.element.focus()
      await next.trigger('click')
      await flushPromises()
      expect(document.activeElement).toBe(wrapper.get('.asset-list').element)
      expect(wrapper.get('.asset-list').attributes('aria-label')).toContain('第 2 页')
      for (const remove of [false, true]) {
        const title = wrapper.get<HTMLButtonElement>('.asset-name')
        title.element.focus()
        await title.trigger('click')
        await wrapper.setProps({ selectedAssetId: asset.id, detailAsset: asset })
        removed = remove
        await wrapper.get('.page-section > .quiet').trigger('click')
        await wrapper.setProps({ selectedAssetId: '', detailAsset: null })
        await flushPromises()
        expect(document.activeElement).toBe(wrapper.get(remove ? 'input[type="search"]' : '.asset-name').element)
      }
    } finally {
      wrapper.unmount()
    }
  })

  it('慢响应不能覆盖新查询，失败提示允许重试且不伪装为空目录', async () => {
    let finish!: (value: Response) => void
    const pending = new Promise<Response>(resolve => { finish = resolve })
    const fetchImpl = vi.fn<typeof fetch>().mockReturnValueOnce(pending)
      .mockResolvedValueOnce(Response.json({ detail: '服务不可用' }, { status: 503 }))
      .mockResolvedValueOnce(Response.json({ data: { items: [asset], page: 0, size: 12, hasMore: false } }))
    const wrapper = catalog(fetchImpl)
    await wrapper.get('select[aria-label="资产排序"]').setValue('OLDEST')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('服务不可用')
    expect(wrapper.text()).not.toContain('暂无内容')
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    finish(Response.json({ data: { items: [], page: 0, size: 12, hasMore: false } }))
    await flushPromises()
    expect(wrapper.get('.asset-name').text()).toContain(asset.title)
    wrapper.unmount()
  })
})
