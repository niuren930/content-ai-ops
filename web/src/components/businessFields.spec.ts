import { describe, expect, it } from 'vitest'
import { fieldRows, fieldSnapshot, importedFields, invalidFieldValue } from './businessFields'

/** 核验版本字段与需求条件在转换时均保持精确语义。 */
describe('业务字段快照', () => {
  it('保留前导零、大小写和原型同名字段，独立编辑不改变已保存值', () => {
    const source = { SKU: '001', sku: '002', constructor: '测试' }
    const rows = fieldRows(source)
    rows[0]!.value = ' 003 '
    expect(fieldSnapshot(rows)).toEqual({ SKU: '003', sku: '002', constructor: '测试' })
    expect(source.SKU).toBe('001')
    expect(importedFields({ 'field.编号': ' 001 ', 'field.空字段': '', 备注: '不保存' })).toEqual({ 编号: '001' })
  })
  it('切换类型时拒绝无法显示的旧选项、无效日期和指数写法', () => {
    const field = { name: '渠道', kind: 'SINGLE' as const, required: false, options: ['门店', '自营'] }
    const rule = { code: 'item', name: '物料', fields: [field], enabled: true, checks: [], revision: 1 }
    expect(() => fieldSnapshot(fieldRows({ 渠道: '已下线' }), rule)).toThrow('核对「渠道」')
    expect(invalidFieldValue({ ...field, kind: 'MULTI' }, '门店；自营')).toBe(false)
    expect(invalidFieldValue({ ...field, kind: 'MULTI' }, '门店;门店')).toBe(true)
    expect(invalidFieldValue({ ...field, kind: 'DATE' }, '2024-02-29')).toBe(false)
    expect(invalidFieldValue({ ...field, kind: 'DATE' }, '2025-02-29')).toBe(true)
    expect(invalidFieldValue({ ...field, kind: 'NUMBER' }, '-0.1')).toBe(false)
    expect(invalidFieldValue({ ...field, kind: 'NUMBER' }, '1e3')).toBe(true)
    expect(invalidFieldValue({ ...field, kind: 'BOOLEAN' }, '否')).toBe(true)
  })
  it('拒绝空行、超限和去除空白后重复的条件，避免部分保存', () => {
    expect(() => fieldSnapshot([{ name: 'SKU', value: ' ' }])).toThrow('完整填写')
    expect(() => fieldSnapshot([{ name: 'SKU', value: 'a' }, { name: ' SKU', value: 'b' }])).toThrow('不能重复')
    expect(() => fieldSnapshot(Array.from({ length: 21 }, (_, index) => ({ name: String(index), value: '1' })))).toThrow('最多 20')
  })
})
