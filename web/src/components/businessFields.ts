import type { ContentField, ContentTypeRule } from '../types/api'

/** 与服务端一致，限制单个版本的短文本元数据数量。 */
export const maxBusinessFields = 20

/** 编辑期间允许暂时留空和重名，提交时统一检查，避免覆盖其他行。 */
export interface FieldRow {
  /** 字段名与需求精确匹配，支持中文。 */
  name: string
  /** 字段值保留大小写和前导零。 */
  value: string
}

/** 从不可变快照创建独立表单，不直接修改已有版本或需求。 */
export function fieldRows(fields?: Record<string, string>): FieldRow[] {
  return Object.entries(fields ?? {}).map(([name, value]) => ({ name, value }))
}

/** 切换类型或修订后，控件无法显示的旧值仍保留在草稿中，直到用户主动修正。 */
export function invalidFieldValue(field: ContentField, input: string) {
  const value = input.trim()
  if (!value) return false
  switch (field.kind) {
    case 'BOOLEAN': return !['true', 'false'].includes(value)
    case 'SINGLE': return !field.options.includes(value)
    case 'MULTI': {
      const selected = value.split(/[;；]/).map(item => item.trim())
      return new Set(selected).size !== selected.length || selected.some(item => !field.options.includes(item))
    }
    case 'NUMBER': return !/^-?[0-9]+(\.[0-9]+)?$/.test(value)
    case 'DATE': {
      if (!/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value) || value.startsWith('0000')) return true
      const date = new Date(value + 'T00:00:00Z')
      return !Number.isFinite(date.getTime()) || date.toISOString().slice(0, 10) !== value
    }
    default: return false
  }
}

/** 所有提交入口共用校验。不能把空值或重复条件悄悄转换成更宽的匹配范围。 */
export function fieldSnapshot(rows: FieldRow[], rule?: ContentTypeRule) {
  if (rule && !rule.enabled) throw new Error('资料类型已停用，请重新选择。')
  if (rows.length > maxBusinessFields) throw new Error('业务字段最多 20 项。')
  const fields = new Map<string, string>()
  for (const row of rows) {
    const name = row.name.trim()
    const value = row.value.trim()
    if (!name || !value || [...name].length > 64 || [...value].length > 256) {
      throw new Error('请完整填写业务字段或移除空行。字段名最多 64 字，值最多 256 字。')
    }
    if (fields.has(name)) throw new Error('业务字段名不能重复。')
    fields.set(name, value)
  }
  if (rule) {
    for (const field of rule.fields) {
      if (field.required && !fields.has(field.name)) throw new Error('请填写必填字段「' + field.name + '」。')
      if (invalidFieldValue(field, fields.get(field.name) ?? '')) throw new Error('请核对「' + field.name + '」的格式或选项。')
    }
    if ([...fields.keys()].some(key => !rule.fields.some(item => item.name === key))) throw new Error('请核对不属于当前资料类型的字段。')
  }
  return Object.fromEntries(fields)
}

/** 展示快照文字，字段只作为文本渲染。 */
export function fieldSummary(fields?: Record<string, string>, rule?: ContentTypeRule | null) {
  return fieldRows(fields).map(row => {
    const label = rule?.industry?.labels?.[row.name] ?? row.name
    const boolean = rule?.industry && rule.fields.some(item => item.name === row.name && item.kind === 'BOOLEAN')
    const value = boolean && row.value === 'true' ? '是' : boolean && row.value === 'false' ? '否' : row.value
    return label + ' = ' + value
  }).join(' · ')
}

/** CSV 预览只提取标记为业务字段的原始列，空白单元格不作匹配依据。 */
export function importedFields(row?: Record<string, string>) {
  const prefix = 'field.'
  return Object.fromEntries(Object.entries(row ?? {}).filter(([key, value]) => key.startsWith(prefix) && value.trim())
    .map(([key, value]) => [key.slice(prefix.length).trim(), value.trim()]))
}
