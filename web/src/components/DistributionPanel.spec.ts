import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { CatalogView, ClaimView, ReleaseView } from '../types/api'
import DistributionPanel from './DistributionPanel.vue'

const page = <T>(items: T[]) => ({ items, page: 0, size: 50, hasMore: false })

function api(overrides: Partial<Record<keyof PlatformApi, unknown>>) {
  return {
    listPlans: vi.fn(async () => page([])),
    listAssets: vi.fn(async () => page([])),
    listReleases: vi.fn(async () => page([])),
    listClaimCatalog: vi.fn(async () => page([])),
    listClaims: vi.fn(async () => page([])),
    ...overrides,
  } as unknown as PlatformApi
}

describe('DistributionPanel', () => {
  it('lets a matching consumer claim a locked version without exposing internal release metadata', async () => {
    const catalog: CatalogView = {
      releaseId: 'release-1',
      status: 'OPEN',
      title: '期中顾问资料',
      audience: 'consultants',
      channel: 'LOCAL',
      timezone: 'UTC',
      openFrom: '2026-12-01T00:00:00Z',
      openUntil: '2026-12-05T00:00:00Z',
      items: [{ id: 'item-1', assetId: 'asset-1', assetVersionId: 'version-1', title: '复习指南', typeCode: 'guide' }],
    }
    const claim = { id: 'claim-1', title: '复习指南' } as ClaimView
    const createClaim = vi.fn(async () => claim)
    const client = api({
      listClaimCatalog: vi.fn(async () => page([catalog])),
      createClaim,
    })
    const wrapper = mount(DistributionPanel, {
      props: {
        api: client,
        workspaceId: 'workspace-1',
        timezone: 'UTC',
        permissions: ['CLAIM_READ', 'CLAIM_USE'],
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('期中顾问资料')
    const claimButton = wrapper.findAll('button').find((button) => button.text() === '领取')!
    await claimButton.trigger('click')
    await flushPromises()
    expect(createClaim).toHaveBeenCalledWith('workspace-1', 'release-1', 'item-1', expect.any(String))
  })

  it('keeps release opening disabled while a locked content item lacks a verified receipt', async () => {
    const release: ReleaseView = {
      id: 'release-1',
      workspaceId: 'workspace-1',
      planId: 'plan-1',
      status: 'LOCKED',
      currentRevisionNo: 1,
      lockVersion: 2,
      revision: {
        id: 'revision-1',
        revisionNo: 1,
        title: '期中资料发布',
        purpose: 'EXTERNAL',
        audience: 'consultants',
        channel: 'LOCAL',
        region: 'CN',
        timezone: 'UTC',
        useFrom: '2026-12-02T00:00:00Z',
        useUntil: '2026-12-10T00:00:00Z',
        openFrom: '2026-12-01T00:00:00Z',
        openUntil: '2026-12-05T00:00:00Z',
        note: '',
      },
      items: [{ id: 'item-1', assetId: 'asset-1', assetVersionId: 'version-1', title: '复习指南', typeCode: 'guide' }],
      receipts: [],
      dispositions: [],
      openBlockers: ['内容项“复习指南”缺少最新已核验渠道回执'],
    }
    const client = api({
      listReleases: vi.fn(async () => page([release])),
      getRelease: vi.fn(async () => release),
    })
    const wrapper = mount(DistributionPanel, {
      props: {
        api: client,
        workspaceId: 'workspace-1',
        timezone: 'UTC',
        permissions: ['RELEASE_READ', 'RELEASE_CONTROL', 'CLAIM_READ'],
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('缺少最新已核验渠道回执')
    const openButton = wrapper.findAll('button').find((button) => button.text() === '开放领取')!
    expect(openButton.attributes('disabled')).toBeDefined()
  })
})
