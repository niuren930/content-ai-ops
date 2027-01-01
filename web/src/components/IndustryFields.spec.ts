import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import type { ContentTypeRule } from '../types/api'
import { contentCatalogKey } from '../composables/useContentTypes'
import BusinessFieldsEditor from './BusinessFieldsEditor.vue'
import ContentTypesPanel from './ContentTypesPanel.vue'
import QualityHistory from './QualityHistory.vue'
import type { PlatformApi } from '../api/platform'

/** 模拟目录已切换，制作单仍引用旧的字段规则。 */
const frozen: ContentTypeRule = {
  code: 'demo.guide', name: '对客手册', revision: 2, enabled: true, checks: [],
  fields: ['region', 'review_code', 'source_note'].map(name => ({ name, required: name === 'region', kind: 'TEXT', options: [] })),
  industry: { module: 'demo', epoch: 3, behavior: 1, qualityRule: 'demo.check', labels: { review_code: '审核编号' }, searchable: ['region'], exportable: ['region'],
    submitRequired: ['review_code'], publishRequired: ['source_note'] },
}
/** 当前目录与旧稿的修订号和字段数量均不同。 */
const directory = { rules: ref([{ ...frozen, revision: 4, fields: frozen.fields.slice(0, 1) }]), loading: ref(false), error: ref(''), reload: vi.fn() }
/** 在独立挂载的子组件中提供空间目录。 */
const global = { provide: { [contentCatalogKey as symbol]: directory } }

describe('行业表单和核查依据', () => {
  it('制作使用冻结配置并锁住派单条件，补充证据时保留原字段', async () => {
    const wrapper = mount(BusinessFieldsEditor, { global, props: { code: frozen.code, frozenRule: frozen, disabled: false,
      modelValue: [{ name: 'region', value: 'EAST' }], locked: ['region'] } })
    expect(wrapper.text()).toContain('第 2 版')
    expect(wrapper.text()).toContain('送审必填')
    expect(wrapper.text()).toContain('入库必填')
    expect(wrapper.get('[aria-label="region"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[aria-label="审核编号"]').setValue('SALE-0001')
    expect(wrapper.emitted('update:modelValue')).toEqual([[[{ name: 'region', value: 'EAST' }, { name: 'review_code', value: 'SALE-0001' }]]])
    wrapper.unmount()
  })
  it('需求只列可筛选字段，切换为普通表单时恢复当前目录', async () => {
    const wrapper = mount(BusinessFieldsEditor, { global, props: { code: frozen.code, frozenRule: frozen, matching: true, disabled: false, modelValue: [] } })
    expect(wrapper.findAll('input').map(item => item.attributes('aria-label'))).toEqual(['region'])
    expect(wrapper.text()).not.toContain('review_code')
    await wrapper.setProps({ frozenRule: undefined, matching: false })
    expect(wrapper.text()).toContain('第 4 版')
    wrapper.unmount()
  })
  it('管理员不能把行业定义编辑或导出成普通模板', async () => {
    const wrapper = mount(ContentTypesPanel, { global, props: { workspaceId: 'ws', api: {} as PlatformApi } })
    await flushPromises()
    expect(wrapper.get('.entry').text()).toContain('由 demo 管理')
    expect(wrapper.findAll('.entry button')).toHaveLength(0)
    wrapper.unmount()
  })
  it('行业建议以普通文本展示，明确标记人工复核并在切换时清空', async () => {
    const wrapper = mount(QualityHistory, { props: { checks: [{ action: 'SUBMIT', checkedAt: '2026-01-01T01:00:00Z', epoch: 3,
      rule: 'demo.check', findings: [{ key: 'demo.check', subjectId: 'draft', templateRevision: 1, severity: 'REVIEW', result: 'VERIFY',
        evidence: 'review_code', messageKey: 'verify', suggestedFix: '<em>核对编号</em>' }] }] } })
    expect(wrapper.text()).toContain('人工复核 · review_code')
    expect(wrapper.text()).toContain('<em>核对编号</em>')
    expect(wrapper.find('em').exists()).toBe(false)
    await wrapper.setProps({ checks: [] })
    expect(wrapper.text()).toBe('')
    wrapper.unmount()
  })
})
