import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { PlatformApi } from '../api/platform'
import type { AssetFile, FileTextHit } from '../types/api'
import FileTextSearch from './FileTextSearch.vue'

/** 搜索结果按附件而非内容封面定位。 */
const file = { workspaceId: 'ws', assetId: 'entry', fileId: 'pdf', originalName: '说明书.pdf', mimeType: 'application/pdf',
  sizeBytes: 123, securityStatus: 'CLEAN', lifecycleStatus: 'ACTIVE' } as AssetFile
/** 文件内出现的标签应按纯文本显示。 */
const hit: FileTextHit = { file, assetTitle: '安装说明', before: '<img src="test">', matched: 'A-01', after: ' 操作', partial: true }
/** 模拟已通过授权过滤的进度。 */
const result = { hits: { items: [hit], hasMore: false, page: 0, size: 10 }, coverage: { searchable: 1, partial: 1, failed: 0, empty: 0, pending: 2 } }
/** 独立入口不写入目录条件，不预先读取文件。 */
function setup() {
  const searchFileText = vi.fn().mockResolvedValue(result)
  const previewAssetFile = vi.fn().mockRejectedValue(new Error('已撤回'))
  const api = { searchFileText, previewAssetFile } as unknown as PlatformApi
  const wrapper = mount(FileTextSearch, { props: { api, workspaceId: 'ws', active: true, fileBusy: false, initialQuery: 'a-01' } })
  return { wrapper, searchFileText, previewAssetFile }
}

describe('文件正文检索', () => {
  it('识别结果提示原页和低置信度，原生文字不出现识别分数', async () => {
    const { wrapper, searchFileText } = setup()
    searchFileText.mockResolvedValueOnce({ ...result, ocrEnabled: true, hits: { ...result.hits, items: [{ ...hit, ocrPage: 3, ocrConfidence: 62 }] } })
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).toContain('已启用图片与无文字层 PDF')
    expect(wrapper.get('article .hint').text()).toContain('第 3 页 · 页内平均置信度 62/100')
    expect(wrapper.get('article .hint').text()).toContain('请逐字核对原件')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).not.toContain('置信度')
    wrapper.unmount()
  })

  it('只在提交时检索，转义上下文并预览实际命中附件，失败不回退到下载', async () => {
    const { wrapper, searchFileText, previewAssetFile } = setup()
    expect(searchFileText).not.toHaveBeenCalled()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(searchFileText).toHaveBeenCalledExactlyOnceWith('ws', 'a-01', 0, 10, expect.any(AbortSignal), false)
    expect(wrapper.get('mark').text()).toBe('A-01')
    expect(wrapper.get('.snippet').text()).toContain('<img src="test">')
    expect(wrapper.find('.snippet img').exists()).toBe(false)
    expect(wrapper.text()).toContain('等待提取 2 份')
    expect(wrapper.text()).toContain('部分提取')
    expect(previewAssetFile).not.toHaveBeenCalled()
    const dialog = wrapper.get<HTMLDialogElement>('dialog').element
    dialog.showModal = vi.fn(() => { dialog.open = true })
    dialog.close = vi.fn(() => { dialog.open = false })
    await wrapper.get('article .secondary').trigger('click')
    await flushPromises()
    expect(previewAssetFile).toHaveBeenCalledExactlyOnceWith('ws', 'entry', 'pdf', false, expect.any(AbortSignal))
    expect(wrapper.get('[role=alert]').text()).toContain('已撤回')
    expect(wrapper.emitted('download')).toBeUndefined()
    wrapper.unmount()
  })
  it('修改搜索词时清理旧片段，禁止迟到结果或无关空间的正文显示', async () => {
    const { wrapper, searchFileText } = setup()
    let finish!: (value: unknown) => void
    searchFileText.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    await wrapper.get('form').trigger('submit')
    await wrapper.get('input').setValue('新关键词')
    expect(searchFileText.mock.calls[0][4].aborted).toBe(true)
    finish(result)
    await flushPromises()
    expect(wrapper.find('mark').exists()).toBe(false)
    searchFileText.mockResolvedValueOnce({ ...result, hits: { ...result.hits, items: [
      { ...hit, file: { ...file, workspaceId: 'another' } }, { ...hit, file: { ...file, securityStatus: 'INFECTED' } },
      { ...hit, file: { ...file, lifecycleStatus: 'ARCHIVED' } },
    ] } })
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).not.toContain('安装说明')
    expect(wrapper.find('mark').exists()).toBe(false)
    await wrapper.get('input').setValue('甲'.repeat(129))
    expect(wrapper.get('form button').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })
  it('只看当前正式版时重新检索，只有服务端核实版本号后展示正式标记', async () => {
    const { wrapper, searchFileText } = setup()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).toContain('其他可预览附件')
    searchFileText.mockResolvedValueOnce({ ...result, hits: { ...result.hits, items: [{ ...hit, currentVersion: 2 }] } })
    await wrapper.get('input[type=checkbox]').setValue(true)
    await flushPromises()
    expect(searchFileText).toHaveBeenLastCalledWith('ws', 'a-01', 0, 10, expect.any(AbortSignal), true)
    expect(wrapper.get('article').text()).toContain('当前正式版 v2')
    wrapper.unmount()
  })
  it('尚未提取时等待真实结果，自动刷新有次数上限，修改输入后立即停止', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { wrapper, searchFileText } = setup()
    try {
      const pending = { ...result, hits: { ...result.hits, items: [] } }
      searchFileText.mockResolvedValueOnce(pending)
      await wrapper.get('form').trigger('submit')
      await flushPromises()
      expect(wrapper.text()).toContain('每 5 秒自动检查一次')
      expect(wrapper.text()).not.toContain('暂无匹配')
      await vi.advanceTimersByTimeAsync(5000)
      await flushPromises()
      expect(wrapper.get('mark').text()).toBe('A-01')
      searchFileText.mockResolvedValue(pending)
      await wrapper.get('form').trigger('submit')
      await flushPromises()
      await vi.advanceTimersByTimeAsync(60000)
      expect(searchFileText).toHaveBeenCalledTimes(9)
      expect(wrapper.text()).toContain('稍后可手动刷新')
      await wrapper.get('form').trigger('submit')
      await flushPromises()
      await wrapper.get('input').setValue('其他内容')
      await vi.advanceTimersByTimeAsync(10000)
      expect(searchFileText).toHaveBeenCalledTimes(10)
      expect(wrapper.find('mark').exists()).toBe(false)
    } finally { wrapper.unmount(); vi.useRealTimers() }
  })
  it('从详情返回重新核对权限，撤权时不再显示旧的片段与处理进度', async () => {
    const { wrapper, searchFileText } = setup()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    await wrapper.get('article .title').trigger('click')
    expect(wrapper.emitted('detail')).toEqual([['entry']])
    await wrapper.setProps({ active: false })
    expect(wrapper.find('mark').exists()).toBe(false)
    searchFileText.mockRejectedValueOnce(new Error('读取权限已撤销'))
    await wrapper.setProps({ active: true })
    await flushPromises()
    expect(searchFileText).toHaveBeenCalledTimes(2)
    expect(wrapper.get('[role=alert]').text()).toContain('读取权限已撤销')
    expect(wrapper.text()).not.toContain('可搜索 1 份')
    expect(wrapper.find('mark').exists()).toBe(false)
    wrapper.unmount()
  })
})
