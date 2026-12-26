import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetFile, AssetVersion, WorkspacePermission } from '../types/api'
import AssetVersionsPanel from './AssetVersionsPanel.vue'

const asset: Asset = { id: 'asset', workspaceId: 'workspace', title: 'Guide', status: 'DRAFT', createdAt: '2026-01-01T00:00:00Z' }
const file: AssetFile = { assetId: 'asset', workspaceId: 'workspace', fileId: 'file', originalName: 'guide.txt', sizeBytes: 5,
  mimeType: 'text/plain', sha256: 'a'.repeat(64), uploadStatus: 'UPLOADED', securityStatus: 'CLEAN', contentProcessingStatus: 'NOT_STARTED', storageRevision: 1, createdAt: asset.createdAt }
const version: AssetVersion = { id: 'version', workspaceId: 'workspace', assetId: 'asset', number: 1, createdBy: 'author', createdAt: asset.createdAt,
  status: 'DRAFT', licenseStatus: 'UNKNOWN', lockVersion: 0,
  content: { title: 'Guide v1', typeCode: 'guide', tags: [], fileIds: ['file'], acceptanceItems: ['CONTENT_CORRECT', 'FORMAT_READABLE', 'PURPOSE_MATCH'],
    sourceLicense: { sourceType: 'Self authored', sourceName: 'Example', author: 'Team', acquisitionMethod: 'Created', acquiredAt: asset.createdAt,
      reference: 'Internal', evidence: 'Evidence', purposes: ['INTERNAL'], audiences: ['Team'], channels: ['LOCAL'], regions: ['CN'], validFrom: asset.createdAt, validUntil: '2027-01-01T00:00:00Z' } } }
const page = <T,>(items: T[]) => ({ items, page: 0, size: 50, hasMore: false })
function setup(versions: AssetVersion[], permissions: WorkspacePermission[], userId = 'author') {
  const api = { listVersions: vi.fn().mockResolvedValue(page(versions)), versionDecisions: vi.fn().mockResolvedValue(page([])),
    listReviewers: vi.fn().mockResolvedValue(page([{ id: 'reviewer', displayName: '独立审核人' }])), createVersion: vi.fn(), versionAction: vi.fn() }
  const wrapper = mount(AssetVersionsPanel, { props: { api: api as unknown as PlatformApi, workspaceId: 'workspace', asset, files: [file], userId, permissions, operator: false } })
  return { api, wrapper }
}

describe('AssetVersionsPanel', () => {
  it('refreshes an empty version list without treating the lack of a version as an error', async () => {
    const { wrapper } = setup([], ['ASSET_READ'])
    await flushPromises()
    await wrapper.findAll('button').find((button) => button.text() === '刷新版本')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('状态已刷新')
  })

  it('requires every mandatory check and a reason before the assigned reviewer approves', async () => {
    const submitted = { ...version, status: 'IN_REVIEW' as const, reviewerId: 'reviewer', lockVersion: 1 }
    const { api, wrapper } = setup([submitted], ['ASSET_READ', 'ASSET_REVIEW'], 'reviewer')
    await flushPromises()
    const approve = () => wrapper.findAll('button').find((button) => button.text() === '审核通过')!
    expect(approve().attributes('disabled')).toBeDefined()
    await wrapper.get('textarea').setValue('已逐项核验')
    for (const input of wrapper.findAll('fieldset input[type="checkbox"]')) await input.setValue(true)
    expect(approve().attributes('disabled')).toBeUndefined()
    const approved = { ...submitted, status: 'APPROVED' as const, lockVersion: 2 }
    api.versionAction.mockResolvedValue(approved)
    api.listVersions.mockResolvedValue(page([approved]))
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.versionAction).toHaveBeenCalledWith('workspace', 'asset', 'version', 'review', {
      lockVersion: 1, approved: true, reason: '已逐项核验', checks: { CONTENT_CORRECT: true, FORMAT_READABLE: true, PURPOSE_MATCH: true },
    })
  })

  it('does not present a self-review action even when the account has a review role', async () => {
    const { wrapper } = setup([{ ...version, status: 'IN_REVIEW', reviewerId: 'author' }], ['ASSET_READ', 'ASSET_REVIEW'])
    await flushPromises()
    expect(wrapper.findAll('button').some((button) => button.text() === '审核通过')).toBe(false)
  })

  it('reuses the same creation key after a timeout instead of creating another version', async () => {
    const { api, wrapper } = setup([], ['ASSET_READ', 'ASSET_WRITE'])
    await flushPromises()
    await wrapper.get('.new-version input[type="checkbox"]').setValue(true)
    api.createVersion.mockRejectedValueOnce(new Error('Timeout')).mockImplementationOnce(async () => {
      api.listVersions.mockResolvedValue(page([version])); return version
    })
    await wrapper.get('.new-version form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).toContain('Timeout')
    await wrapper.get('.new-version form').trigger('submit')
    await flushPromises()
    expect(api.createVersion).toHaveBeenCalledTimes(2)
    expect(api.createVersion.mock.calls[0]![2]).toBe(api.createVersion.mock.calls[1]![2])
    expect(wrapper.emitted('changed')).toHaveLength(1)
  })

  it('requires a reason and impact confirmation before withdrawing a published version', async () => {
    const published = { ...version, status: 'PUBLISHED' as const, licenseStatus: 'VERIFIED' as const, lockVersion: 4 }
    const { api, wrapper } = setup([published], ['ASSET_READ', 'ASSET_WITHDRAW'])
    await flushPromises()
    const withdraw = () => wrapper.findAll('button').find((button) => button.text() === '撤回此版本')!
    expect(withdraw().attributes('disabled')).toBeDefined()
    await wrapper.get('textarea').setValue('内容已失效')
    expect(withdraw().attributes('disabled')).toBeDefined()
    await wrapper.get('input[type="checkbox"]').setValue(true)
    api.versionAction.mockResolvedValue({ ...published, status: 'WITHDRAWN', lockVersion: 5 })
    api.listVersions.mockResolvedValue(page([{ ...published, status: 'WITHDRAWN', lockVersion: 5 }]))
    await withdraw().trigger('click')
    await flushPromises()
    expect(api.versionAction).toHaveBeenCalledWith('workspace', 'asset', 'version', 'withdraw', { lockVersion: 4, reason: '内容已失效' })
  })

  it('discards an old version action after its workspace panel has unmounted', async () => {
    const { api, wrapper } = setup([version], ['ASSET_READ', 'ASSET_WRITE'])
    await flushPromises()
    let resolve!: (value: AssetVersion) => void
    api.versionAction.mockImplementation(() => new Promise<AssetVersion>((done) => { resolve = done }))
    await wrapper.get('.version-action-form select').setValue('reviewer')
    await wrapper.get('.version-action-form').trigger('submit')
    wrapper.unmount()
    resolve({ ...version, status: 'IN_REVIEW', reviewerId: 'reviewer', lockVersion: 1 })
    await flushPromises()
    expect(wrapper.emitted('changed')).toBeUndefined()
    expect(api.listVersions).toHaveBeenCalledTimes(1)
  })
})
