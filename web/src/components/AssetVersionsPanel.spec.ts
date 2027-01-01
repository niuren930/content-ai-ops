import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetFile, AssetVersion, WorkspacePermission } from '../types/api'
import AssetVersionsPanel from './AssetVersionsPanel.vue'
import AssetDetailPanel from './AssetDetailPanel.vue'
import { h, ref } from 'vue'
import { scanConfigKey } from '../composables/useScanner'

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

/** 辅助整理使用独立部署配置，默认人工模式的已有测试不变。 */
function advicePanel(embeddingEnabled = false) {
  const source: AssetVersion = { ...version, licenseStatus: 'VERIFIED', content: { ...version.content,
    sourceLicense: { ...version.content.sourceLicense, purposes: ['INTERNAL', 'AI_METADATA'] } } }
  const response = { id: 'run', versionId: source.id, fileId: file.fileId, engine: 'MODEL', model: 'local-model', truncated: true,
    advice: { summary: '检查滤网', tags: ['维护', '保养'], typeCode: 'training', evidence: [
      { field: 'SUMMARY', start: 2, length: 4, confidence: 71 }, { field: 'TYPE', start: 2, length: 4, confidence: 71 },
      { field: 'TAG', start: 7, length: 2, confidence: 71 }, { field: 'TAG', start: 9, length: 2, confidence: 71 },
    ] } }
  const api = { listVersions: vi.fn().mockResolvedValue(page([source])), versionDecisions: vi.fn().mockResolvedValue(page([])),
    listReviewers: vi.fn().mockResolvedValue(page([])), createVersion: vi.fn().mockRejectedValue(new Error('保存失败')),
    suggestMetadata: vi.fn().mockResolvedValue(response) }
  const wrapper = mount(AssetVersionsPanel, { props: { api: api as unknown as PlatformApi, workspaceId: 'workspace', asset, files: [file], userId: 'author',
    permissions: ['ASSET_READ', 'ASSET_WRITE', 'FILE_READ'], operator: false }, global: { provide: {
    [scanConfigKey as symbol]: ref({ scanner: 'signature', processingEnabled: true, metadataMode: 'MODEL', embeddingEnabled }),
  } } })
  return { wrapper, api, response }
}

describe('AssetVersionsPanel', () => {
  it('语义索引需单独声明，不能从问答选段或来源版本继承', async () => {
    const { wrapper } = advicePanel(true)
    await flushPromises()
    const form = wrapper.get('.new-version form')
    const option = form.get<HTMLInputElement>('input[value=AI_EMBEDDING]')
    await form.get('input[value=AI_QA]').setValue(true)
    expect(option.element.checked).toBe(false)
    expect(form.text()).toContain('自动将完整提取的正文分段交给本机向量服务')
    await option.setValue(true)
    expect(option.element.checked).toBe(true)
    wrapper.unmount()
    const disabled = advicePanel()
    await flushPromises()
    expect(disabled.wrapper.find('input[value=AI_EMBEDDING]').exists()).toBe(false)
    disabled.wrapper.unmount()
  })
  it('仅带入勾选的摘要和标签，保留原有标签与类型，允许改写且不继承许可', async () => {
    const { wrapper, api } = advicePanel()
    await flushPromises()
    const form = wrapper.get('.new-version form')
    await form.get('.version-form-grid select').setValue(version.id)
    await form.get('input[type=checkbox]').setValue(true)
    const tags = form.get<HTMLInputElement>('.version-form-grid > label:nth-of-type(2) input')
    await tags.setValue('原标签')
    await form.get('textarea').setValue('手工输入')
    expect(api.suggestMetadata).not.toHaveBeenCalled()
    await form.get('.suggestions button').trigger('click')
    await flushPromises()
    expect(api.suggestMetadata).toHaveBeenCalledExactlyOnceWith('workspace', 'asset', version.id, file.fileId, expect.any(AbortSignal))
    const options = form.findAll('.suggestions input')
    expect(options.every(option => !(option.element as HTMLInputElement).checked)).toBe(true)
    expect(form.text()).toContain('模型自评 71/100')
    expect(form.text()).toContain('只参考了部分正文')
    await options[0]!.setValue(true)
    await options[2]!.setValue(true)
    await form.get('.suggestions fieldset button.secondary').trigger('click')
    expect(api.createVersion).not.toHaveBeenCalled()
    expect(form.get<HTMLTextAreaElement>('textarea').element.value).toBe('检查滤网')
    expect(tags.element.value).toBe('原标签，维护')
    await form.get('textarea').setValue('人工确认后的文字')
    await form.trigger('submit')
    await flushPromises()
    expect(api.createVersion.mock.calls[0][3]).toMatchObject({ summary: '人工确认后的文字', typeCode: 'document', tags: ['原标签', '维护'], suggestionId: 'run',
      sourceLicense: { purposes: ['INTERNAL'], evidence: '' } })
    expect(api.createVersion.mock.calls[0][4]).toBe(version.id)
    await form.get('.notice button').trigger('click')
    expect(tags.element.value).toBe('原标签')
    expect(form.get<HTMLTextAreaElement>('textarea').element.value).toBe('手工输入')
    wrapper.unmount()
  })

  it('切换修订来源、取消文件选择和撤权时中止请求，迟到响应不能覆盖手工填写', async () => {
    for (const change of ['source', 'file', 'permission']) {
      const { wrapper, api, response } = advicePanel()
      let finish!: (result: unknown) => void
      api.suggestMetadata.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      await flushPromises()
      const form = wrapper.get('.new-version form')
      await form.get('.version-form-grid select').setValue(version.id)
      await form.get('input[type=checkbox]').setValue(true)
      await form.get('textarea').setValue('手填')
      await form.get('.suggestions button').trigger('click')
      if (change === 'file') await form.get('input[type=checkbox]').setValue(false)
      else if (change === 'source') await form.get('.version-form-grid select').setValue('')
      else await wrapper.setProps({ permissions: ['ASSET_READ', 'ASSET_WRITE'] })
      expect(api.suggestMetadata.mock.calls[0][4].aborted).toBe(true)
      finish(response)
      await flushPromises()
      expect(form.text()).not.toContain('检查滤网')
      expect(form.get<HTMLTextAreaElement>('textarea').element.value).toBe('手填')
      expect(api.createVersion).not.toHaveBeenCalled()
      wrapper.unmount()
    }
  })

  it('消息直接定位首屏外的受派版本，目标无权时不回落到其他版本', async () => {
    for (const denied of [false, true]) {
      const api = { listVersions: vi.fn().mockResolvedValue({ ...page([version]), hasMore: true }),
        getVersion: denied ? vi.fn().mockRejectedValue(new Error('版本不存在')) : vi.fn().mockResolvedValue({ ...version, id: 'older', content: { ...version.content, title: '指定稿件' } }),
        versionDecisions: vi.fn().mockResolvedValue(page([])) }
      const wrapper = mount(AssetVersionsPanel, { props: { api: api as unknown as PlatformApi, workspaceId: 'workspace', asset, files: [file], userId: 'reviewer', permissions: ['ASSET_READ'], operator: false, initialVersionId: 'older' } })
      await flushPromises()
      expect(api.getVersion).toHaveBeenCalledExactlyOnceWith('workspace', 'asset', 'older')
      if (denied) {
        expect(wrapper.text()).toContain('版本不存在')
        expect(api.versionDecisions).not.toHaveBeenCalled()
        expect(wrapper.find('.version-detail').exists()).toBe(false)
      } else {
        expect(wrapper.get('.version-detail').text()).toContain('指定稿件')
        expect(api.versionDecisions).toHaveBeenCalledExactlyOnceWith('workspace', 'asset', 'older')
      }
      wrapper.unmount()
    }
  })
  it('新稿与计划共用资料类型和本地渠道，允许自定义编码且保留内部用途', async () => {
    const { api, wrapper } = setup([], ['ASSET_READ', 'ASSET_WRITE'])
    await flushPromises()
    const form = wrapper.get('.new-version form')
    expect(form.get<HTMLInputElement>('[aria-label="资料类型"]').element.value).toBe('document')
    expect(form.get<HTMLInputElement>('[aria-label="允许渠道（逗号分隔）"]').element.value).toBe('LOCAL')
    await form.get('[aria-label="资料类型"]').setValue('SKU.Photo-1')
    await form.get('input[type=checkbox]').setValue(true)
    api.createVersion.mockRejectedValueOnce(new Error('超时'))
    await form.trigger('submit')
    await flushPromises()
    expect(api.createVersion.mock.calls[0]![3]).toMatchObject({ typeCode: 'SKU.Photo-1', sourceLicense: { channels: ['LOCAL'], purposes: ['INTERNAL'] } })
    wrapper.unmount()
  })

  it('手动修订可带入可见版本的类型与业务字段，不继承权利证据和附件勾选', async () => {
    const source = { ...version, content: { ...version.content, businessFields: { SKU: '001' } } }
    const { api, wrapper } = setup([source], ['ASSET_READ', 'ASSET_WRITE'])
    await flushPromises()
    await wrapper.get('.new-version button.quiet').trigger('click')
    const form = wrapper.get('.new-version form')
    expect(form.get<HTMLInputElement>('[aria-label="字段值 1"]').element.value).toBe('001')
    expect(form.get<HTMLInputElement>('input[type=checkbox]').element.checked).toBe(false)
    await form.get('input[type=checkbox]').setValue(true)
    api.createVersion.mockRejectedValueOnce(new Error('超时'))
    await form.trigger('submit')
    await flushPromises()
    expect(api.createVersion.mock.calls[0]![3]).toMatchObject({ typeCode: 'guide', businessFields: { SKU: '001' }, sourceLicense: { evidence: '', author: '' } })
    expect(api.createVersion.mock.calls[0]![4]).toBe(version.id)
    wrapper.unmount()
  })

  it('对比只展示已授权版本的变化，附件同名仍可区分，切换比较对象不额外拉取数据', async () => {
    const older = { ...version, id: 'older', content: { ...version.content, tags: ['a', 'b'], businessFields: { SKU: 'A', 原字段: '旧' } } }
    const latest = { ...version, number: 2, previousVersionId: older.id, content: { ...version.content, tags: ['b', 'a'], fileIds: ['changed'],
      sourceLicense: { ...version.content.sourceLicense, regions: ['US'] }, businessFields: { SKU: 'B', 新字段: '新' } } }
    const { wrapper, api } = setup([latest, older, { ...older, id: 'wrong', workspaceId: 'elsewhere', content: { ...older.content, title: '跨空间' } }], ['ASSET_READ'])
    await flushPromises()
    await wrapper.get('.compare button').trigger('click')
    const compare = wrapper.get('.compare')
    expect(compare.findAll('option')).toHaveLength(1)
    expect(compare.text()).not.toContain('跨空间')
    expect(compare.text()).toContain('业务字段 · SKU')
    expect(compare.text()).toContain('原字段')
    expect(compare.text()).toContain('新字段')
    expect(compare.text()).toContain('地域')
    expect(compare.text()).not.toContain('标签')
    expect(compare.text()).not.toContain('guide.txt')
    await wrapper.setProps({ permissions: ['ASSET_READ', 'FILE_READ'], files: [file, { ...file, fileId: 'changed' }] })
    expect(compare.text()).toContain('guide.txt · changed')
    expect(compare.text()).toContain('guide.txt · file')
    expect(api.listVersions).toHaveBeenCalledOnce()
    await wrapper.get('.version-toolbar select').setValue('older')
    expect(wrapper.find('.compare dl').exists()).toBe(false)
    wrapper.unmount()
  })

  it('附件失败时不能用旧勾选提交新版本，恢复后仍保留填写内容', async () => {
    const { wrapper, api } = setup([], ['ASSET_READ', 'ASSET_WRITE'])
    await flushPromises()
    await wrapper.get('.new-version input').setValue('准备中的版本')
    await wrapper.get('.new-version input[type="checkbox"]').setValue(true)
    await wrapper.setProps({ files: [], filesError: '暂不可用' })
    expect(wrapper.get('.new-version').text()).toContain('返回文件区刷新状态')
    expect(wrapper.get('.new-version button[type="submit"]').attributes('disabled')).toBeDefined()
    await wrapper.get('.new-version form').trigger('submit')
    expect(api.createVersion).not.toHaveBeenCalled()
    await wrapper.setProps({ files: [file], filesError: '' })
    expect((wrapper.get('.new-version input').element as HTMLInputElement).value).toBe('准备中的版本')
    expect(wrapper.get('.new-version button[type="submit"]').attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('只看文件时不查版本或审核人，首次打开版本后切回文件再进入保留未提交输入', async () => {
    const api = { listVersions: vi.fn().mockResolvedValue(page([])), listReviewers: vi.fn().mockResolvedValue(page([])) }
    const wrapper = mount(AssetDetailPanel, {
      props: { asset, assetFiles: [], assetFilesHasMore: false, canReadFiles: true, fileBusy: false },
      slots: { default: () => h(AssetVersionsPanel, { api: api as unknown as PlatformApi, workspaceId: 'workspace', asset,
        files: [], userId: 'author', permissions: ['ASSET_READ', 'ASSET_WRITE'], operator: false }) },
    })
    await flushPromises()
    expect(api.listVersions).not.toHaveBeenCalled()
    expect(api.listReviewers).not.toHaveBeenCalled()
    const [files, versions] = wrapper.findAll('.detail-switch button')
    await versions!.trigger('click')
    await flushPromises()
    await wrapper.get('.new-version input').setValue('未提交的新稿')
    await files!.trigger('click')
    await versions!.trigger('click')
    await flushPromises()
    expect((wrapper.get('.new-version input').element as HTMLInputElement).value).toBe('未提交的新稿')
    expect(api.listVersions).toHaveBeenCalledTimes(1)
    expect(api.listReviewers).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('审核人列表按需加载下一页，失败可重试并保留选择，撤权后丢弃旧响应', async () => {
    const { wrapper, api } = setup([version], ['ASSET_READ'])
    expect(api.listReviewers).not.toHaveBeenCalled()
    api.listReviewers.mockResolvedValue({ ...page([{ id: 'reviewer', displayName: '审核甲' }]), hasMore: true })
    await wrapper.setProps({ permissions: ['ASSET_READ', 'ASSET_WRITE'] })
    await flushPromises()
    const more = () => wrapper.findAll('button').find(button => button.text() === '加载更多审核人')
    expect(more()).toBeDefined()
    expect(api.listReviewers).toHaveBeenCalledExactlyOnceWith('workspace', 'asset', 0)
    await wrapper.get('.version-action-form select').setValue('reviewer')
    api.listReviewers.mockRejectedValueOnce(new Error('审核列表暂不可用'))
    await more()!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('审核列表暂不可用')
    api.listReviewers.mockResolvedValueOnce({ ...page([{ id: 'b', displayName: '审核乙' }]), hasMore: true })
    await wrapper.findAll('button').find(button => button.text() === '重试加载审核人')!.trigger('click')
    await flushPromises()
    expect(api.listReviewers).toHaveBeenLastCalledWith('workspace', 'asset', 1)
    expect(wrapper.get('.version-action-form select').text()).toContain('审核乙')
    expect((wrapper.get('.version-action-form select').element as HTMLSelectElement).value).toBe('reviewer')
    let finish!: () => void
    api.listReviewers.mockImplementationOnce(() => new Promise(resolve => {
      finish = () => resolve(page([{ id: 'c', displayName: '不可见审核人' }]))
    }))
    await more()!.trigger('click')
    await wrapper.setProps({ permissions: ['ASSET_READ'] })
    finish()
    await flushPromises()
    expect(wrapper.find('.version-action-form').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('不可见审核人')
    wrapper.unmount()
  })

  it('按正式版指针分组，历史许可时间按空间显示且结束时刻不包含在内', async () => {
    const formal = { ...version, id: 'formal', status: 'PUBLISHED' as const }
    const { wrapper, api } = setup([{ ...version, number: 3 }, { ...formal, number: 2 }, { ...formal, id: 'past' }], ['ASSET_READ'])
    await wrapper.setProps({ asset: { ...asset, currentVersionId: 'formal' }, timezone: 'Asia/Shanghai' })
    await flushPromises()
    expect(wrapper.findAll('optgroup').map(group => group.attributes('label'))).toEqual(['当前正式版', '待处理稿件', '历史版本'])
    expect(wrapper.get('optgroup[label="当前正式版"] option').attributes('value')).toBe('formal')
    expect(wrapper.get('.version-facts').text()).toContain('2026-01-01 08:00:00 至 2027-01-01 08:00:00（结束时间不含）')
    expect(api.listReviewers).not.toHaveBeenCalled()
    wrapper.unmount()
  })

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
