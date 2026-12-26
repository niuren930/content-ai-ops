import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Asset, UploadJob, WorkspacePermission } from '../types/api'
import UploadsPanel from './UploadsPanel.vue'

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
    listUploadJobs: vi.fn(async () => page([])),
    createUploadBatch: vi.fn(async () => ({ id: 'batch-1', createdBy: 'user-1', createdAt: '2026-01-01T00:00:00Z' })),
    uploadJob: vi.fn(),
    confirmUploadJob: vi.fn(),
    cancelUploadJob: vi.fn(),
    getUploadJob: vi.fn(),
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
    const input = wrapper.get('input[type="file"]')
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

    const input = wrapper.get('input[type="file"]')
    const files = [new File(['a'], 'first.txt', { type: 'text/plain' }), new File(['b'], 'second.txt', { type: 'text/plain' })]
    Object.defineProperty(input.element, 'files', { value: files, configurable: true })
    await input.trigger('change')
    await wrapper.findAll('button').find((button) => button.text() === '开始上传并预检')!.trigger('click')
    await flushPromises()

    expect(client.createUploadBatch).toHaveBeenCalledWith('workspace-1')
    expect(uploadJob).toHaveBeenNthCalledWith(1, 'workspace-1', files[0], 'batch-1')
    expect(uploadJob).toHaveBeenNthCalledWith(2, 'workspace-1', files[1], 'batch-1')
    expect(wrapper.text()).toContain('first.txt')
    expect(wrapper.text()).toContain('1 个待确认')
    expect(wrapper.text()).toContain('second.txt')
    expect(wrapper.text()).toContain('网络中断')
  })
})
