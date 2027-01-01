import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Asset, ImportJobDetail, ImportRow, UploadJob, WorkspacePermission } from '../types/api'
import UploadsPanel from './UploadsPanel.vue'
import { scanConfigKey } from '../composables/useScanner'
import { ref } from 'vue'

const page = <T>(items: T[]) => ({ items, page: 0, size: 50, hasMore: false })

const readyJob: UploadJob = {
  id: 'job-1',
  batchId: 'batch-1',
  status: 'READY_FOR_CONFIRM',
  originalName: 'guide.txt',
  sizeBytes: 5,
  declaredMimeType: 'text/plain',
  detectedMimeType: 'text/plain',
  mimeType: 'text/plain',
  sha256: '2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824',
  fileId: 'file-1',
  fileSecurityStatus: 'NOT_SCANNED',
  duplicateFileId: null,
  duplicateAssets: [],
  failureCode: '',
  failureReason: '',
  confirmAction: null,
  resultAssetId: null,
  resultVersionId: null,
  createdBy: 'user-1',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
  lockVersion: 0,
}

const draftAsset: Asset = {
  id: 'asset-1',
  workspaceId: 'workspace-1',
  title: '已有草稿资产',
  status: 'DRAFT',
  createdAt: '2026-01-01T00:00:00Z',
}

function api(overrides: Partial<Record<keyof PlatformApi, unknown>>) {
  return {
    uploadPolicy: vi.fn(async () => ({ allowedExtensions: ['txt','pdf','png'], maxFileSizeBytes: 26214400, workspaceQuotaBytes: 10737418240, lockVersion: 0 })),
    listUploadJobs: vi.fn(async () => page([])),
    createUploadBatch: vi.fn(async () => ({ id: 'batch-1', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' })),
    uploadJob: vi.fn(),
    confirmUploadJob: vi.fn(),
    cancelUploadJob: vi.fn(),
    getUploadJob: vi.fn(),
    listUploadBatches: vi.fn(async () =>
      page([{ id: 'batch-1', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' }]),
    ),
    getUploadBatch: vi.fn(),
    cancelUploadBatch: vi.fn(),
    retryUploadJob: vi.fn(),
    createImportJob: vi.fn(),
    listImportJobs: vi.fn(async () => page([])),
    getImportJob: vi.fn(),
    confirmImportJob: vi.fn(),
    ...overrides,
  } as unknown as PlatformApi
}

function mountPanel(client: PlatformApi, permissions: WorkspacePermission[], assets: Asset[] = [draftAsset]) {
  return mount(UploadsPanel, {
    props: {
      api: client,
      workspaceId: 'workspace-1',
      assets,
      permissions,
    },
  })
}

describe('上传队列分页及历史草稿', () => {
  it('批次与创建时间筛选按空间时区跨日，夏令时歧义与反向区间不发送请求', async () => {
    const client = api({ listUploadBatches: vi.fn(async () => page([{ id: 'batch-1', createdAt: '2026-12-30T16:30:00Z' }])) })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await wrapper.setProps({ timezone: 'Asia/Shanghai' })
    await flushPromises()
    expect(wrapper.text()).toContain('2026-12-31 00:30:00 · Asia/Shanghai')
    const from = wrapper.get('[aria-label="按创建时间开始筛选"]')
    const to = wrapper.get('[aria-label="按创建时间结束筛选"]')
    const apply = wrapper.findAll('button').find(button => button.text() === '应用筛选')!
    await from.setValue('2026-12-31T00:30')
    await to.setValue('2026-12-31T00:30')
    await apply.trigger('click')
    await flushPromises()
    expect(client.listUploadJobs).toHaveBeenLastCalledWith('workspace-1', expect.objectContaining({
      createdFrom: '2026-12-30T16:30:00.000Z', createdTo: '2026-12-30T16:30:00.000Z',
    }))
    await to.setValue('2026-12-31T00:29')
    await apply.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('结束时间不能早于开始时间')
    await wrapper.setProps({ timezone: 'America/New_York' })
    await from.setValue('2026-11-01T01:30')
    await apply.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('夏令时歧义')
    expect(client.listUploadJobs).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  /** 相同文件候选来自单独的服务端查询，可能完全不在最近资产中。 */
  const old = { ...draftAsset, id: 'old', title: '旧草稿', currentVersionId: 'previous' }
  const duplicate = { ...readyJob, fileSecurityStatus: 'CLEAN' as const, duplicateAssets: [
    { assetId: old.id, title: old.title, status: old.status },
    { assetId: 'withdrawn', title: '撤回内容', status: 'WITHDRAWN' as const },
  ] }
  const permissions: WorkspacePermission[] = ['ASSET_READ','ASSET_WRITE','FILE_WRITE']

  it('明确区分开发签名、关闭调度以及真实扫描', async () => {
    const config = ref({ scanner: 'signature', processingEnabled: false })
    const wrapper = mount(UploadsPanel, { props: { workspaceId: 'workspace-1', permissions, assets: [],
      api: api({ listUploadJobs: vi.fn(async () => page([duplicate])) }) }, global: { provide: { [scanConfigKey as symbol]: config } } })
    await flushPromises()
    expect(wrapper.text()).toContain('仅完成开发测试检查')
    expect(wrapper.text()).toContain('后台扫描调度已关闭')
    expect(wrapper.text()).not.toContain('ClamAV 扫描通过')
    config.value = { scanner: 'clamav', processingEnabled: true }
    await flushPromises()
    expect(wrapper.text()).toContain('ClamAV 扫描通过')
    expect(wrapper.text()).not.toContain('开发测试检查')
    wrapper.unmount()
  })

  it('首批没有草稿也可选中旧重复候选，撤回项不可选且追加核对正式版', async () => {
    const confirmUploadJob = vi.fn().mockResolvedValue({ ...duplicate, status: 'IMPORTED', resultAssetId: old.id })
    const client = api({ listUploadJobs: vi.fn(async () => page([duplicate])), confirmUploadJob, getAsset: vi.fn(async () => old) })
    const wrapper = mountPanel(client, permissions, Array.from({ length: 50 }, (_, i) => ({ ...draftAsset, id: String(i), status: 'PUBLISHED' })))
    await flushPromises()
    const select = wrapper.get('select[aria-label="选择要关联的草稿资产"]')
    expect(select.text()).toContain(old.title)
    expect(select.text()).not.toContain('撤回内容')
    await select.setValue(old.id)
    await wrapper.get('input[aria-label="追加版本资料类型"]').setValue('guide')
    await wrapper.findAll('button').find(button => button.text() === '追加新版本')!.trigger('click')
    await flushPromises()
    expect(client.getAsset).toHaveBeenCalledExactlyOnceWith('workspace-1', old.id)
    expect(confirmUploadJob).toHaveBeenCalledExactlyOnceWith('workspace-1',readyJob.id,
      expect.objectContaining({ action: 'APPEND_VERSION', assetId: old.id, previousVersionId: 'previous' }))
    wrapper.unmount()
  })

  it('120 份资产的首屏无草稿，同名候选按标识仅关联第 101 份一次', async () => {
    const assets = Array.from({ length: 120 }, (_, i): Asset => ({
      ...draftAsset, id: 'asset-' + (i + 1), status: i < 50 ? 'PUBLISHED' : 'DRAFT',
    }))
    const job = { ...readyJob, duplicateAssets: assets.slice(99, 101).map(({ id, title, status }) => ({ assetId: id, title, status })) }
    const confirmUploadJob = vi.fn().mockResolvedValue({ ...job, status: 'IMPORTED', resultAssetId: 'asset-101' })
    const wrapper = mountPanel(api({ listUploadJobs: vi.fn(async () => page([job])), confirmUploadJob }), permissions, assets.slice(0, 50))
    await flushPromises()
    await wrapper.get('select[aria-label="选择要关联的草稿资产"]').setValue('asset-101')
    await wrapper.findAll('button').find(button => button.text() === '关联资产')!.trigger('click')
    await flushPromises()
    expect(confirmUploadJob).toHaveBeenCalledExactlyOnceWith('workspace-1', job.id, { action: 'LINK_EXISTING', assetId: 'asset-101' })
    expect(wrapper.emitted('changed')).toHaveLength(1)
    wrapper.unmount()
  })

  it('追加前补读版本期间撤权再恢复，不能沿用之前的确认', async () => {
    let finish!: (value: Asset) => void
    const getAsset = vi.fn(() => new Promise<Asset>(resolve => { finish = resolve }))
    const client = api({ listUploadJobs: vi.fn(async () => page([duplicate])), getAsset })
    const wrapper = mountPanel(client, permissions, [])
    await flushPromises()
    await wrapper.get('select[aria-label="选择要关联的草稿资产"]').setValue(old.id)
    await wrapper.get('input[aria-label="追加版本资料类型"]').setValue('guide')
    await wrapper.findAll('button').find(button => button.text() === '追加新版本')!.trigger('click')
    expect(getAsset).toHaveBeenCalledOnce()
    await wrapper.setProps({ permissions: ['ASSET_READ'] })
    await wrapper.setProps({ permissions })
    finish(old)
    await flushPromises()
    expect(client.confirmUploadJob).not.toHaveBeenCalled()
    expect(wrapper.emitted('changed')).toBeUndefined()
    wrapper.unmount()
  })

  it('按需翻页搜索旧稿并关联，写入被拒绝时保留草稿且不自动重试', async () => {
    const listAssets = vi.fn().mockResolvedValueOnce({ ...page([draftAsset]), hasMore: true }).mockResolvedValue(page([old]))
    const confirmUploadJob = vi.fn().mockRejectedValue(new Error('草稿已不可写'))
    const wrapper = mountPanel(api({ listUploadJobs: vi.fn(async () => page([readyJob])), listAssets, confirmUploadJob }), permissions, [])
    await flushPromises()
    expect(listAssets).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '搜索全部草稿')!.trigger('click')
    await flushPromises()
    await wrapper.get('.asset-picker button[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(listAssets).toHaveBeenLastCalledWith('workspace-1', 1, 6, { title: '' })
    await wrapper.get('.asset-picker .target').trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '关联资产')!.trigger('click')
    await flushPromises()
    expect(confirmUploadJob).toHaveBeenCalledExactlyOnceWith('workspace-1', readyJob.id, { action: 'LINK_EXISTING', assetId: 'old' })
    expect(wrapper.text()).toContain('草稿已不可写')
    expect(wrapper.emitted('changed')).toBeUndefined()
    wrapper.unmount()
  })

  it('任务翻页后筛选回到首页，加载更早批次保留原 CSV 目标', async () => {
    const listUploadJobs = vi.fn().mockResolvedValueOnce({ ...page([readyJob]), hasMore: true })
      .mockResolvedValue(page([{ ...readyJob, id: 'page2', originalName: '较早.txt' }]))
    const first = { id: 'batch-1', createdAt: '2026-01-01T00:00:00Z', createdBy: 'user' }
    const listUploadBatches = vi.fn().mockResolvedValueOnce({ ...page([first]), hasMore: true })
      .mockResolvedValue(page([{ ...first, id: 'older' }]))
    const wrapper = mountPanel(api({ listUploadJobs, listUploadBatches }), permissions)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '下一页任务')!.trigger('click')
    await flushPromises()
    expect(listUploadJobs).toHaveBeenLastCalledWith('workspace-1',expect.objectContaining({ page: 1, size: 50 }))
    expect(wrapper.text()).toContain('较早.txt')
    await wrapper.get('select[aria-label="按状态筛选上传任务"]').setValue('READY_FOR_CONFIRM')
    await flushPromises()
    expect(listUploadJobs).toHaveBeenLastCalledWith('workspace-1',expect.objectContaining({ page: 0, status: 'READY_FOR_CONFIRM' }))
    await wrapper.findAll('button').find(button => button.text() === '加载更早批次')!.trigger('click')
    await flushPromises()
    expect(listUploadBatches).toHaveBeenLastCalledWith('workspace-1', 1, 50)
    expect(wrapper.get('select[aria-label="按批次筛选上传任务"]').text()).toContain('older')
    expect((wrapper.get('select[aria-label="选择目标上传批次"]').element as HTMLSelectElement).value).toBe('batch-1')
    wrapper.unmount()
  })
})

describe('快速上传', () => {
  /** 真实选择入口与队列共用文件对象，校验一次提交只处理本批文件。 */
  async function quick(client: PlatformApi, names: string[], folderId?: string) {
    const wrapper = mount(UploadsPanel, { props: { api: client, workspaceId: 'workspace-1', assets: [],
      permissions: ['FILE_WRITE', 'ASSET_READ', 'ASSET_WRITE'], quick: true, folderId } })
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    Object.defineProperty(input.element, 'files', { value: names.map(name => new File(['text'], name)) })
    await input.trigger('change')
    await wrapper.get('.start-actions .primary').trigger('click')
    await flushPromises()
    return wrapper
  }

  it('当前目录归类失败也保留已成功登记的草稿，不重新上传或再次登记', async () => {
    const moveAssets = vi.fn().mockRejectedValue(new Error('文件夹已删除'))
    const uploadJob = vi.fn().mockResolvedValue(readyJob)
    const confirmUploadJob = vi.fn().mockResolvedValue({ ...readyJob, status: 'IMPORTED', resultAssetId: 'new-id' })
    const wrapper = await quick(api({ uploadJob, confirmUploadJob, moveAssets }), ['guide.txt'], 'folder-id')
    expect(moveAssets).toHaveBeenCalledExactlyOnceWith('workspace-1', ['new-id'], 'folder-id')
    expect(uploadJob).toHaveBeenCalledTimes(1)
    expect(confirmUploadJob).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('草稿已保存，归类未确认')
    expect(wrapper.emitted('changed')).toHaveLength(1)
    wrapper.unmount()
  })

  it('只为新文件建草稿，重复、隔离及风险项不自动确认，完整队列不提前加载', async () => {
    const uploadJob = vi.fn()
      .mockResolvedValueOnce({ ...readyJob, originalName: '课程.上册.txt' })
      .mockResolvedValueOnce({ ...readyJob, id: 'existing', duplicateFileId: 'known' })
      .mockResolvedValueOnce({ ...readyJob, id: 'blocked', status: 'QUARANTINED' })
      .mockResolvedValueOnce({ ...readyJob, id: 'risk', fileSecurityStatus: 'SCAN_FAILED' })
    const confirmUploadJob = vi.fn().mockResolvedValue({ ...readyJob, status: 'IMPORTED', resultAssetId: 'a' })
    const client = api({ uploadJob, confirmUploadJob })
    const wrapper = await quick(client, ['课程.上册.txt','重复.txt','隔离.txt','失败.txt'])
    expect(client.listUploadJobs).not.toHaveBeenCalled()
    expect(client.listUploadBatches).not.toHaveBeenCalled()
    expect(wrapper.find('#csv-import').exists()).toBe(false)
    expect(uploadJob).toHaveBeenCalledTimes(4)
    expect(confirmUploadJob).toHaveBeenCalledExactlyOnceWith('workspace-1', readyJob.id, { action: 'CREATE_ASSET', title: '课程.上册' })
    expect(wrapper.text()).toContain('发现重复文件')
    expect(wrapper.text()).toContain('已隔离')
    expect(wrapper.text()).toContain('核对安全状态')
    expect(wrapper.emitted('changed')).toHaveLength(1)
    await wrapper.findAll('button').find(button => button.text() === '查看内容')!.trigger('click')
    expect(wrapper.emitted('openAsset')).toEqual([['a']])
    wrapper.unmount()
  })

  it('全部上传成功后明确提示文件已保存，并允许直接查看', async () => {
    const wrapper = await quick(api({
      uploadJob: vi.fn().mockResolvedValue(readyJob),
      confirmUploadJob: vi.fn().mockResolvedValue({ ...readyJob, status: 'IMPORTED', resultAssetId: 'new' }),
    }), ['手册.txt'])
    expect(wrapper.text()).toContain('已将 1 份草稿保存到内容库')
    expect(wrapper.get('.transfer').text()).toContain('已保存到内容库')
    expect(wrapper.get('.transfer').text()).toContain('查看内容')
    wrapper.unmount()
  })

  it('取消回执先到时，迟到的预检成功不能触发自动登记', async () => {
    const uploadJob = vi.fn(async (_ws: string, _file: File, _batch: string, options: import('../types/api').UploadTransferOptions) => {
      options.onStatus?.({ ...readyJob, status: 'CANCELLED' })
      return readyJob
    })
    const client = api({ uploadJob })
    const wrapper = await quick(client, ['取消.txt'])
    expect(client.confirmUploadJob).not.toHaveBeenCalled()
    expect(wrapper.get('.transfer').text()).toContain('已取消')
    expect(wrapper.emitted('changed')).toBeUndefined()
    wrapper.unmount()
  })

  it('可以快速建档的成员选择普通预检时仍须手动确认', async () => {
    const client = api({ uploadJob: vi.fn().mockResolvedValue(readyJob) })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_READ', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    Object.defineProperty(input.element, 'files', { value: [new File(['a'], '普通.txt')] })
    await input.trigger('change')
    expect(wrapper.text()).toContain('上传并新建草稿')
    await wrapper.get('.start-actions .secondary').trigger('click')
    await flushPromises()
    expect(client.uploadJob).toHaveBeenCalledTimes(1)
    expect(client.confirmUploadJob).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('1 个待确认，0 个已登记')
    wrapper.unmount()
  })

  it('登记回执丢失只读核对，不重传文件或重建草稿，下一项继续处理', async () => {
    const uploadJob = vi.fn().mockResolvedValueOnce(readyJob).mockResolvedValueOnce({ ...readyJob, id: 'job-2' })
    const confirmUploadJob = vi.fn().mockRejectedValue(new Error('网络中断'))
    const getUploadJob = vi.fn().mockResolvedValueOnce({ ...readyJob, status: 'IMPORTED', resultAssetId: 'saved' })
      .mockResolvedValueOnce({ ...readyJob, id: 'job-2' })
    const wrapper = await quick(api({ uploadJob, confirmUploadJob, getUploadJob }), ['a.txt', 'b.txt'])
    expect(uploadJob).toHaveBeenCalledTimes(2)
    expect(confirmUploadJob).toHaveBeenCalledTimes(2)
    expect(getUploadJob).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('1 个待确认，1 个已登记')
    expect(wrapper.text()).toContain('请在上传队列核对登记结果')
    expect(wrapper.text()).not.toContain('核对并重试')
    wrapper.unmount()
  })

  it('缺少资产写入权限时只提供普通预检，晚到的回执不能跨空间创建草稿', async () => {
    let finish!: (value: UploadJob) => void
    const client = api({ uploadJob: vi.fn().mockReturnValue(new Promise(resolve => { finish = resolve })) })
    const ordinary = mountPanel(client, ['FILE_WRITE', 'ASSET_READ'])
    await flushPromises()
    const input = ordinary.get('input.file-picker')
    Object.defineProperty(input.element, 'files', { value: [new File(['a'], 'a.txt')] })
    await input.trigger('change')
    expect(ordinary.text()).not.toContain('上传并新建草稿')
    expect(ordinary.text()).toContain('开始上传并预检')
    ordinary.unmount()
    const wrapper = await quick(client, ['a.txt'])
    wrapper.unmount()
    finish(readyJob)
    await flushPromises()
    expect(client.confirmUploadJob).not.toHaveBeenCalled()
  })
})

describe('UploadsPanel', () => {
  it('confirms a ready job by creating a draft asset and reports the change', async () => {
    const imported: UploadJob = {
      ...readyJob,
      status: 'IMPORTED',
      confirmAction: 'CREATE_ASSET',
      resultAssetId: 'asset-9',
    }
    const confirmUploadJob = vi.fn(async () => imported)
    const client = api({
    listUploadJobs: vi.fn(async () => page([readyJob])),
      confirmUploadJob,
    })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()

    expect(wrapper.text()).toContain('待确认')
    expect(wrapper.text()).toContain('guide.txt')
    const createButton = wrapper.findAll('button').find((button) => button.text() === '新建资产')!
    await createButton.trigger('click')
    await flushPromises()

    expect(confirmUploadJob).toHaveBeenCalledWith('workspace-1', 'job-1', {
      action: 'CREATE_ASSET',
      title: 'guide',
    })
    expect(wrapper.text()).toContain('已确认登记')
    expect(wrapper.emitted('changed')).toHaveLength(1)
  })

  it('shows quarantine reasons and keeps failed jobs cancellable', async () => {
    const failed: UploadJob = {
      ...readyJob,
      id: 'job-2',
      status: 'FAILED',
      fileId: null,
      fileSecurityStatus: null,
      failureCode: 'UNSUPPORTED_EXTENSION',
      failureReason: '不支持的文件扩展名：exe',
    }
    const cancelled: UploadJob = { ...failed, status: 'CANCELLED' }
    const cancelUploadJob = vi.fn(async () => cancelled)
    const client = api({
    listUploadJobs: vi.fn(async () => page([failed])),
      cancelUploadJob,
    })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()

    expect(wrapper.text()).toContain('不支持的文件扩展名：exe')
    expect(wrapper.findAll('button').some((button) => button.text() === '新建资产')).toBe(false)
    await wrapper.findAll('button').find((button) => button.text() === '取消')!.trigger('click')
    await flushPromises()
    expect(cancelUploadJob).toHaveBeenCalledWith('workspace-1', 'job-2')
    expect(wrapper.text()).toContain('已取消')
  })

  it('links a ready job to an existing draft asset only after selecting it', async () => {
    const linked: UploadJob = {
      ...readyJob,
      status: 'IMPORTED',
      confirmAction: 'LINK_EXISTING',
      resultAssetId: 'asset-1',
    }
    const confirmUploadJob = vi.fn(async () => linked)
    const client = api({
    listUploadJobs: vi.fn(async () => page([readyJob])),
      confirmUploadJob,
    })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()

    const linkButton = wrapper.findAll('button').find((button) => button.text() === '关联资产')!
    expect(linkButton.attributes('disabled')).toBeDefined()
    await wrapper.get('select[aria-label="选择要关联的草稿资产"]').setValue('asset-1')
    await linkButton.trigger('click')
    await flushPromises()
    expect(confirmUploadJob).toHaveBeenCalledWith('workspace-1', 'job-1', {
      action: 'LINK_EXISTING',
      assetId: 'asset-1',
    })
  })

  it('stops uploading remaining files after the panel is unmounted', async () => {
    let resolveFirst: (job: UploadJob) => void = () => {}
    const uploadJob = vi
      .fn()
      .mockImplementationOnce(() => new Promise<UploadJob>((resolve) => { resolveFirst = resolve }))
      .mockResolvedValue({ ...readyJob, id: 'job-second' })
    const client = api({
    listUploadJobs: vi.fn(async () => page([])),
      uploadJob,
    })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    const files = [new File(['a'], 'first.txt'), new File(['b'], 'second.txt')]
    Object.defineProperty(input.element, 'files', { value: files, configurable: true })
    await input.trigger('change')
    await wrapper.findAll('button').find((button) => button.text() === '开始上传并预检')!.trigger('click')
    await flushPromises()
    wrapper.unmount()
    resolveFirst({ ...readyJob, id: 'job-first' })
    await flushPromises()
    expect(uploadJob).toHaveBeenCalledTimes(1)
  })

  it('refreshes security status for a ready job without changing its confirm actions', async () => {
    const refreshed: UploadJob = { ...readyJob, fileSecurityStatus: 'CLEAN' }
    const getUploadJob = vi.fn(async () => refreshed)
    const client = api({
    listUploadJobs: vi.fn(async () => page([{ ...readyJob, fileSecurityStatus: 'NOT_SCANNED' }])),
      getUploadJob,
    })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()
    expect(wrapper.text()).toContain('NOT_SCANNED')
    await wrapper.findAll('button').find((button) => button.text() === '刷新安全状态')!.trigger('click')
    await flushPromises()
    expect(getUploadJob).toHaveBeenCalledWith('workspace-1', 'job-1')
    expect(wrapper.text()).toContain('CLEAN')
  })

  it('uploads selected files sequentially into one batch and continues after a single failure', async () => {
    const uploaded: UploadJob = { ...readyJob, id: 'job-new', originalName: 'first.txt' }
    const uploadJob = vi
      .fn()
      .mockResolvedValueOnce(uploaded)
      .mockRejectedValueOnce(new Error('网络中断'))
    const client = api({
    listUploadJobs: vi.fn(async () => page([])),
      uploadJob,
    })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()

    const input = wrapper.get('input.file-picker')
    const files = [new File(['a'], 'first.txt', { type: 'text/plain' }), new File(['b'], 'second.txt', { type: 'text/plain' })]
    Object.defineProperty(input.element, 'files', { value: files, configurable: true })
    await input.trigger('change')
    await wrapper.findAll('button').find((button) => button.text() === '开始上传并预检')!.trigger('click')
    await flushPromises()

    expect(client.createUploadBatch).toHaveBeenCalledWith('workspace-1', expect.any(String))
    expect(uploadJob).toHaveBeenNthCalledWith(1, 'workspace-1', files[0], 'batch-1', expect.objectContaining({ onProgress: expect.any(Function), onPrepared: expect.any(Function) }))
    expect(uploadJob).toHaveBeenNthCalledWith(2, 'workspace-1', files[1], 'batch-1', expect.any(Object))
    expect(wrapper.text()).toContain('first.txt')
    expect(wrapper.text()).toContain('1 个待确认')
    expect(wrapper.text()).toContain('second.txt')
    expect(wrapper.text()).toContain('网络中断')
  })

  it('filters upload jobs, shows batch detail and cancels the selected batch', async () => {
    const failed: UploadJob = {
      ...readyJob,
      id: 'job-2',
      status: 'FAILED',
      fileId: null,
      fileSecurityStatus: null,
      failureCode: 'EMPTY_FILE',
      failureReason: '文件内容不能为空',
    }
    const listUploadJobs = vi.fn(async () => page([readyJob, failed]))
    const getUploadBatch = vi.fn(async () => ({
      id: 'batch-1',
      createdBy: 'user-1',
      createdAt: '2026-01-01T00:00:00Z',
      totalJobs: 2,
      readyCount: 1,
      importedCount: 0,
      failedCount: 1,
      quarantinedCount: 0,
      cancelledCount: 0,
    }))
    const cancelUploadBatch = vi.fn(async () => ({
      batchId: 'batch-1',
      totalJobs: 2,
      cancelledCount: 2,
      importedKeptCount: 0,
      alreadyCancelledCount: 0,
    }))
    const client = api({ listUploadJobs, getUploadBatch, cancelUploadBatch })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()

    await wrapper.get('select[aria-label="按批次筛选上传任务"]').setValue('batch-1')
    await wrapper.get('input[aria-label="按文件类型筛选上传任务"]').setValue('txt')
    await wrapper.get('input[aria-label="按失败原因筛选上传任务"]').setValue('empty_file')
    await wrapper.findAll('button').find((button) => button.text() === '应用筛选')!.trigger('click')
    await flushPromises()

    expect(listUploadJobs).toHaveBeenLastCalledWith(
      'workspace-1',
      expect.objectContaining({
        batchId: 'batch-1',
        extension: 'txt',
        failureCode: 'empty_file',
      }),
    )
    expect(getUploadBatch).toHaveBeenCalledWith('workspace-1', 'batch-1')
    expect(wrapper.text()).toContain('共 2 个任务')
    expect(wrapper.text()).toContain('待确认 1')
    expect(wrapper.text()).toContain('失败 1')
    await wrapper.findAll('button').find((button) => button.text() === '取消批次')!.trigger('click')
    await flushPromises()

    expect(cancelUploadBatch).toHaveBeenCalledWith('workspace-1', 'batch-1')
    expect(wrapper.text()).toContain('已取消 2 个任务')
    expect(wrapper.text()).toContain('保留 0 个已登记任务')
    expect(wrapper.text()).not.toContain('已入库')
  })

  it('retries a failed job with a replacement file and shows retry linkage', async () => {
    const failed: UploadJob = {
      ...readyJob,
      id: 'job-2',
      status: 'FAILED',
      fileId: null,
      fileSecurityStatus: null,
      failureCode: 'EMPTY_FILE',
      failureReason: '文件内容不能为空',
    }
    const retried: UploadJob = {
      ...readyJob,
      id: 'job-3',
      status: 'READY_FOR_CONFIRM',
      retryOfJobId: 'job-2',
      originalName: failed.originalName,
    }
    const retryUploadJob = vi.fn(async () => retried)
    const listUploadJobs = vi
      .fn()
      .mockResolvedValueOnce(page([failed]))
      .mockResolvedValue(page([retried, failed]))
    const client = api({
      listUploadJobs,
      retryUploadJob,
    })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()

    const retryInput = wrapper.get('input.retry-file-input')
    const replacement = new File(['fixed'], 'fixed.txt', { type: 'text/plain' })
    Object.defineProperty(retryInput.element, 'files', { value: [replacement], configurable: true })
    await retryInput.trigger('change')
    await wrapper.findAll('button').find((button) => button.text() === '重试失败项')!.trigger('click')
    await flushPromises()

    expect(retryUploadJob).toHaveBeenCalledWith('workspace-1', 'job-2', replacement, expect.objectContaining({ batchId: 'batch-1' }))
    expect(wrapper.text()).toContain('重试预检通过')
    expect(wrapper.text()).toContain('重试自 job-2')
  })

  it('previews CSV mapping and confirms chosen actions with per-row decisions', async () => {
    const preview = importDetail('PREVIEW')
    const confirmed = importDetail('CONFIRMED')
    const createImportJob = vi.fn(async () => preview)
    const confirmImportJob = vi.fn(async () => confirmed)
    const client = api({ createImportJob, confirmImportJob })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()

    const csvInput = wrapper.get('input.csv-file-input')
    const csv = new File(['external_key,title\nIMP-001,新资产'], 'import.csv', { type: 'text/csv' })
    Object.defineProperty(csvInput.element, 'files', { value: [csv], configurable: true })
    await csvInput.trigger('change')
    await wrapper.get('input[aria-label="映射字段 title"]').setValue('标题')
    await wrapper.findAll('button').find((button) => button.text() === '解析 CSV 预览')!.trigger('click')
    await flushPromises()

    expect(createImportJob).toHaveBeenCalledWith('workspace-1', 'batch-1', csv, { title: '标题' }, expect.any(String))
    expect(wrapper.text()).toContain('建议新建资产')
    expect(wrapper.text()).toContain('建议关联重复')
    expect(wrapper.text()).toContain('已有草稿资产')
    expect(wrapper.text()).toContain('未匹配到本批次文件')
    expect(wrapper.text()).toContain('失败行不写入')
    expect(wrapper.text()).toContain('已发布资产')
    const targetOptions = wrapper.get('select[aria-label="第 3 行目标资产"]').text()
    expect(targetOptions).toContain('已有草稿资产')
    expect(targetOptions).not.toContain('已发布资产')

    await wrapper.findAll('button').find((button) => button.text() === '确认导入')!.trigger('click')
    await flushPromises()

    expect(confirmImportJob).toHaveBeenCalledWith('workspace-1', 'import-1', {
      decisions: [
        { rowNo: 2, action: 'CREATE_ASSET' },
        { rowNo: 3, action: 'LINK_EXISTING', assetId: 'asset-1' },
      ],
    })
    expect(wrapper.text()).toContain('已新建')
    expect(wrapper.text()).toContain('已关联')
    expect(wrapper.text()).toContain('导入完成')
    expect(wrapper.emitted('changed')).toHaveLength(1)
  })

  it('shows pending evidence reasons and keeps failed rows non-writable', async () => {
    const pendingRow: ImportRow = {
      ...baseImportRow,
      suggestedResult: 'PENDING_EVIDENCE',
      suggestedAction: 'CREATE_ASSET',
      missingEvidence: ['source_label', 'license_ref'],
    }
    const preview: ImportJobDetail = {
      ...importDetail('PREVIEW'),
      totalRows: 2,
      rows: [pendingRow, failedImportRow],
    }
    const confirmed: ImportJobDetail = {
      ...preview,
      status: 'CONFIRMED',
      pendingEvidenceCount: 1,
      failedCount: 1,
      confirmedBy: 'user-1',
      confirmedAt: '2026-01-01T00:10:00Z',
      lockVersion: 1,
      rows: [
        {
          ...pendingRow,
          chosenAction: 'CREATE_ASSET',
          resultStatus: 'PENDING_EVIDENCE',
          resultCode: 'PENDING_EVIDENCE',
          resultMessage: '已创建草稿资产与草稿版本，待补来源或许可证据',
          resultAssetId: 'asset-5',
        },
        {
          ...failedImportRow,
          resultStatus: 'FAILED',
          resultCode: 'FILE_NOT_FOUND',
          resultMessage: '未匹配到本批次文件',
        },
      ],
    }
    const createImportJob = vi.fn(async () => preview)
    const confirmImportJob = vi.fn(async () => confirmed)
    const client = api({ createImportJob, confirmImportJob })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()

    const csvInput = wrapper.get('input.csv-file-input')
    Object.defineProperty(csvInput.element, 'files', {
      value: [new File(['title'], 'import.csv', { type: 'text/csv' })],
      configurable: true,
    })
    await csvInput.trigger('change')
    await wrapper.findAll('button').find((button) => button.text() === '解析 CSV 预览')!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('待补证据')
    expect(wrapper.text()).toContain('缺少证据：source_label、license_ref')
    expect(wrapper.text()).toContain('失败行不写入')
    await wrapper.findAll('button').find((button) => button.text() === '确认导入')!.trigger('click')
    await flushPromises()

    expect(confirmImportJob).toHaveBeenCalledWith('workspace-1', 'import-1', {
      decisions: [{ rowNo: 2, action: 'CREATE_ASSET' }],
    })
    expect(wrapper.text()).toContain('已创建草稿资产与草稿版本，待补来源或许可证据')
  })
  it('shows byte progress and cancels only the current transfer', async () => {
    const cancelled = { ...readyJob, status: 'CANCELLED' as const }
    const cancelUploadJob = vi.fn(async () => cancelled)
    const uploadJob = vi.fn((_workspace: string, _file: File, _batch: string, options: import('../types/api').UploadTransferOptions) =>
      new Promise<UploadJob>((_resolve, reject) => {
        options.onPrepared?.({ ...readyJob, status: 'UPLOADING' })
        options.onProgress?.(5, 10)
        options.signal?.addEventListener('abort', () => reject(new DOMException('取消', 'AbortError')), { once: true })
      }))
    const wrapper = mountPanel(api({ uploadJob, cancelUploadJob }), ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    Object.defineProperty(input.element, 'files', { value: [new File(['hello'], 'guide.txt')], configurable: true })
    await input.trigger('change')
    await wrapper.findAll('button').find(button => button.text() === '开始上传并预检')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('50%')
    await wrapper.findAll('button').find(button => button.text() === '取消该文件')!.trigger('click')
    await flushPromises()
    expect(cancelUploadJob).toHaveBeenCalledWith('workspace-1', 'job-1')
    expect(wrapper.text()).toContain('已取消')
    expect(uploadJob).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('creates a separate draft version from a ready file without bypassing missing license evidence', async () => {
    const confirmUploadJob = vi.fn(async () => ({ ...readyJob, status: 'IMPORTED', resultAssetId: 'asset-1', resultVersionId: 'version-2' }))
    const wrapper = mountPanel(api({ listUploadJobs: vi.fn(async () => page([readyJob])), confirmUploadJob }), ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    await wrapper.get('select[aria-label="选择要关联的草稿资产"]').setValue('asset-1')
    await wrapper.get('input[aria-label="追加版本资料类型"]').setValue('guide')
    await wrapper.findAll('button').find(button => button.text() === '追加新版本')!.trigger('click')
    await flushPromises()
    expect(confirmUploadJob).toHaveBeenCalledWith('workspace-1', 'job-1', expect.objectContaining({
      action: 'APPEND_VERSION', assetId: 'asset-1',
      content: expect.objectContaining({ typeCode: 'guide', fileIds: ['file-1'], sourceLicense: expect.objectContaining({ evidence: '', purposes: [] }) }),
    }))
    wrapper.unmount()
  })

  it('分片暂停只打断本次请求，同页继续沿用原批次与准备键，下一项只传一次', async () => {
    const sending = { ...readyJob, status: 'UPLOADING' as const, receivedPartBytes: 4194304, declaredSizeBytes: 8388608 }
    const uploadJob = vi.fn().mockImplementationOnce((_workspace, _file, _batch, options) => new Promise((_, reject) => {
      options.onPrepared(sending)
      options.onPartStage('SENDING', 4194304)
      options.onProgress(5200000, 8388608)
      options.signal.addEventListener('abort', () => reject(new DOMException('暂停', 'AbortError')))
    })).mockResolvedValueOnce({ ...readyJob, lockVersion: 1 }).mockResolvedValueOnce({ ...readyJob, id: 'other' })
    const client = api({ uploadJob })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    const files = [new File([new Uint8Array(8388608)], 'guide.txt'), new File(['end'], 'other.txt')]
    Object.defineProperty(input.element, 'files', { value: files, configurable: true })
    await input.trigger('change')
    await wrapper.findAll('button').find(button => button.text() === '开始上传并预检')!.trigger('click')
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '暂停上传')!.trigger('click')
    await flushPromises()
    expect(uploadJob).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.transfer').text()).toContain('已暂停50%')
    await wrapper.findAll('button').find(button => button.text() === '继续队列')!.trigger('click')
    await flushPromises()
    expect(client.cancelUploadJob).not.toHaveBeenCalled()
    expect(client.createUploadBatch).toHaveBeenCalledTimes(1)
    expect(uploadJob).toHaveBeenCalledTimes(3)
    expect(uploadJob.mock.calls[1][3].prepareKey).toBe(uploadJob.mock.calls[0][3].prepareKey)
    expect(uploadJob).toHaveBeenLastCalledWith('workspace-1', files[1], 'batch-1', expect.any(Object))
    wrapper.unmount()
  })

  it('pauses after the current file and skips a cancelled queued item on resume', async () => {
    let resolveFirst: (value: UploadJob) => void = () => {}
    const uploadJob = vi.fn()
      .mockImplementationOnce(() => new Promise<UploadJob>(resolve => { resolveFirst = resolve }))
      .mockResolvedValue({ ...readyJob, id: 'third' })
    const wrapper = mountPanel(api({ uploadJob }), ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    const files = ['first.txt', 'second.txt', 'third.txt'].map(name => new File(['x'], name))
    Object.defineProperty(input.element, 'files', { value: files, configurable: true })
    await input.trigger('change')
    await wrapper.findAll('button').find(button => button.text() === '开始上传并预检')!.trigger('click')
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '暂停队列')!.trigger('click')
    resolveFirst(readyJob)
    await flushPromises()
    expect(uploadJob).toHaveBeenCalledTimes(1)
    const queuedRow = wrapper.findAll('tr').find(row => row.text().includes('second.txt'))!
    await queuedRow.get('button').trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '继续队列')!.trigger('click')
    await flushPromises()
    expect(uploadJob).toHaveBeenCalledTimes(2)
    expect(uploadJob).toHaveBeenLastCalledWith('workspace-1', files[2], 'batch-1', expect.any(Object))
    wrapper.unmount()
  })

  it('preserves paused queue items when a different failed task can be retried', async () => {
    let finish: (job: UploadJob) => void = () => {}
    const failed = { ...readyJob, id: 'failed-job', status: 'FAILED' as const }
    const uploadJob = vi.fn().mockImplementationOnce(() => new Promise<UploadJob>(resolve => { finish = resolve }))
      .mockResolvedValue({ ...readyJob, id: 'second-job' })
    const retryUploadJob = vi.fn()
    const wrapper = mountPanel(api({ uploadJob, retryUploadJob, listUploadJobs: vi.fn(async () => page([failed])) }), ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    const files = ['first.txt', 'second.txt'].map(name => new File(['x'], name))
    Object.defineProperty(input.element, 'files', { value: files, configurable: true })
    await input.trigger('change')
    const replacement = wrapper.get('input.retry-file-input')
    Object.defineProperty(replacement.element, 'files', { value: [new File(['x'], 'retry.txt')], configurable: true })
    await replacement.trigger('change')
    await wrapper.findAll('button').find(button => button.text() === '开始上传并预检')!.trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '暂停队列')!.trigger('click')
    finish(readyJob)
    await flushPromises()
    const retry = wrapper.findAll('button').find(button => button.text() === '重试失败项')!
    expect(retry.attributes('disabled')).toBeDefined()
    await retry.trigger('click')
    expect(retryUploadJob).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '继续队列')!.trigger('click')
    await flushPromises()
    expect(uploadJob).toHaveBeenLastCalledWith('workspace-1', files[1], 'batch-1', expect.any(Object))
    wrapper.unmount()
  })

  it('keeps transmission busy when cancelling a different persistent upload task', async () => {
    let finish: (job: UploadJob) => void = () => {}
    const other = { ...readyJob, id: 'other', originalName: 'other.txt', status: 'UPLOADING' as const }
    const uploadJob = vi.fn((_ws: string, _file: File, _batch: string, options: import('../types/api').UploadTransferOptions) =>
      new Promise<UploadJob>(resolve => { finish = resolve; options.onPrepared?.({ ...readyJob, status: 'UPLOADING' }) }))
    const client = api({
      uploadJob, listUploadJobs: vi.fn(async () => page([other])),
      cancelUploadJob: vi.fn(async () => ({ ...other, status: 'CANCELLED', lockVersion: 1 })),
    })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    Object.defineProperty(input.element, 'files', { value: [new File(['x'], 'active.txt')], configurable: true })
    await input.trigger('change')
    const start = wrapper.findAll('button').find(button => button.text() === '开始上传并预检')!
    await start.trigger('click')
    await flushPromises()
    const row = wrapper.findAll('tr').find(row => row.text().includes('other.txt'))!
    await row.findAll('button').find(button => button.text() === '取消上传')!.trigger('click')
    await flushPromises()
    expect(start.attributes('disabled')).toBeDefined()
    expect(uploadJob).toHaveBeenCalledTimes(1)
    finish(readyJob)
    await flushPromises()
    wrapper.unmount()
  })

  it('does not revive a skipped upload when a stale list response arrives', async () => {
    let finish: (result: ReturnType<typeof page<UploadJob>>) => void = () => {}
    const listUploadJobs = vi.fn().mockResolvedValueOnce(page([readyJob]))
      .mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    let confirm: (job: UploadJob) => void = () => {}
    const client = api({ listUploadJobs, confirmUploadJob: vi.fn(() => new Promise<UploadJob>(resolve => { confirm = resolve })) })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '跳过')!.trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '刷新队列')!.trigger('click')
    confirm({ ...readyJob, status: 'CANCELLED', lockVersion: 1 })
    await flushPromises()
    finish(page([readyJob]))
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '新建资产')).toBe(false)
    expect(wrapper.text()).toContain('已取消')
    wrapper.unmount()
  })

  it('settles a failed replacement transfer instead of leaving its progress row uploading', async () => {
    const failed = { ...readyJob, status: 'FAILED' as const, failureCode: 'EMPTY_FILE', failureReason: '空文件' }
    const client = api({ listUploadJobs: vi.fn(async () => page([failed])), retryUploadJob: vi.fn(async () => { throw new Error('network failed') }) })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.retry-file-input')
    Object.defineProperty(input.element, 'files', { value: [new File(['x'], 'replacement.txt')], configurable: true })
    await input.trigger('change')
    await wrapper.findAll('button').find(button => button.text() === '重试失败项')!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '取消该文件')).toBe(false)
    expect(wrapper.text()).toContain('network failed')
    wrapper.unmount()
  })

})

const baseImportRow: ImportRow = {
  id: 'row-2',
  rowNo: 2,
  externalKey: 'IMP-001',
  rawData: { title: '新资产' },
  title: '新资产',
  typeCode: 'guide',
  fileKey: 'new.txt',
  scenarioCode: 'internal',
  tags: ['topic.a'],
  sourceLabel: '自制',
  licenseRef: 'LIC-001',
  validFrom: '2027-04-01',
  validTo: '2027-04-30',
  validFromAt: null,
  validUntilAt: null,
  fileMatched: true,
  uploadJobId: 'job-1',
  fileId: 'file-1',
  matchedFileName: 'new.txt',
  duplicateCandidates: [],
  missingFields: [],
  missingEvidence: [],
  validationCode: '',
  validationMessage: '',
  suggestedAction: 'CREATE_ASSET',
  suggestedResult: 'CREATE_ASSET',
  suggestedAssetId: null,
  plannedWrites: ['ASSET', 'ASSET_VERSION', 'FILE_LINK'],
  chosenAction: null,
  targetAssetId: null,
  previousVersionId: null,
  resultStatus: 'PENDING',
  resultCode: '',
  resultMessage: '',
  resultAssetId: null,
  resultVersionId: null,
  resultFileId: null,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
}

const linkImportRow: ImportRow = {
  ...baseImportRow,
  id: 'row-3',
  rowNo: 3,
  externalKey: 'IMP-002',
  title: '重复关联',
  fileKey: 'dup.txt',
  matchedFileName: 'dup.txt',
  duplicateCandidates: [
    { assetId: 'asset-1', title: '已有草稿资产', status: 'DRAFT', reason: 'DUPLICATE_CONTENT' },
    { assetId: 'asset-published', title: '已发布资产', status: 'PUBLISHED', reason: 'DUPLICATE_CONTENT' },
  ],
  suggestedAction: 'LINK_EXISTING',
  suggestedResult: 'LINK_EXISTING',
  suggestedAssetId: 'asset-1',
  plannedWrites: ['FILE_LINK'],
}

const failedImportRow: ImportRow = {
  ...baseImportRow,
  id: 'row-4',
  rowNo: 4,
  externalKey: 'IMP-003',
  title: '缺失文件',
  fileKey: 'ghost.txt',
  matchedFileName: '',
  fileMatched: false,
  uploadJobId: null,
  fileId: null,
  validationCode: 'FILE_NOT_FOUND',
  validationMessage: '未匹配到本批次文件',
  suggestedAction: null,
  suggestedResult: 'FAILED',
  suggestedAssetId: null,
  plannedWrites: [],
}

function importDetail(status: ImportJobDetail['status']): ImportJobDetail {
  const confirmed = status === 'CONFIRMED'
  return {
    id: 'import-1',
    batchId: 'batch-1',
    status,
    originalName: 'import.csv',
    sourceSizeBytes: 100,
    sourceSha256: 'a'.repeat(64),
    headers: ['external_key', 'title', 'type_code', 'file_key', 'scenario_code', 'tags', 'source_label', 'license_ref', 'valid_from', 'valid_to'],
    mapping: { title: 'title' },
    totalRows: 3,
    createdCount: confirmed ? 1 : 0,
    appendedCount: 0,
    linkedCount: confirmed ? 1 : 0,
    skippedCount: 0,
    pendingEvidenceCount: 0,
    failedCount: confirmed ? 1 : 0,
    createdBy: 'user-1',
    createdAt: '2026-01-01T00:00:00Z',
    confirmedBy: confirmed ? 'user-1' : null,
    confirmedAt: confirmed ? '2026-01-01T00:10:00Z' : null,
    updatedAt: confirmed ? '2026-01-01T00:10:00Z' : '2026-01-01T00:00:00Z',
    lockVersion: confirmed ? 1 : 0,
    rows: confirmed
      ? [
          {
            ...baseImportRow,
            chosenAction: 'CREATE_ASSET',
            resultStatus: 'CREATED',
            resultCode: 'CREATED',
            resultMessage: '已创建草稿资产与草稿版本',
            resultAssetId: 'asset-9',
            resultVersionId: 'version-9',
            resultFileId: 'file-1',
          },
          {
            ...linkImportRow,
            chosenAction: 'LINK_EXISTING',
            resultStatus: 'LINKED',
            resultCode: 'LINKED',
            resultMessage: '已关联到已有草稿资产',
            resultAssetId: 'asset-1',
            resultFileId: 'file-1',
          },
          {
            ...failedImportRow,
            resultStatus: 'FAILED',
            resultCode: 'FILE_NOT_FOUND',
            resultMessage: '未匹配到本批次文件',
          },
        ]
      : [baseImportRow, linkImportRow, failedImportRow],
  }
}


describe('creation command recovery', () => {
  it('preserves a batch command across a manual retry after a lost result', async () => {
    const createUploadBatch = vi.fn().mockRejectedValueOnce(new Error('响应未知'))
      .mockResolvedValueOnce({ id: 'batch-original', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' })
    const client = api({ createUploadBatch, uploadJob: vi.fn(async () => readyJob) })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.file-picker')
    Object.defineProperty(input.element, 'files', { value: [new File(['x'], 'x.txt')], configurable: true })
    await input.trigger('change')
    const start = wrapper.findAll('button').find(button => button.text() === '开始上传并预检')!
    await start.trigger('click'); await flushPromises()
    expect(wrapper.text()).toContain('响应未知')
    await start.trigger('click'); await flushPromises()
    expect(createUploadBatch).toHaveBeenCalledTimes(2)
    expect(createUploadBatch.mock.calls[1]![1]).toBe(createUploadBatch.mock.calls[0]![1])
    wrapper.unmount()
  })
  it('preserves a CSV command on manual retry and changes the key when mapping changes', async () => {
    const createImportJob = vi.fn().mockRejectedValue(new Error('预览响应未知'))
    const wrapper = mountPanel(api({ createImportJob }), ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const input = wrapper.get('input.csv-file-input')
    Object.defineProperty(input.element, 'files', { value: [new File(['title\n草稿'], 'data.csv')], configurable: true })
    await input.trigger('change')
    const preview = wrapper.findAll('button').find(button => button.text() === '解析 CSV 预览')!
    await preview.trigger('click'); await flushPromises()
    await preview.trigger('click'); await flushPromises()
    expect(createImportJob.mock.calls[1]![4]).toBe(createImportJob.mock.calls[0]![4])
    await wrapper.get('input[aria-label="映射字段 title"]').setValue('标题')
    await preview.trigger('click'); await flushPromises()
    expect(createImportJob.mock.calls[2]![4]).not.toBe(createImportJob.mock.calls[0]![4])
    wrapper.unmount()
  })
})


describe('CSV preview identity and stale responses', () => {
  /** 在真实选择器中选定文件，所有预览回归从相同输入开始。 */
  async function chooseCsv(wrapper: ReturnType<typeof mountPanel>, name = 'data.csv') {
    const input = wrapper.get('input.csv-file-input')
    Object.defineProperty(input.element, 'files', { value: [new File(['title\n草稿'], name)], configurable: true })
    await input.trigger('change')
  }
  it.each(['file', 'batch', 'mapping'])('invalidates an existing preview when %s changes', async change => {
    const confirmImportJob = vi.fn()
    const batches = [{ id: 'batch-1', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' },
      { id: 'batch-2', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' }]
    const wrapper = mountPanel(api({ createImportJob: vi.fn(async () => importDetail('PREVIEW')), confirmImportJob,
      listUploadBatches: vi.fn(async () => page(batches)) }), ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises(); await chooseCsv(wrapper)
    await wrapper.findAll('button').find(button => button.text() === '解析 CSV 预览')!.trigger('click'); await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '确认导入')).toBe(true)
    if (change === 'file') await chooseCsv(wrapper, 'different.csv')
    if (change === 'batch') await wrapper.get('select[aria-label="选择目标上传批次"]').setValue('batch-2')
    if (change === 'mapping') await wrapper.get('input[aria-label="映射字段 title"]').setValue('新列')
    expect(wrapper.findAll('h3').some(title => title.text().includes('导入任务'))).toBe(false)
    expect(wrapper.findAll('button').some(button => button.text() === '确认导入')).toBe(false)
    expect(confirmImportJob).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('discards a late preview when refreshed batches changed the target while parsing', async () => {
    let finish!: (value: ImportJobDetail) => void
    const listUploadBatches = vi.fn().mockResolvedValueOnce(page([{ id: 'batch-1', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' }]))
      .mockResolvedValueOnce(page([{ id: 'batch-2', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' }]))
    const wrapper = mountPanel(api({ listUploadBatches, createImportJob: vi.fn(() => new Promise<ImportJobDetail>(resolve => { finish = resolve })) }), ['FILE_WRITE'])
    await flushPromises(); await chooseCsv(wrapper)
    await wrapper.findAll('button').find(button => button.text() === '解析 CSV 预览')!.trigger('click')
    expect(wrapper.get('input.csv-file-input').attributes('disabled')).toBeDefined()
    expect(wrapper.get('select[aria-label="选择目标上传批次"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('input[aria-label="映射字段 title"]').attributes('disabled')).toBeDefined()
    await wrapper.findAll('button').find(button => button.text() === '刷新批次')!.trigger('click'); await flushPromises()
    finish(importDetail('PREVIEW')); await flushPromises()
    expect(wrapper.findAll('h3').some(title => title.text().includes('导入任务'))).toBe(false)
    expect(wrapper.findAll('button').some(button => button.text() === '确认导入')).toBe(false)
    expect((wrapper.get('select[aria-label="选择目标上传批次"]').element as HTMLSelectElement).value).toBe('batch-2')
    wrapper.unmount()
  })
  it('does not revive an old preview after write permission is removed and granted again', async () => {
    let finish!: (value: ImportJobDetail) => void
    const wrapper = mountPanel(api({ createImportJob: vi.fn(() => new Promise<ImportJobDetail>(resolve => { finish = resolve })) }), ['FILE_WRITE'])
    await flushPromises(); await chooseCsv(wrapper)
    await wrapper.findAll('button').find(button => button.text() === '解析 CSV 预览')!.trigger('click')
    await wrapper.setProps({ permissions: [] })
    finish(importDetail('PREVIEW')); await flushPromises()
    await wrapper.setProps({ permissions: ['FILE_WRITE'] })
    expect(wrapper.findAll('button').some(button => button.text() === '确认导入')).toBe(false)
    wrapper.unmount()
  })
  it('shows an already confirmed replay as the original result without inviting another confirmation', async () => {
    const wrapper = mountPanel(api({ createImportJob: vi.fn(async () => importDetail('CONFIRMED')) }), ['FILE_WRITE'])
    await flushPromises(); await chooseCsv(wrapper)
    await wrapper.findAll('button').find(button => button.text() === '解析 CSV 预览')!.trigger('click'); await flushPromises()
    expect(wrapper.text()).toContain('已取回原任务的确认结果')
    expect(wrapper.text()).not.toContain('请核对逐行建议后确认导入')
    expect(wrapper.findAll('button').some(button => button.text() === '确认导入')).toBe(false)
    wrapper.unmount()
  })
})

describe('导入错误明细下载', () => {
  it('历史记录按需读取，下载失败只重试读取，不确认或重传文件', async () => {
    const client = api({
      listImportJobs: vi.fn(async () => page([importDetail('CONFIRMED')])),
      downloadImportErrors: vi.fn().mockRejectedValue(new Error('任务已不可见')),
    })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()
    expect(client.listImportJobs).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '查看导入历史')!.trigger('click')
    await flushPromises()
    await wrapper.get('[aria-label="导入历史"] tbody button').trigger('click')
    await flushPromises()
    expect(client.downloadImportErrors).toHaveBeenCalledWith('workspace-1', 'import-1')
    expect(wrapper.text()).toContain('任务已不可见')
    expect(client.createImportJob).not.toHaveBeenCalled()
    expect(client.confirmImportJob).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('撤权后重新授权也不展示旧的导入历史响应', async () => {
    let finish!: (result: ReturnType<typeof page<ImportJobDetail>>) => void
    const client = api({ listImportJobs: vi.fn(() => new Promise(resolve => { finish = resolve })) })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '查看导入历史')!.trigger('click')
    await wrapper.setProps({ permissions: [] })
    await wrapper.setProps({ permissions: ['FILE_WRITE'] })
    finish(page([importDetail('CONFIRMED')]))
    await flushPromises()
    expect(wrapper.text()).not.toContain('import.csv')
    wrapper.unmount()
  })
})

describe('上传选择与异常恢复', () => {
  /** 通过拖放入口提交本地文件，避免直接修改组件状态。 */
  async function drop(wrapper: ReturnType<typeof mountPanel>, files: File[], csv = false) {
    await wrapper.get(csv ? '#csv-import .upload-drop' : '.upload-start .upload-drop').trigger('drop', { dataTransfer: { files } })
  }

  it('追加和移除文件，提示空文件及策略限制，选择本身不发送文件', async () => {
    const client = api({})
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()
    const file = new File(['a'], '笔记.TXT')
    await drop(wrapper, [file])
    await drop(wrapper, [file, new File([], '空白.txt'), new File(['b'], '软件.exe')])
    expect(wrapper.get('.selection-summary').text()).toContain('已选择 3 个文件')
    expect(wrapper.text()).toContain('文件为空')
    expect(wrapper.text()).toContain('此空间不支持该扩展名')
    await wrapper.get('[aria-label="移除 空白.txt"]').trigger('click')
    expect(wrapper.get('.selection-summary').text()).toContain('已选择 2 个文件')
    await wrapper.get('.selection-summary button').trigger('click')
    expect(wrapper.find('.selection-summary').exists()).toBe(false)
    expect(client.createUploadBatch).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('传输达到 100% 后继续等待预检，忙碌时拖入文件不覆盖队列', async () => {
    let finish!: (job: UploadJob) => void
    const uploadJob = vi.fn((_ws: string, _file: File, _batch: string, options: import('../types/api').UploadTransferOptions) =>
      new Promise<UploadJob>(resolve => {
        finish = resolve
        options.onPrepared?.({ ...readyJob, status: 'UPLOADING' })
        options.onProgress?.(100, 100)
      }))
    const wrapper = mountPanel(api({ uploadJob }), ['FILE_WRITE'])
    await flushPromises()
    await drop(wrapper, [new File(['a'], '当前.txt')])
    await wrapper.get('.start-actions button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.transfer progress').attributes('value')).toBe('100')
    expect(wrapper.get('.transfer [aria-label="取消该文件，第 1 项 当前.txt"]').text()).toBe('取消该文件')
    expect(wrapper.get('.transfer').text()).toContain('等待预检结果')
    await drop(wrapper, [new File(['b'], '迟到.txt')])
    expect(wrapper.text()).not.toContain('迟到.txt')
    finish(readyJob)
    await flushPromises()
    expect(wrapper.get('.transfer').text()).toContain('预检通过')
    wrapper.unmount()
  })

  it('准备请求无回执时只重试异常项并复用准备键和批次', async () => {
    const uploadJob = vi.fn().mockRejectedValueOnce(new TypeError('断网')).mockResolvedValue(readyJob)
    const client = api({ uploadJob })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()
    const files = [new File(['a'], '重试.txt'), new File(['b'], '成功.txt')]
    await drop(wrapper, files)
    await wrapper.get('.start-actions button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.transfer .secondary').attributes('aria-label')).toBe('核对并重试，第 1 项 重试.txt')
    await wrapper.get('.transfer .secondary').trigger('click')
    await flushPromises()
    expect(uploadJob).toHaveBeenCalledTimes(3)
    expect(uploadJob.mock.calls[0]![3].prepareKey).toBeTruthy()
    expect(uploadJob.mock.calls[2]![3].prepareKey).toEqual(uploadJob.mock.calls[0]![3].prepareKey)
    expect(uploadJob.mock.calls[2]![1]).toBe(files[0])
    expect(uploadJob.mock.calls[2]![2]).toBe('batch-1')
    expect(client.createUploadBatch).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it.each(['READY_FOR_CONFIRM', 'FAILED', 'QUARANTINED'] as const)('重试前核对 %s，只为失败项创建关联重试', async status => {
    const uploadJob = vi.fn(async (_ws: string, _file: File, _batch: string, options: import('../types/api').UploadTransferOptions) => {
      options.onPrepared?.({ ...readyJob, status: 'UPLOADING' })
      throw new Error('传输响应丢失')
    })
    const client = api({
      uploadJob, getUploadJob: vi.fn(async () => ({ ...readyJob, status })),
      retryUploadJob: vi.fn(async () => ({ ...readyJob, id: 'replacement' })),
    })
    const wrapper = mountPanel(client, ['FILE_WRITE'])
    await flushPromises()
    const original = new File(['one'], 'guide.txt')
    await drop(wrapper, [original])
    await wrapper.get('.start-actions button').trigger('click')
    await flushPromises()
    await wrapper.get('.transfer .secondary').trigger('click')
    await flushPromises()
    expect(client.getUploadJob).toHaveBeenCalledWith('workspace-1', readyJob.id)
    expect(uploadJob).toHaveBeenCalledTimes(1)
    if (status === 'FAILED') {
      expect(client.retryUploadJob).toHaveBeenCalledWith('workspace-1', readyJob.id, original, expect.objectContaining({ batchId: 'batch-1' }))
    } else {
      expect(client.retryUploadJob).not.toHaveBeenCalled()
      expect(wrapper.get('.transfer').text()).toContain(status === 'QUARANTINED' ? '已隔离' : '预检通过')
    }
    wrapper.unmount()
  })

  it('拒绝多份 CSV，筛选问题行时确认仍包含隐藏的正常行', async () => {
    const client = api({ createImportJob: vi.fn(async () => importDetail('PREVIEW')),
      confirmImportJob: vi.fn(async () => importDetail('CONFIRMED')) })
    const wrapper = mountPanel(client, ['FILE_WRITE', 'ASSET_WRITE'])
    await flushPromises()
    const file = new File(['title'], '导入.CSV')
    await drop(wrapper, [file, file], true)
    expect(wrapper.get('#csv-import [role="alert"]').text()).toContain('一份非空')
    expect(wrapper.get('.csv-target button').attributes('disabled')).toBeDefined()
    await drop(wrapper, [file], true)
    await wrapper.get('.csv-target button').trigger('click')
    await flushPromises()
    await wrapper.get('.problem-toggle input').setValue(true)
    expect(wrapper.find('[aria-label="第 3 行目标资产"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('未匹配到本批次文件')
    await wrapper.get('.import-result .primary').trigger('click')
    await flushPromises()
    expect(client.confirmImportJob).toHaveBeenCalledWith('workspace-1', 'import-1', {
      decisions: [{ rowNo: 2, action: 'CREATE_ASSET' }, { rowNo: 3, action: 'LINK_EXISTING', assetId: 'asset-1' }],
    })
    wrapper.unmount()
  })
})
