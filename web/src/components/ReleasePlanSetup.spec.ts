import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { AssetVersion } from '../types/api'
import ReleasePlanSetup from './ReleasePlanSetup.vue'

/** 使用固定批准范围，测试草稿、修订、启用之间的冲突恢复。 */
const version = { id: 'v', workspaceId: 'a', assetId: 'asset', status: 'PUBLISHED', licenseStatus: 'VERIFIED',
  content: { title: '商品图', typeCode: 'main_image', businessFields: { SKU: '001' }, acceptanceItems: ['IMAGE'] },
  publication: { audience: '门店', purpose: 'INTERNAL', channel: 'LOCAL', region: 'CN', from: '2035-01-01T00:00:00Z', until: '2099-01-01T00:00:00Z' },
} as unknown as AssetVersion

/** 以独立调用记录区分创建、启用和重试，验证没有静默写入。 */
function setup() {
  const draft = { id: 'p', workspaceId: 'a', status: 'DRAFT', revisionNo: 1, lockVersion: 0 }
  const api = {
    industryChoices: vi.fn(),
    getAsset: vi.fn().mockResolvedValue({ workspaceId: 'a', id: 'asset', currentVersionId: 'v' }),
    createPlan: vi.fn().mockResolvedValue(draft),
    createRequirement: vi.fn().mockResolvedValue({ workspaceId: 'a', planId: 'p', stableKey: 'v' }),
    getPlan: vi.fn().mockResolvedValue({ ...draft, revisionNo: 2, lockVersion: 1 }),
    activatePlan: vi.fn().mockResolvedValue({ ...draft, status: 'ACTIVE', revisionNo: 2, lockVersion: 2 }),
  }
  const wrapper = mount(ReleasePlanSetup, { props: { api: api as unknown as PlatformApi, workspaceId: 'a', version, timezone: 'Asia/Shanghai', busy: false } })
  return { wrapper, api }
}

describe('正式版发放计划', () => {
  it('行业快捷建计划只传可匹配字段，代次不一致时先阻止创建草稿', async () => {
    const { wrapper, api } = setup()
    const industry = { module: 'demo', epoch: 3, behavior: 1, qualityRule: 'demo.check', searchable: ['SKU'], exportable: [], submitRequired: [], publishRequired: [] }
    const typeRule = { code: 'main_image', name: '主图', enabled: true, fields: [], checks: [], revision: 2, industry }
    await wrapper.setProps({ version: { ...version, content: { ...version.content, typeRule, businessFields: { SKU: '001', note: '内部核查记录' } } } })
    await wrapper.get('.quiet').trigger('click')
    expect(wrapper.text()).not.toContain('内部核查记录')
    api.industryChoices.mockResolvedValueOnce([{ key: 'demo', epoch: 4, types: ['main_image'] }])
    await wrapper.get('.secondary').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('行业配置已变化')
    expect(api.createPlan).not.toHaveBeenCalled()
    api.industryChoices.mockResolvedValueOnce([{ key: 'demo', epoch: 3, types: ['main_image'] }])
    await wrapper.get('.secondary').trigger('click')
    await flushPromises()
    expect(api.createRequirement.mock.calls[0][2].matchFields).toEqual({ SKU: '001' })
    expect(api.createRequirement.mock.calls[0][2].bindingEpoch).toBe(3)
    wrapper.unmount()
  })
  it('启用超时后重新查询，已启用时不重复创建计划、需求或再次启用', async () => {
    const { wrapper, api } = setup()
    await wrapper.get('.quiet').trigger('click')
    expect(api.createPlan).not.toHaveBeenCalled()
    api.activatePlan.mockRejectedValueOnce(new Error('超时'))
    await wrapper.get('.secondary').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('计划已保存')
    expect(api.createRequirement).toHaveBeenCalledWith('a', 'p', expect.objectContaining({ matchFields: { SKU: '001' }, stableKey: 'v' }))
    expect(api.activatePlan).toHaveBeenCalledWith('a', 'p', 1)
    api.getPlan.mockResolvedValueOnce({ id: 'p', workspaceId: 'a', status: 'ACTIVE', revisionNo: 2 })
    await wrapper.get('.secondary').trigger('click')
    await flushPromises()
    expect(wrapper.emitted('ready')).toHaveLength(1)
    expect(api.createPlan).toHaveBeenCalledOnce()
    expect(api.createRequirement).toHaveBeenCalledOnce()
    expect(api.activatePlan).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('正式版被替换后不写入，草稿被他人修订后不代为启用', async () => {
    const { wrapper, api } = setup()
    await wrapper.get('.quiet').trigger('click')
    api.getAsset.mockResolvedValueOnce({ id: 'asset', workspaceId: 'a', currentVersionId: 'another' })
    await wrapper.get('.secondary').trigger('click')
    await flushPromises()
    expect(api.createPlan).not.toHaveBeenCalled()
    expect(wrapper.get('[role=alert]').text()).toContain('正式版已变化')
    api.getPlan.mockResolvedValueOnce({ id: 'p', workspaceId: 'a', status: 'DRAFT', revisionNo: 3 })
    await wrapper.get('.secondary').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('计划已发生变化')
    expect(api.activatePlan).not.toHaveBeenCalled()
    expect(wrapper.emitted('ready')).toBeUndefined()
    wrapper.unmount()
  })
})
