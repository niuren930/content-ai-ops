import { flushPromises, mount } from '@vue/test-utils'
import { ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client'
import type { PlatformApi } from '../api/platform'
import type { ContentTypeRule } from '../types/api'
import { contentCatalogKey } from '../composables/useContentTypes'
import ContentTypesPanel from './ContentTypesPanel.vue'

/** 独立模拟并发编辑，不依赖其他业务面板的加载顺序。 */
function panel() {
  const rules = ref<ContentTypeRule[]>([{ code: 'paper', name: '试卷', enabled: true, revision: 1, fields: [], checks: [] }])
  const saveContentType = vi.fn(async (_workspace: string, rule: ContentTypeRule) => ({ ...rule, revision: rule.revision + 1 }))
  const saved = vi.fn((_workspace: string, rule: ContentTypeRule) => { rules.value = [rule] })
  const directory = { rules, loading: ref(false), error: ref(''), reload: vi.fn(), saved }
  const wrapper = mount(ContentTypesPanel, { props: { workspaceId: 'class', api: { saveContentType } as unknown as PlatformApi },
    global: { provide: { [contentCatalogKey as symbol]: directory } } })
  return { wrapper, rules, saveContentType, saved }
}

describe('管理工作空间资料类型', () => {
  it('内置模板可预览，取消后恢复原样，保存只携带当前配置', async () => {
    const { wrapper, saveContentType } = panel()
    await wrapper.get('.example-list button').trigger('click')
    await wrapper.get('[aria-label="字段名 1"]').setValue('货号')
    await wrapper.get('.actions .secondary').trigger('click')
    expect(saveContentType).not.toHaveBeenCalled()
    await wrapper.get('.example-list button').trigger('click')
    expect((wrapper.get('[aria-label="字段名 1"]').element as HTMLInputElement).value).toBe('SKU')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(saveContentType).toHaveBeenCalledExactlyOnceWith('class', expect.objectContaining({ revision: 0, code: 'main_image', enabled: true }))
    expect(saveContentType.mock.calls[0][1]).not.toHaveProperty('format')
    expect(wrapper.text()).toContain('已保存「商品主图」第 1 版')
    wrapper.unmount()
  })
  it('拒绝带空间标识或多余嵌套属性的模板，超限文件不读取正文', async () => {
    const { wrapper, saveContentType } = panel()
    const data = { format: 'content-ai-ops.content-type.v1', code: 'exam', name: '试卷', fields: [], checks: [] }
    const input = wrapper.get('input[type=file]')
    const read = vi.fn()
    for (const extra of [{ workspaceId: 'x' }, { fields: [{ name: '字段', kind: 'TEXT', required: true, options: [], value: '额外' }] }, { checks: [{ code: 'CHECK', label: '规则', extra: false }] }]) {
      read.mockResolvedValueOnce(JSON.stringify({ ...data, ...extra }))
      Object.defineProperty(input.element, 'files', { configurable: true, value: [{ size: 180, text: read }] })
      await input.trigger('change')
      await flushPromises()
      expect(wrapper.get('[role=alert]').text()).toContain('格式无效')
    }
    Object.defineProperty(input.element, 'files', { value: [{ size: 262145, text: read }] })
    await input.trigger('change')
    expect(wrapper.text()).toContain('最大 256 KiB')
    expect(read).toHaveBeenCalledTimes(3)
    expect(saveContentType).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('异地修改后保留未提交的输入，刷新目录后阻止过期覆盖', async () => {
    const { wrapper, rules, saveContentType, saved } = panel()
    await wrapper.get('[aria-label="编辑 试卷"]').trigger('click')
    await wrapper.get('.config-grid input').setValue('模拟试卷')
    saveContentType.mockRejectedValueOnce(new ApiError('类型已变更', 409, 'CONFLICT', 'request'))
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).toContain('类型已变更')
    expect(rules.value[0].name).toBe('试卷')
    rules.value = [{ ...rules.value[0], revision: 2 }]
    await flushPromises()
    expect(wrapper.get('.actions .primary').attributes('disabled')).toBeDefined()
    expect((wrapper.get('.config-grid input').element as HTMLInputElement).value).toBe('模拟试卷')
    await wrapper.get('form').trigger('submit')
    expect(saveContentType).toHaveBeenCalledTimes(1)
    expect(saved).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('停用和恢复均新增修订，撤权时保留表单且不更新目录', async () => {
    const { wrapper, rules, saveContentType } = panel()
    for (const enabled of [false, true]) {
      await wrapper.get('[aria-label="编辑 试卷"]').trigger('click')
      await wrapper.get('input[type=checkbox]').setValue(enabled)
      await wrapper.get('form').trigger('submit')
      await flushPromises()
      expect(rules.value[0]).toMatchObject({ enabled, revision: enabled ? 3 : 2 })
    }
    await wrapper.get('[aria-label="编辑 试卷"]').trigger('click')
    saveContentType.mockRejectedValueOnce(new ApiError('无权操作', 403, 'FORBIDDEN', 'request'))
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role=alert]').text()).toContain('无权操作')
    expect(wrapper.find('form').exists()).toBe(true)
    expect(rules.value[0].revision).toBe(3)
    wrapper.unmount()
  })
})
