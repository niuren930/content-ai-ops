import type { CoverageExclusion, Metric } from './api'
import type { ReportTemplate, ReportFormat } from './reports'

/** 由宿主核准且随原批次保存的指标口径。 */
export interface IndustryFormula {
  /** 稳定指标键。 */
  key: string
  /** 中文展示名称。 */
  label: string
  /** 计数、按版本去重、求和或汇总后计算比率。 */
  operation: 'COUNT' | 'COUNT_DISTINCT' | 'SUM' | 'RATIO'
  /** 计数或分子。 */
  numerator: string
  /** 比率分母。 */
  denominator?: string
  /** 计量单位。 */
  unit: string
}

/** 一个批次可包含多个行业或配置代次，禁止合并不同口径。 */
export interface IndustrySnapshot {
  /** 模块标识。 */
  module: string
  /** 模块名称。 */
  name: string
  /** 原始配置代次。 */
  epoch: number
  /** 行为与指标版本。 */
  behavior: number
  /** 观察时的口径。 */
  policy: {
    /** 允许分组的字段编码和业务名称。 */
    dimensions: Record<string, string>
    /** 指标定义与展示顺序。 */
    formulas: IndustryFormula[]
    /** 按原配置批准的只读证据工具。 */
    tools: Array<{
      /** 工具稳定键。 */
      key: string
      /** 中文用途。 */
      description: string
      /** 单次等待上限，毫秒。 */
      timeoutMs: number
      /** 最多返回的证据条数。 */
      maxRows: number
    }>
    /** 冻结的模板定义，是否允许新操作还要复核当前状态。 */
    templates: Array<{
      /** 模板键。 */
      key: ReportTemplate
      /** 冻结名称。 */
      title: string
      /** 指标引用。 */
      metrics: string[]
      /** 允许的文件格式。 */
      exports: ReportFormat[]
    }>
  }
  /** 整体汇总。 */
  totals: Metric[]
  /** 分组结果与对应需求。 */
  groups: Array<{
    /** 本组条件值，未指定维度保持缺省。 */
    values: Record<string, string>
    /** 组内指标。 */
    metrics: Metric[]
    /** 贡献需求修订。 */
    revisionIds: string[]
  }>
}

/** 按当时的计划时区展示的行业统计与需求证据。 */
export interface IndustryInsights {
  /** 批次标识。 */
  runId: string
  /** 计划修订。 */
  planRevision: number
  /** 批次序号。 */
  runNumber: number
  /** 原始观察时刻。 */
  asOf: string
  /** 冻结的计划时区。 */
  timezone: string
  /** 计算依据的资格水位。 */
  inputEpoch?: number
  /** 旧结果仍可查看并且明确标记。 */
  stale: boolean
  /** 按配置代次隔离的行业结果。 */
  snapshots: IndustrySnapshot[]
  /** 不包含资产或候选原文的需求证据。 */
  evidence: Array<{
    /** 需求修订标识。 */
    revisionId: string
    /** 原始标题。 */
    title: string
    /** 资料类型。 */
    typeCode: string
    /** 所需份数。 */
    required: number
    /** 合格份数。 */
    eligible: number
    /** 就绪份数。 */
    ready: number
    /** 缺件数量。 */
    missing: number
    /** 待上架份数。 */
    pending: number
    /** 当时排除候选的原因及数量。 */
    exclusions: CoverageExclusion[]
  }>
}

/** 查询只针对用户刚核对的批次，省略分组即当前配置全部必需项。 */
export interface IndustryQuery {
  /** 已注册工具键。 */
  key: string
  /** 原配置代次。 */
  epoch: number
  /** 缺件或待上架。 */
  status: 'MISSING' | 'PENDING'
  /** 所选分组序号，从零开始。 */
  group?: number
}

/** 结果只指向已授权的需求修订，不传业务原文。 */
export interface IndustryAnswer {
  /** 工具键。 */
  key: string
  /** 原批次。 */
  runId: string
  /** 口径版本。 */
  behavior: number
  /** 原代次。 */
  epoch: number
  /** 实际核对的范围。 */
  status: IndustryQuery['status']
  /** 可在当前页定位的需求修订。 */
  revisionIds: string[]
  /** 有更多结果可通过明细查看。 */
  more: boolean
  /** 无匹配时只返回说明。 */
  reason?: 'NO_MATCH'
}
