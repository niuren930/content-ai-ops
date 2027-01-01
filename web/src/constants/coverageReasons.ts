/** 计划分析和问答复用同一排除原因说明。 */
export const reasonLabels: Record<string, string> = {
  INDUSTRY_MISMATCH: '行业规则不符', INDUSTRY_REVIEW: '行业证据待核验',
  TYPE_MISMATCH: '类型不符',
  REVIEW_RULE_MISMATCH: '未按当前需求的附加要求审核',
  FIELD_MISMATCH: '业务字段缺失或不匹配', ALREADY_ALLOCATED: '已被其他需求分配，不能独占或复用',
  ASSET_WITHDRAWN: '资产已撤回',
  VERSION_NOT_PUBLISHED: '版本未入库',
  VERSION_NOT_CURRENT: '不是当前正式版',
  LICENSE_NOT_VERIFIED: '许可未核验',
  LICENSE_SCOPE_MISMATCH: '许可范围不符',
  LICENSE_PERIOD_MISMATCH: '许可期限不覆盖',
  FILE_NOT_READY: '文件未就绪',
  DUPLICATE_CONTENT: '同内容去重',
  CAPACITY_EXCEEDED: '超过目标数量',
}
