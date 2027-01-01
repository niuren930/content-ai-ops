import type { Metric, MetricPeriod } from './api'

/** 模板枚举与接口稳定键保持一致。 */
export type ReportTemplate = 'core.readiness' | 'core.production' | 'core.usage' | `${string}.${string}`
/** 文件格式由后端生成。 */
export type ReportFormat = 'HTML' | 'MARKDOWN' | 'CSV'
/** 反馈仅对本次分享有效。 */
export type ReportFeedback = 'HELPFUL' | 'CHECK_SCOPE' | 'CHECK_DATA' | 'RESOLVED'
/** 作业状态由服务端决定。 */
export type ReportStatus = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'

/** 报告模板。按当前空间和权限列出可用的报告条件。 */
export interface ReportOption {
  /** 模板键。 */
  key: ReportTemplate
  /** 模板名称。 */
  title: string
  /** 是否可按组织限定范围。 */
  units: boolean
  /** 是否可附带领取反馈汇总。 */
  feedback: boolean
}

/** 报告参数。制作按观察时刻的组织归属、原始截止和首次审核时间统计，其余模板按计划最近覆盖批次或清单当前修订冻结。 */
export interface ReportParameters {
  /** 仅行业报告使用原计划内的具体覆盖批次。 */
  runId?: string
  /** 行业报告按需求的原绑定代次分开。 */
  bindingEpoch?: number
  /** 模板键。 */
  template: ReportTemplate
  /** 准备和使用模板必填，分别为计划标识和清单标识。 */
  sourceId?: string
  /** 仅制作模板必填，按工作空间时区。 */
  period?: MetricPeriod
  /** 制作资料类型，默认全部。 */
  typeCode?: string
  /** 组织标识，仅成员管理员可用，默认全部组织。 */
  unitId?: string
  /** 是否包含明细，默认关闭，最多两千行，制作参与任务也至多两千条。 */
  details: boolean
  /** 是否附带该修订领取反馈汇总，默认关闭，须有全空间反馈读取权限。 */
  feedback: boolean
}

/** 报告指标。名称、单位和口径随版本保留。 */
export interface ReportFigure {
  /** 指标名称。 */
  label: string
  /** 分母或计数单位。 */
  unit: string
  /** 原始指标值和口径。 */
  metric: Metric
}

/** 报告明细。只保留必要文字和证据指针。 */
export interface ReportRow {
  /** 需求修订、任务或清单项标识。 */
  sourceId: string
  /** 业务名称。 */
  label: string
  /** 统计时的证据说明。 */
  detail: string
}

/** 冻结报告内容。预览和历史重放使用同一数据，禁止回填后续事实。 */
export interface ReportDocument {
  /** 行业模板允许的格式，内置模板省略。 */
  exports?: ReportFormat[]
  /** 确认条件。 */
  parameters: ReportParameters
  /** 统计标题。 */
  title: string
  /** 模板版本。 */
  templateVersion: number
  /** 业务观察时刻。 */
  observedAt: string
  /** 覆盖批次或清单修订标识，制作时省略。 */
  batchId?: string
  /** 统计范围及过滤条件。 */
  scope: string
  /** 确定性摘要和限制。 */
  notes: string[]
  /** 原始指标及口径。 */
  metrics: ReportFigure[]
  /** 可选证据行，不含明细时为空数组。 */
  rows: ReportRow[]
}

/** 报告预览与版本。预览的版本标识即一次性确认令牌，生成后只作为版本指针。 */
export interface ReportView {
  /** 报告标识。 */
  reportId: string
  /** 版本标识。 */
  versionId: string
  /** 已确认的版本序号。 */
  versionNo?: number
  /** 未确认预览的到期时刻。 */
  expiresAt?: string
  /** 作业实际生成成功时刻。 */
  generatedAt?: string
  /** 冻结的内容。 */
  document: ReportDocument
  /** 读取时的失效或范围提示。 */
  warning?: string
}

/** 报告作业。只暴露本人作业进度，失败后复核权限并按原任务重试。 */
export interface ReportJob {
  /** 作业标识，导出时兼作下载标识。 */
  id: string
  /** 所属空间。 */
  workspaceId: string
  /** 版本标识。 */
  versionId: string
  /** 生成或导出类型。 */
  kind: ReportFormat | 'GENERATE'
  /** 作业状态。 */
  status: ReportStatus
  /** 领取次数，首次排队为零。 */
  attempt: number
  /** 入队时刻。 */
  createdAt: string
  /** 作业结束时刻。 */
  finishedAt?: string
}

/** 报告索引。本人确认的报告版本进度。 */
export interface ReportEntry {
  /** 报告标识。 */
  reportId: string
  /** 版本标识。 */
  versionId: string
  /** 模板键。 */
  template: ReportTemplate
  /** 同报告内的版本序号。 */
  versionNo: number
  /** 生成作业标识。 */
  jobId: string
  /** 作业状态。 */
  status: ReportStatus
  /** 入队时刻。 */
  createdAt: string
  /** 作业结束时刻。 */
  finishedAt?: string
}

/** 报告分享记录。授权到期或撤销后不可凭分享标识打开。 */
export interface ReportShare {
  /** 分享标识。 */
  id: string
  /** 版本标识。 */
  versionId: string
  /** 接收人标识。 */
  recipientId: string
  /** 接收人账号。 */
  recipient: string
  /** 截止时刻。 */
  expiresAt: string
  /** 主动撤销时刻。 */
  revokedAt?: string
  /** 当前反馈或处置状态。 */
  feedback?: ReportFeedback
}
