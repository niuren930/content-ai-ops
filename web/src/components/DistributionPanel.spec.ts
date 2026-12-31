import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { CatalogView, ChannelReceipt, ClaimView, ReleaseView, WorkspacePermission } from '../types/api'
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

const catalog: CatalogView = {
  myClaims: {},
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

/** 明细包含真实文件结构，确认记录切换不会错误复用可操作状态。 */
const owned: ClaimView = {
  id: 'mine', releaseId: release.id, releaseRevisionId: release.revision.id, releaseItemId: 'item-1',
  assetId: 'asset-1', assetVersionId: 'version-1', audience: 'consultants', consumerId: 'me', status: 'ACTIVE',
  claimedAt: catalog.openFrom, invalidationReason: '', lockVersion: 1, releaseStatus: 'OPEN', title: catalog.title,
  openFrom: catalog.openFrom, openUntil: catalog.openUntil, downloadable: true, blockedReason: '',
  files: [{ fileId: 'file-1', originalName: '资料.pdf', sizeBytes: 1200, mimeType: 'application/pdf', sha256: 'abcd' }],
  events: [],
}
const receipt: ChannelReceipt = {
  id: 'receipt', releaseRevisionId: release.revision.id, releaseItemId: 'item-1', assetVersionId: 'version-1',
  status: 'VERIFIED', targetIdentity: '门店', entryUrl: '', evidence: '历史依据', note: '', verifierId: 'me',
  verifiedAt: catalog.openFrom, createdAt: catalog.openFrom,
}

/** 模拟已登录成员，不将发布权限与领取权限绑定。 */
async function render(client: PlatformApi, permissions: WorkspacePermission[] = ['RELEASE_READ', 'RELEASE_CONTROL']) {
  const wrapper = mount(DistributionPanel, {
    props: { api: client, userId: 'me', workspaceId: release.workspaceId, timezone: 'UTC', permissions },
  })
  await flushPromises()
  return wrapper
}

/** 通过可见名称触发按钮，等待关联的接口响应。 */
async function click(wrapper: Awaited<ReturnType<typeof render>>, name: string) {
  await wrapper.findAll('button').find(button => button.text() === name)!.trigger('click')
  await flushPromises()
}

describe('DistributionPanel', () => {
  it('lets a matching consumer claim a locked version without exposing internal release metadata', async () => {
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

  it('跨页搜索清单并丢弃切换前迟到的详情，拒绝其他空间的数据', async () => {
    const two = { ...release, id: 'two', revision: { ...release.revision, title: '第二页资料' } }
    let resolve!: (value: ReleaseView) => void
    const delayed = new Promise<ReleaseView>(done => { resolve = done })
    const listReleases = vi.fn(async (_space, _status, index) => index
      ? page([two, { ...release, id: 'hidden', workspaceId: 'another' }])
      : { ...page([release]), hasMore: true })
    const getRelease = vi.fn(async (_space, id) => id === two.id ? two : delayed)
    const client = api({ listReleases, getRelease })
    const wrapper = await render(client)
    expect(listReleases).toHaveBeenLastCalledWith(release.workspaceId, '', 1, 100)
    expect(wrapper.findAll('.plan-choice')).toHaveLength(2)
    expect(client.listAssets).not.toHaveBeenCalled()
    expect(client.listClaimCatalog).not.toHaveBeenCalled()
    await wrapper.get('[aria-label="搜索清单"]').setValue('第二页')
    await flushPromises()
    expect(getRelease).toHaveBeenCalledTimes(2)
    resolve(release)
    await flushPromises()
    expect(wrapper.get('.release-summary h2').text()).toBe('第二页资料')
    await wrapper.get('[aria-label="搜索清单"]').setValue('无匹配')
    expect(wrapper.find('.release-summary').exists()).toBe(false)
    await click(wrapper, '清空筛选')
    expect(wrapper.findAll('.plan-choice')).toHaveLength(2)
  })

  it('同一项最新拒绝覆盖旧通过，渠道筛选能定位原项并展示证据', async () => {
    const rejected = { ...receipt, id: 'reject', status: 'REJECTED' as const, evidence: '渠道已停用' }
    const row = { ...release, receipts: [{ ...receipt, releaseRevisionId: 'old' }, { ...receipt, assetVersionId: 'old' }, rejected, receipt], openBlockers: [] }
    const wrapper = await render(api({ listReleases: async () => page([row]), getRelease: async () => row }))
    expect(wrapper.get('.release-summary .primary').attributes('disabled')).toBeDefined()
    expect(wrapper.findAll('.history')).toHaveLength(2)
    await click(wrapper, '渠道管理')
    await wrapper.get('[aria-label="筛选核验状态"]').setValue('VERIFIED')
    expect(wrapper.find('.dist-row').exists()).toBe(false)
    await wrapper.get('[aria-label="筛选核验状态"]').setValue('REJECTED')
    expect(wrapper.get('.dist-row').text()).toContain('复习指南')
    await click(wrapper, '查看清单')
    expect(wrapper.get('.history').text()).toContain('渠道已停用')
    expect(wrapper.get<HTMLSelectElement>('form.release-form select').element.value).toBe('item-1')
  })

  it('要求明确核验结论，超时重试沿用幂等键，重读后才能开放', async () => {
    const recordReceipt = vi.fn().mockRejectedValueOnce(new Error('请求超时')).mockResolvedValueOnce(receipt)
    const getRelease = vi.fn().mockResolvedValueOnce(release).mockResolvedValueOnce({ ...release, receipts: [receipt], openBlockers: [] })
    const releaseAction = vi.fn(async () => ({ ...release, status: 'OPEN', receipts: [receipt], openBlockers: [] }))
    const wrapper = await render(api({ listReleases: async () => page([release]), getRelease, recordReceipt, releaseAction }))
    const form = wrapper.get('form.release-form')
    const inputs = form.findAll('input')
    await inputs[0]!.setValue('门店')
    await inputs[2]!.setValue('渠道截图')
    expect(form.get('button').attributes('disabled')).toBeDefined()
    await form.trigger('submit')
    expect(recordReceipt).not.toHaveBeenCalled()
    await form.findAll('select')[1]!.setValue('VERIFIED')
    await form.trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('请求超时')
    await wrapper.get('form.release-form').trigger('submit')
    await flushPromises()
    expect(recordReceipt).toHaveBeenCalledTimes(2)
    expect(recordReceipt.mock.calls[0]![2]).toBeTruthy()
    expect(recordReceipt.mock.calls[1]).toEqual(recordReceipt.mock.calls[0])
    expect(wrapper.get('.release-summary .primary').attributes('disabled')).toBeUndefined()
    await click(wrapper, '开放领取')
    expect(releaseAction).toHaveBeenCalledWith(release.workspaceId, release.id, 'open', release.lockVersion)
  })

  it('跨内容或清单选择时清空回执，撤回前要求说明和确认', async () => {
    const current = { ...release, items: [...release.items, { ...release.items[0]!, id: 'extra' }] }
    const another = { ...release, id: 'two' }
    const invalidateRelease = vi.fn(async () => ({ ...another, status: 'INVALIDATED' }))
    const wrapper = await render(api({ listReleases: async () => page([current, another]), getRelease: async (_space: string, id: string) => id === 'two' ? another : current, invalidateRelease }))
    const form = wrapper.get('form.release-form')
    await form.get('input').setValue('目标一')
    await form.findAll('select')[1]!.setValue('VERIFIED')
    await form.get('select').setValue('extra')
    expect(form.get('input').element.value).toBe('')
    expect(form.findAll('select')[1]!.element.value).toBe('')
    await form.get('input').setValue('目标二')
    await wrapper.findAll('.plan-choice')[1]!.trigger('click')
    await flushPromises()
    expect(wrapper.get<HTMLInputElement>('form.release-form input').element.value).toBe('')
    const withdrawal = wrapper.get('details form')
    await withdrawal.get('input').setValue('不再适用')
    await withdrawal.trigger('submit')
    expect(invalidateRelease).not.toHaveBeenCalled()
    await withdrawal.get('input[type=checkbox]').setValue(true)
    await withdrawal.trigger('submit')
    await flushPromises()
    expect(invalidateRelease).toHaveBeenCalledWith(release.workspaceId, 'two', release.lockVersion, '不再适用')
  })

  it('创建清单只匹配当前正式版，拒绝重复版本及超出计划的窗口', async () => {
    const plan = { ...release.revision, id: 'p', status: 'ACTIVE', workspaceId: release.workspaceId }
    const asset = { id: 'a', title: '素材', workspaceId: release.workspaceId, status: 'PUBLISHED', currentVersionId: 'current' }
    const current = { workspaceId: release.workspaceId, assetId: 'a', id: 'current', status: 'PUBLISHED', number: 2, content: { title: '当前版', typeCode: 'guide' } }
    const createRelease = vi.fn(async () => ({ ...release, status: 'DRAFT' }))
    const client = api({
      listPlans: vi.fn(async () => page([plan])), listAssets: vi.fn(async () => page([asset])),
      listVersions: async () => page([{ ...current, id: 'draft', status: 'DRAFT' }, { ...current, id: 'old' }, current]), createRelease,
    })
    const wrapper = await render(client, ['RELEASE_READ', 'RELEASE_MANAGE', 'PLAN_READ', 'ASSET_READ'])
    expect(client.listPlans).not.toHaveBeenCalled()
    await click(wrapper, '创建发布清单')
    expect(client.listAssets).toHaveBeenCalledWith(release.workspaceId, 0, 20, { title: '', publication: 'PUBLISHED' })
    const form = wrapper.get('.release-form')
    const selects = form.findAll('select')
    await selects[1]!.setValue('a')
    await flushPromises()
    expect(selects[2]!.element.value).toBe('current')
    expect(selects[2]!.findAll('option')).toHaveLength(2)
    await click(wrapper, '加入清单')
    await selects[1]!.setValue('a')
    await flushPromises()
    expect(form.get('.picker button').attributes('disabled')).toBeDefined()
    const inputs = form.findAll('.config-grid input')
    await inputs[0]!.setValue('新清单')
    await inputs[1]!.setValue('2026-12-01T00:00')
    await inputs[2]!.setValue('2026-12-12T00:00')
    await form.trigger('submit')
    expect(createRelease).not.toHaveBeenCalled()
    expect(wrapper.get('[role="alert"]').text()).toContain('不能晚于')
    await inputs[2]!.setValue('2026-12-03T00:00')
    await form.trigger('submit')
    await flushPromises()
    expect(createRelease).toHaveBeenCalledWith(release.workspaceId, expect.any(String), expect.objectContaining({
      planId: 'p', title: '新清单', items: [{ assetId: 'a', versionId: 'current' }],
    }))
  })

  it('区分本人和团队领取，切换记录不会带入使用说明', async () => {
    const other = { ...owned, id: 'other', consumerId: 'colleague', releaseItemId: 'other-item' }
    const client = api({
      listClaimCatalog: async () => page([{ ...catalog, myClaims: { 'item-1': 'mine' } }]),
      listClaims: async (_space: string, _release: string, _index: number, _size: number, filter: { mine: boolean }) => page(filter.mine ? [owned] : [owned, other]),
      getClaim: async (_space: string, id: string) => id === 'other' ? other : owned,
    })
    const wrapper = await render(client, ['CLAIM_READ', 'CLAIM_USE'])
    expect(client.listReleases).not.toHaveBeenCalled()
    expect(wrapper.get('.catalog-item button').text()).toBe('已领取 · 查看')
    await click(wrapper, '已领取 · 查看')
    await wrapper.get('.claim-detail input').setValue('本人备注')
    await wrapper.findAll('tbody button')[1]!.trigger('click')
    await flushPromises()
    expect(wrapper.get('.claim-detail').text()).toContain('团队记录')
    expect(wrapper.find('.claim-detail form').exists()).toBe(false)
    expect(wrapper.find('.dist-row button').exists()).toBe(false)
    await wrapper.get('[aria-label="筛选领取记录"]').setValue('mine')
    await flushPromises()
    expect(wrapper.findAll('tbody tr')).toHaveLength(1)
    await click(wrapper, '查看详情')
    expect(wrapper.get<HTMLInputElement>('.claim-detail input').element.value).toBe('')
  })

  it('下载重新鉴权失败后显示失效状态并移除使用入口', async () => {
    const getClaim = vi.fn().mockResolvedValueOnce(owned).mockResolvedValueOnce({
      ...owned, status: 'INVALIDATED', downloadable: false, blockedReason: '已撤回',
    })
    const downloadClaimFile = vi.fn().mockRejectedValue(new Error('拒绝下载'))
    const wrapper = await render(api({ listClaims: async () => page([owned]), getClaim, downloadClaimFile }), ['CLAIM_READ', 'CLAIM_USE'])
    await click(wrapper, '领取记录')
    await click(wrapper, '查看详情')
    expect(downloadClaimFile).not.toHaveBeenCalled()
    await click(wrapper, '下载')
    expect(downloadClaimFile).toHaveBeenCalledWith(release.workspaceId, owned.id, 'file-1')
    expect(wrapper.get('[role="alert"]').text()).toContain('拒绝下载')
    expect(wrapper.get('.claim-detail').text()).toContain('已失效')
    expect(wrapper.get('tbody').text()).toContain('已失效')
    expect(wrapper.find('.claim-detail form').exists()).toBe(false)
    expect(wrapper.find('.dist-row button').exists()).toBe(false)
  })

  it('按需加载领取分组，区分未领取内容和待处置副本，撤权后隐藏名单', async () => {
    const pending = { id: 'copy', releaseId: release.id, releaseItemId: owned.releaseItemId,
      assetVersionId: owned.assetVersionId, targetIdentity: '未收回渠道', entryUrl: '', status: 'PENDING_DISPOSITION' as const,
      note: '', lockVersion: 0 }
    const row: ReleaseView = { ...release, status: 'INVALIDATED',
      items: [...release.items, { ...release.items[0]!, id: 'unused', title: '未发放讲义' }],
      dispositions: [pending, { ...pending, id: 'done', targetIdentity: '已收回渠道', status: 'VERIFIED' }] }
    const claimReport = vi.fn(async () => [{ releaseItemId: owned.releaseItemId, claimed: 1, confirmed: 1, invalidated: 1 }])
    const listClaims = vi.fn(async () => page([{ ...owned, status: 'INVALIDATED', invalidationReason: '授权已撤回' }]))
    const wrapper = await render(api({ listReleases: async () => page([row]), getRelease: async () => row, claimReport, listClaims }),
      ['RELEASE_READ', 'CLAIM_READ'])
    expect(claimReport).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('外部副本处置 · 待处置 1 / 2')
    await wrapper.get('input[type="checkbox"]').setValue(true)
    expect(wrapper.text()).toContain('未收回渠道')
    expect(wrapper.text()).not.toContain('已收回渠道')
    await click(wrapper, '查看领取情况')
    expect(claimReport).toHaveBeenCalledExactlyOnceWith(release.workspaceId, release.id)
    await click(wrapper, '未领取内容项 · 1')
    expect(wrapper.text()).toContain('未发放讲义 · 版本')
    expect(listClaims).not.toHaveBeenCalled()
    await click(wrapper, '已确认使用 · 1')
    expect(listClaims).toHaveBeenLastCalledWith(release.workspaceId, release.id, 0, 10, { confirmed: true, invalidated: false })
    expect(wrapper.text()).toContain('授权已撤回')
    await click(wrapper, '已失效 · 1')
    expect(listClaims).toHaveBeenLastCalledWith(release.workspaceId, release.id, 0, 10, { confirmed: false, invalidated: true })
    await wrapper.setProps({ permissions: ['RELEASE_READ'] })
    expect(wrapper.text()).not.toContain('查看领取情况')
    expect(wrapper.text()).not.toContain('授权已撤回')
  })

  it('目录不预读团队历史，领取列表按需翻页，搜索后回到第一页', async () => {
    const listClaims = vi.fn().mockResolvedValueOnce({ ...page([owned]), hasMore: true })
      .mockResolvedValueOnce(page([{ ...owned, id: 'two', title: '第二页领取' }]))
      .mockResolvedValueOnce(page([owned]))
    const wrapper = await render(api({ listClaims }), ['CLAIM_READ'])
    expect(listClaims).not.toHaveBeenCalled()
    await click(wrapper, '领取记录')
    expect(listClaims).toHaveBeenCalledTimes(1)
    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(listClaims).toHaveBeenLastCalledWith(release.workspaceId, '', 1, 12, expect.any(Object))
    expect(wrapper.get('tbody').text()).toContain('第二页领取')
    await wrapper.get('[aria-label="搜索领取记录"]').setValue('期中')
    await flushPromises()
    expect(listClaims).toHaveBeenLastCalledWith(release.workspaceId, '', 0, 12, expect.objectContaining({ keyword: '期中' }))
    expect(wrapper.get('tbody').text()).not.toContain('第二页领取')
  })

  it('动态访问筛选继续读取后续页，失效记录不能算作可访问', async () => {
    const listClaims = vi.fn().mockResolvedValueOnce(page([owned]))
      .mockResolvedValueOnce({ ...page([{ ...owned, status: 'INVALIDATED' }]), hasMore: true })
      .mockResolvedValueOnce(page([{ ...owned, id: 'live', title: '仍可使用' }]))
    const wrapper = await render(api({ listClaims }), ['CLAIM_READ'])
    await click(wrapper, '领取记录')
    await wrapper.get('[aria-label="筛选领取记录"]').setValue('可访问')
    await flushPromises()
    expect(wrapper.findAll('tbody tr')).toHaveLength(1)
    expect(wrapper.get('tbody').text()).toContain('仍可使用')
    expect(listClaims).toHaveBeenCalledTimes(3)
  })

  it('访问资格筛选遇到重复页时停止请求，避免陷入无限翻页', async () => {
    const listClaims = vi.fn(async () => ({ ...page([owned]), hasMore: true }))
    const wrapper = await render(api({ listClaims }), ['CLAIM_READ'])
    await click(wrapper, '领取记录')
    await wrapper.get('[aria-label="筛选领取记录"]').setValue('当前不可访问')
    await flushPromises()
    expect(listClaims).toHaveBeenCalledTimes(3)
    expect(wrapper.get('[role="alert"]').text()).toContain('领取分页没有返回新记录')
  })

  it('刷新渠道列表不请求详情，返回清单时恢复之前选择', async () => {
    const two = { ...release, id: 'two', revision: { ...release.revision, title: '另一份清单' } }
    const getRelease = vi.fn(async (_space, id) => id === two.id ? two : release)
    const client = api({ listReleases: async () => page([release, two]), getRelease })
    const wrapper = await render(client, ['RELEASE_READ'])
    await wrapper.findAll('.plan-choice')[1]!.trigger('click')
    await flushPromises()
    await click(wrapper, '渠道管理')
    await click(wrapper, '刷新')
    expect(getRelease).toHaveBeenCalledTimes(2)
    await click(wrapper, '发布清单')
    expect(getRelease).toHaveBeenCalledTimes(3)
    expect(wrapper.get('.release-summary h2').text()).toBe('另一份清单')
    expect(wrapper.find('form').exists()).toBe(false)
  })

  it('拒绝回执提交后重读失败，不能沿用旧结论开放或重放写入', async () => {
    const verified = { ...release, openBlockers: [], receipts: [receipt] }
    const recordReceipt = vi.fn(async () => ({ ...receipt, status: 'REJECTED' }))
    const getRelease = vi.fn().mockResolvedValueOnce(verified).mockRejectedValueOnce(new Error('重读失败')).mockResolvedValueOnce(release)
    const wrapper = await render(api({ listReleases: async () => page([verified]), getRelease, recordReceipt }))
    await click(wrapper, '重新核验')
    const form = wrapper.get('form.release-form')
    expect(form.text()).toContain('保存回执不会自动上传或投放内容')
    await form.findAll('select')[1]!.setValue('REJECTED')
    await form.get('input').setValue('目标')
    await form.findAll('input')[2]!.setValue('入口已停用')
    await form.trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('回执已保存')
    expect(wrapper.find('.release-summary .primary').exists()).toBe(false)
    await click(wrapper, '重读清单')
    expect(recordReceipt).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.release-summary .primary').attributes('disabled')).toBeDefined()
  })

  it('修订保留清单时区、未改动的秒数、版本及乐观锁', async () => {
    const draft = { ...release, status: 'DRAFT', revision: {
      ...release.revision, timezone: 'Asia/Shanghai', openFrom: '2026-12-01T00:00:31Z', openUntil: '2026-12-05T00:00:45Z',
    } }
    const reviseRelease = vi.fn(async () => draft)
    const wrapper = await render(api({ listReleases: async () => page([draft]), getRelease: async () => draft, reviseRelease }),
      ['RELEASE_READ', 'RELEASE_MANAGE'])
    await click(wrapper, '追加修订')
    await wrapper.get('.release-form .config-grid input').setValue('清单新标题')
    await wrapper.get('.release-form').trigger('submit')
    await flushPromises()
    expect(reviseRelease).toHaveBeenCalledWith(release.workspaceId, release.id, release.lockVersion, expect.objectContaining({
      title: '清单新标题', timezone: draft.revision.timezone, openFrom: draft.revision.openFrom, openUntil: draft.revision.openUntil,
      items: [{ assetId: 'asset-1', versionId: 'version-1' }],
    }))
  })

  it('领取记录切换时忽略先发后到的响应，并限定本人使用行为', async () => {
    const other = { ...owned, id: 'two', consumerId: 'peer', title: '团队清单' }
    let done!: (row: ClaimView) => void
    const delayed = new Promise<ClaimView>(resolve => { done = resolve })
    const getClaim = vi.fn(async (_space, id) => id === other.id ? delayed : owned)
    const confirmClaimUse = vi.fn(async () => owned)
    const recordClaimView = vi.fn(async () => owned)
    const wrapper = await render(api({ listClaims: async () => page([other, owned]), getClaim, confirmClaimUse, recordClaimView }),
      ['CLAIM_READ', 'CLAIM_USE'])
    await click(wrapper, '领取记录')
    await wrapper.findAll('tbody button')[0]!.trigger('click')
    await wrapper.findAll('tbody button')[1]!.trigger('click')
    await flushPromises()
    expect(getClaim).toHaveBeenCalledTimes(2)
    done(other)
    await flushPromises()
    expect(wrapper.get('.claim-detail h2').text()).toBe(owned.title)
    expect(recordClaimView).not.toHaveBeenCalled()
    await click(wrapper, '记录查看')
    expect(recordClaimView).toHaveBeenCalledWith(release.workspaceId, owned.id)
    await wrapper.get('.claim-detail input').setValue('  培训  ')
    await wrapper.get('.claim-detail form').trigger('submit')
    await flushPromises()
    expect(confirmClaimUse).toHaveBeenCalledWith(release.workspaceId, owned.id, '培训')
  })
})
