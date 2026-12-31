import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { AssetFile } from '../types/api'
import type { PlatformApi } from '../api/platform'
import AssetViewer from './AssetViewer.vue'

/** 两个资产的代表附件，响应可能与扩展名不一致。 */
const photo = { workspaceId: 's', assetId: 'a', fileId: '1', originalName: '山.png', mimeType: 'image/png',
  sizeBytes: 1024, securityStatus: 'CLEAN', lifecycleStatus: 'ACTIVE' } as AssetFile
const note = { ...photo, assetId: 'b', fileId: '2', originalName: '讲稿.docx' }

/** jsdom 的原生模态框仅模拟打开状态，媒体地址由测试记录。 */
function setup(files = [photo, note]) {
  const previewAssetFile = vi.fn()
  const wrapper = mount(AssetViewer, { attachTo: document.body, props: { api: { previewAssetFile } as unknown as PlatformApi,
    workspaceId: 's', files, busy: false, catalog: true } })
  const dialog = wrapper.get('dialog').element
  dialog.showModal = vi.fn(() => { dialog.open = true })
  dialog.close = vi.fn(() => { dialog.open = false })
  return { wrapper, dialog, previewAssetFile }
}

describe('在线浏览', () => {
  it('离开首份文件立即取消，迟到响应不会覆盖新文件，详情定位当前内容', async () => {
    const { wrapper, dialog, previewAssetFile } = setup()
    let complete!: (blob: Blob) => void
    previewAssetFile.mockReturnValueOnce(new Promise<Blob>(resolve => { complete = resolve }))
      .mockResolvedValueOnce(new Blob(['<script>示例</script>'], { type: 'text/plain;charset=utf-8' }))
    wrapper.vm.open(photo)
    await flushPromises()
    expect(dialog.open).toBe(true)
    expect(previewAssetFile).toHaveBeenCalledTimes(1)
    await wrapper.get('dialog').trigger('keydown', { key: 'ArrowRight' })
    expect(previewAssetFile.mock.calls[0]![4].aborted).toBe(true)
    expect(previewAssetFile).toHaveBeenLastCalledWith('s', 'b', '2', false, expect.any(AbortSignal))
    await vi.waitFor(() => expect(wrapper.get('pre').text()).toBe('<script>示例</script>'))
    complete(new Blob(['过期内容'], { type: 'text/plain' }))
    await flushPromises()
    expect(wrapper.find('script').exists()).toBe(false)
    expect(wrapper.get('pre').text()).toBe('<script>示例</script>')
    expect(wrapper.get('.paper p').text()).toContain('文字摘录')
    await wrapper.get('[aria-label="下载原件"]').trigger('click')
    expect(wrapper.emitted('download')).toEqual([[note]])
    await wrapper.get('[aria-label="查看内容详情"]').trigger('click')
    expect(wrapper.emitted('detail')).toEqual([['b']])
    expect(dialog.open).toBe(false)
    wrapper.unmount()
  })

  it('缩略图只有当前项进入 Tab 序列，方向键沿序列移动且播报完整文件名', async () => {
    const { wrapper, previewAssetFile } = setup()
    previewAssetFile.mockResolvedValue(new Blob(['讲稿'], { type: 'text/plain' }))
    try {
      wrapper.vm.open(photo)
      await flushPromises()
      const first = wrapper.get<HTMLButtonElement>('nav button')
      first.element.focus()
      await first.trigger('keydown', { key: 'ArrowRight' })
      await flushPromises()
      const buttons = wrapper.findAll('nav button')
      expect(buttons.map(button => button.attributes('tabindex'))).toEqual(['-1', '0'])
      expect(document.activeElement).toBe(buttons[1]!.element)
      expect(wrapper.get('[aria-live="polite"]').text()).toContain(note.originalName)
      await buttons[1]!.trigger('keydown', { key: 'Home' })
      await flushPromises()
      expect(document.activeElement).toBe(first.element)
      await first.trigger('keydown', { key: 'End' })
      await flushPromises()
      expect(document.activeElement).toBe(buttons[1]!.element)
    } finally {
      wrapper.unmount()
    }
  })

  it('拒绝网页响应，重新加载成功后支持旋转和缩放，关闭销毁临时地址', async () => {
    const { wrapper, previewAssetFile } = setup()
    previewAssetFile.mockResolvedValueOnce(new Blob(['abc'], { type: 'text/html' }))
      .mockResolvedValueOnce(new Blob(['png'], { type: 'image/png' }))
    const revoke = vi.fn()
    vi.stubGlobal('URL', class extends URL { static override createObjectURL = () => 'blob:photo'; static override revokeObjectURL = revoke })
    try {
      wrapper.vm.open(photo)
      await flushPromises()
      expect(wrapper.get('[role=alert]').text()).toContain('暂不支持')
      await wrapper.get('.failure button').trigger('click')
      await flushPromises()
      await wrapper.get('[aria-label="放大"]').trigger('click')
      await wrapper.get('[aria-label="顺时针旋转"]').trigger('click')
      expect(wrapper.get('.canvas img').attributes('style')).toContain('rotate(90deg) scale(1.25)')
      await wrapper.get('[aria-label="适应窗口"]').trigger('click')
      expect(wrapper.get('.canvas img').attributes('style')).toContain('rotate(0deg) scale(1)')
      await wrapper.get('.close').trigger('click')
      expect(wrapper.find('.canvas').exists()).toBe(false)
      expect(revoke).toHaveBeenCalledWith('blob:photo')
      expect(previewAssetFile.mock.calls[1]![4].aborted).toBe(true)
    } finally {
      wrapper.unmount()
      vi.unstubAllGlobals()
    }
  })

  it('跨空间、扫描中和已归档附件不可打开，更新列表立即关闭当前内容', async () => {
    const files: AssetFile[] = [{ ...photo, workspaceId: 'other' }, { ...note, securityStatus: 'SCANNING' },
      { ...photo, fileId: '3', lifecycleStatus: 'ARCHIVED' }]
    const { wrapper, dialog, previewAssetFile } = setup(files)
    files.forEach(file => wrapper.vm.open(file))
    expect(dialog.showModal).not.toHaveBeenCalled()
    expect(previewAssetFile).not.toHaveBeenCalled()
    await wrapper.setProps({ files: [photo] })
    previewAssetFile.mockReturnValueOnce(new Promise(() => {}))
    wrapper.vm.open(photo)
    await wrapper.setProps({ files: [] })
    expect(dialog.open).toBe(false)
    expect(previewAssetFile.mock.calls[0]![4].aborted).toBe(true)
    wrapper.unmount()
  })
})
