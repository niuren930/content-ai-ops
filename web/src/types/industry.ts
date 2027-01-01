/** 必须先预检，再由同一位管理员确认。 */
export type IndustryAction = 'ENABLE' | 'CONFIGURE' | 'DISABLE'

/** 可用行业规则。计划维护人只看到本空间已启用的规则。 */
export interface IndustryChoice {
  /** 模块键。 */
  key: string
  /** 模块名称。 */
  name: string
  /** 受约束的需求类型。 */
  types: string[]
  /** 可传给规则的字段白名单。 */
  fields: string[]
  /** 绑定代次。 */
  epoch: number
  /** 当前默认行为版本。 */
  behavior: number
}

/** 已装配行业能力。安装状态、版本和本空间配置。缺席时仅返回原绑定摘要。 */
export interface IndustryModule {
  /** 扩展键。 */
  key: string
  /** 扩展名称。 */
  name: string
  /** 装配代码版本，缺席时显示上次绑定版本。 */
  version: string
  /** 规则键。 */
  rule: string
  /** 同步启用的专业检查，纯覆盖模块没有此项。 */
  qualityRule?: string | null
  /** 本模块的指标名称。 */
  metrics?: string[]
  /** 本模块的报告模板名称。 */
  reports?: string[]
  /** 受控的只读工具用途。 */
  tools?: string[]
  /** 支持的行为版本。 */
  behaviors: number[]
  /** 适用需求类型。 */
  types: string[]
  /** 可传给规则的字段白名单。 */
  fields: string[]
  /** 前置模块。 */
  dependencies: string[]
  /** 未启用、已启用、模块缺席或不兼容。 */
  status: 'DISABLED' | 'ENABLED' | 'MISSING' | 'INCOMPATIBLE'
  /** 绑定代次，未配置为零。 */
  epoch: number
  /** 上次选定的行为版本。 */
  behavior?: number
  /** 最近变更的时刻。 */
  changedAt?: string
}

/** 行业变更条件。仅允许管理员预检已装配的版本，不接受代码、地址或身份。 */
export interface IndustryChange {
  /** 启用、修改默认版本或停用。 */
  action: IndustryAction
  /** 目标行为版本，停用时保持当前值。 */
  behavior: number
  /** 当前绑定代次。 */
  epoch: number
}

/** 行业影响预检。仅管理员本人可以在十分钟内确认。权限、装配、在途单据或资格水位变化后重新预检。 */
export interface IndustryPreview {
  /** 预检标识。 */
  previewId: string
  /** 目标模块。 */
  key: string
  /** 操作。 */
  action: IndustryAction
  /** 目标行为版本。 */
  behavior: number
  /** 预期代次。 */
  epoch: number
  /** 确认截止时间，不含截止时刻。 */
  expiresAt: string
  /** 当前有效需求数。 */
  requirements: number
  /** 在途制作单数。 */
  orders: number
  /** 开放或待开放清单数。 */
  releases: number
  /** 阻断原因，非空时不允许确认。 */
  blockers: string[]
}

/** 行业变更回执。相同幂等键和参数重发时返回原变更结果，最新状态另查目录。 */
export interface IndustryReceipt {
  /** 模块键。 */
  key: string
  /** 成功变更产生的代次。 */
  epoch: number
  /** 本次选择的行为版本。 */
  behavior: number
  /** 本次变更后的启用状态。 */
  enabled: boolean
  /** 关联的预检与审计对象标识。 */
  previewId: string
}

/** 行业类型修订的用途和各阶段必填条件，仅由服务端签发。 */
export interface IndustryPolicy {
  /** 行业模块键。 */
  module: string
  /** 空间配置代次。 */
  epoch: number
  /** 规则行为版本。 */
  behavior: number
  /** 专业检查键。 */
  qualityRule: string
  /** 送审必填字段。 */
  submitRequired: string[]
  /** 入库必填字段。 */
  publishRequired: string[]
  /** 允许检索和匹配的字段。 */
  searchable: string[]
  /** 可随业务明细导出的字段。 */
  exportable: string[]
  /** 行业模块提供的字段显示名，旧定义回退到编码。 */
  labels?: Record<string, string>
}

/** 已完成状态动作的检查事实，不能替代人工签字。 */
export interface QualityCheck {
  /** 送审、批准或正式入库。 */
  action: 'SUBMIT' | 'APPROVE' | 'PUBLISH'
  /** 服务端记录时间。 */
  checkedAt: string
  /** 执行时使用的原配置代次。 */
  epoch: number
  /** 专业检查键。 */
  rule: string
  /** 专业检查返回的证据位置和建议。 */
  findings: Array<{
    /** 规则标识。 */
    key: string
    /** 规则行为版本。 */
    templateRevision: number
    /** 复核或提示。 */
    severity: 'REVIEW' | 'INFO'
    /** 版本或稿件标识。 */
    subjectId: string
    /** 结果码。 */
    result: string
    /** 需核实的业务字段名。 */
    evidence: string
    /** 本地化消息键。 */
    messageKey: string
    /** 人工核查建议。 */
    suggestedFix: string
  }>
}
