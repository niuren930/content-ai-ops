import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import LocalFilePreview from './LocalFilePreview.vue'

/** jsdom 不实现原生模态窗口，保留组件真实的读取、渲染与关闭事件。 */
async function preview(file: File) {
  const wrapper = mount(LocalFilePreview, { props: { file } })
  const dialog = wrapper.get('dialog').element as HTMLDialogElement
  dialog.showModal = vi.fn()
  await wrapper.get('.preview-link').trigger('click')
  expect(dialog.showModal).toHaveBeenCalledOnce()
  return wrapper
}

afterEach(() => { vi.unstubAllGlobals() })

describe('本地文件预览', () => {
  it('Markdown 使用纯文本和限长读取，不执行其中的标记', async () => {
    const start = '<img src="image.png">'
    const wrapper = await preview(new File([start, 'x'.repeat(40000)], '文章.md'))
    await vi.waitFor(() => expect(wrapper.get('pre').text()).toHaveLength(32768))
    expect(wrapper.get('pre').text()).toContain(start)
    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.text()).toContain('仅显示开头')
    wrapper.unmount()
  })

  it('关闭媒体预览或离开页面时及时释放地址', async () => {
    const createObjectURL = vi.fn().mockReturnValueOnce('blob:one').mockReturnValueOnce('blob:two')
    const revokeObjectURL = vi.fn()
    vi.stubGlobal('URL', { createObjectURL, revokeObjectURL })
    const wrapper = await preview(new File(['image'], '照片.PNG'))
    expect(wrapper.get('img').attributes('src')).toBe('blob:one')
    await wrapper.get('dialog').trigger('close')
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:one')
    expect(wrapper.find('img').exists()).toBe(false)
    await wrapper.get('.preview-link').trigger('click')
    wrapper.unmount()
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:two')
  })

  it('不支持的格式仅展示文件信息，零字节文件明确提示', async () => {
    const wrapper = await preview(new File(['<html>'], '内容.html'))
    expect(wrapper.text()).toContain('此格式仅显示文件信息')
    expect(wrapper.find('object').exists()).toBe(false)
    wrapper.unmount()
    const empty = await preview(new File([], '空文件.txt'))
    expect(empty.text()).toContain('文件为空')
    empty.unmount()
  })
})
