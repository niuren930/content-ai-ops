import type { ContentTypeRule } from '../types/api'

/** 新建表单共用编码。历史自定义值按原样提交，不通过名称猜测许可范围。 */
export const defaultType = 'document'
/** 本地受控领取的渠道编码，与计划、许可和导入样例一致。 */
export const localChannel = 'LOCAL'
/** 资料用途默认收窄到内部，发放到外部必须明确选择。 */
export const defaultPurpose = 'INTERNAL'

/** 资料类型建议不限制已有空间使用自己的编码。 */
export const contentTypes = {
  [defaultType]: '普通文档', guide: '指南', case: '案例', poster: '宣传海报',
  main_image: '商品主图', training: '培训资料', manual: '使用说明书',
}
/** 渠道建议只列出平台现有的本地入口。 */
export const channels = { [localChannel]: '本地受控入口' }
/** 许可用途的业务名称，与接口枚举逐项对应。 */
export const purposes = { INTERNAL: '内部使用', EXTERNAL: '对外发放', RESTRICTED: '受限使用' }
/** 仅在许可声明中使用，不能当作面向受众的发布用途。 */
export const licensePurposes = { ...purposes, AI_METADATA: 'AI 辅助整理', AI_QA: 'AI 问答选段', AI_EMBEDDING: '语义索引' }
/** 版本与制作单共用验收文案，未登记的验收项显示原编码。 */
export const acceptanceLabels = { CONTENT_CORRECT: '内容准确完整', FORMAT_READABLE: '格式完整可读', PURPOSE_MATCH: '符合目标用途' }

/** 精确匹配并排除原型属性，保留自定义编码的大小写。 */
export function dictionaryLabel(dictionary: Record<string, string>, code: string) {
  return Object.hasOwn(dictionary, code) ? dictionary[code] : code
}

/** 已知类型同时展示编码，便于核对 CSV 和区分自定义同名项。 */
export function typeLabel(code: string, rule?: ContentTypeRule | null) {
  if (rule?.code === code) return rule.name + '（' + code + ' · 第 ' + rule.revision + ' 版）'
  const name = dictionaryLabel(contentTypes, code)
  return name === code ? code : name + '（' + code + '）'
}

/** 渠道名称与编码同时展示，历史上以中文作为编码的渠道仍独立可辨。 */
export function channelLabel(code: string) {
  const name = dictionaryLabel(channels, code)
  return name === code ? code : name + '（' + code + '）'
}

/** 逐项审核表单使用可读名称，提交时仍以原键保存。 */
export function itemLabel(code: string, rule?: ContentTypeRule | null) {
  return rule?.checks.find(check => check.code === code)?.label ?? dictionaryLabel(acceptanceLabels, code)
}
