import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import UploadIntake from './UploadIntake.vue'

/** 真正挂到文档，检查行被移除后是否仍能用键盘继续选择文件。 */
describe('上传选择的键盘操作', () => {
  it('从末行退到前一行，清空后回到文件选择器并播报数量', async () => {
    const files = [new File(['a'], '讲稿.txt'), new File(['b'], '案例.txt')]
    const wrapper = mount(UploadIntake, { attachTo: document.body, props: { files, disabled: false } })
    try {
      const last = wrapper.get<HTMLButtonElement>('[aria-label="移除 案例.txt"]')
      last.element.focus()
      await last.trigger('click')
      await wrapper.setProps({ files: files.slice(0, 1) })
      await flushPromises()
      expect(document.activeElement).toBe(wrapper.get('[aria-label="移除 讲稿.txt"]').element)
      const clear = wrapper.get<HTMLButtonElement>('.selection-summary button')
      clear.element.focus()
      await clear.trigger('click')
      await wrapper.setProps({ files: [] })
      await flushPromises()
      expect(document.activeElement).toBe(wrapper.get('input[type="file"]').element)
      expect(wrapper.get('[role="status"]').text()).toContain('已清空')
    } finally {
      wrapper.unmount()
    }
  })

  it('同名文件按序号区分，选择器关联当前空间限制与每行风险提示', async () => {
    const name = '课程材料'.repeat(45) + '.txt'
    const files = [new File(['a'], name), new File([], name)]
    const wrapper = mount(UploadIntake, { attachTo: document.body, props: { files, disabled: false } })
    try {
      const controls = wrapper.findAll('.remove')
      expect(controls[0]!.attributes('aria-label')).not.toBe(controls[1]!.attributes('aria-label'))
      const description = wrapper.get('input[type="file"]').attributes('aria-describedby')
      expect(document.getElementById(description!)?.textContent).toContain('将文件拖到这里')
      const warning = controls[1]!.attributes('aria-describedby')
      expect(document.getElementById(warning!)?.textContent).toContain('文件为空')
      expect(wrapper.get('[role="status"]').text()).toContain('2 个文件')
      await wrapper.setProps({ disabled: true })
      expect(controls[1]!.attributes('disabled')).toBeDefined()
    } finally {
      wrapper.unmount()
    }
  })
})
