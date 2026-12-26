import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { FeedbackDetail, FeedbackView } from '../types/api'
import FeedbackPanel from './FeedbackPanel.vue'

const page = <T>(items: T[]) => ({ items, page: 0, size: 50, hasMore: false })

describe('FeedbackPanel', () => {
  it('shows management actions and a permission-filtered business export for an operator', async () => {
    const feedback: FeedbackView = {
      id: 'feedback-1',
      workspaceId: 'workspace-1',
      assetId: 'asset-1',
      assetVersionId: 'version-1',
      releaseId: 'release-1',
      claimId: null,
      scenario: '顾问咨询使用',
      content: '案例内容已经过期',
      reporterId: 'user-1',
      status: 'OPEN',
      resolution: '',
      createdAt: '2026-12-01T00:00:00Z',
      updatedAt: '2026-12-01T00:00:00Z',
      lockVersion: 0,
    }
    const detail: FeedbackDetail = { feedback, actions: [], events: [] }
    const exportResult = {
      workspaceId: 'workspace-1',
      generatedAt: '2026-12-01T00:00:00Z',
      counts: { plans: 2, releases: 1, auditEvents: 8 },
      fileManifest: [],
      fileManifestComplete: true,
    }
    const businessExport = vi.fn(async () => exportResult)
    const client = {
      listFeedback: vi.fn(async () => page([feedback])),
      getFeedback: vi.fn(async () => detail),
      listClaims: vi.fn(async () => page([])),
      listPlans: vi.fn(async () => page([])),
      businessExport,
    } as unknown as PlatformApi
    const wrapper = mount(FeedbackPanel, {
      props: {
        api: client,
        workspaceId: 'workspace-1',
        timezone: 'UTC',
        permissions: ['FEEDBACK_READ', 'FEEDBACK_MANAGE', 'EXPORT_DATA'],
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('保存分流')
    expect(wrapper.text()).toContain('登记行动')
    const exportButton = wrapper.findAll('button').find((button) => button.text() === '生成导出摘要')!
    await exportButton.trigger('click')
    await flushPromises()
    expect(businessExport).toHaveBeenCalledWith('workspace-1')
    expect(wrapper.text()).toContain('auditEvents')
    expect(wrapper.text()).toContain('8')
  })
})
