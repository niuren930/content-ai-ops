/** 认证面板当前展示的模式。 */
export type AuthMode = 'login' | 'register'

/** 主工作区当前展示的页面标识。 */
export type PageKey = 'overview' | 'assets' | 'uploads' | 'planning' | 'work-orders' | 'distribution' | 'feedback' | 'members' | 'settings' | 'audit'

/** 后端统一成功响应外层结构。 */
export interface ApiResponse<T> {
  /** 机器可读响应码。 */
  code: string
  /** 响应说明。 */
  message: string
  /** 具体业务数据。 */
  data: T
  /** 请求追踪 ID。 */
  requestId: string
}

/** 后端统一分页结构。 */
export interface PageResult<T> {
  /** 当前页数据。 */
  items: T[]
  /** 从 0 开始的页码。 */
  page: number
  /** 每页最大数量。 */
  size: number
  /** 是否还有下一页。 */
  hasMore: boolean
}

/** RFC 9457 错误响应体。 */
export interface ProblemDetails {
  /** 错误类型文档地址。 */
  type: string
  /** 错误标题或稳定错误码。 */
  title: string
  /** HTTP 状态码。 */
  status: number
  /** 面向用户的错误详情。 */
  detail: string
  /** 发生错误的请求路径。 */
  instance: string
  /** 请求追踪 ID。 */
  requestId: string
  /** 机器可读错误码。 */
  code: string
}

/** 当前登录用户公开信息。 */
export interface User {
  id: string
  username: string
  displayName: string
  /** ACTIVE：正常；DISABLED：已禁用。 */
  status: 'ACTIVE' | 'DISABLED'
}

/** 创建或重设时使用的空间预设。 */
export type WorkspaceMode = 'SIMPLE' | 'TEAM' | 'ENTERPRISE'
/** 按空间启停的业务模块，不替代用户角色。 */
export type WorkspaceFeature = 'PLANNING' | 'WORK_ORDERS' | 'DISTRIBUTION' | 'FEEDBACK' | 'EXPORT'

/** 行业模板可复制的业务角色，不能通过配置添加管理权限。 */
export interface TemplateRole {
  /** 业务角色名称。 */
  name: string
  /** 由服务端限定的授权原型。 */
  preset: 'OPERATOR' | 'PRODUCER' | 'REVIEWER' | 'PUBLISHER' | 'CONSUMER'
  /** 可访问整个空间或仅本人相关内容。 */
  scope: 'RELATED' | 'WORKSPACE'
  /** 主要职责。 */
  description: string
}

/** 预览和创建共用的场景目录条目。 */
export interface WorkspaceTemplate {
  /** 服务端场景标识。 */
  code: string
  /** 展示名称。 */
  name: string
  /** 行业流程简述。 */
  summary: string
  /** 推荐功能。 */
  features: WorkspaceFeature[]
  /** 建议复制的业务角色。 */
  roles: TemplateRole[]
  /** 受众分组建议，不自动加入。 */
  audiences: string[]
  /** 建立空间时自动生成的两级共享目录。 */
  folders?: { name: string, children: string[] }[]
  /** 可选的草稿标题。 */
  samples: string[]
}

/** 创建者可主动选择制作人身份，默认只授予所有者。 */
export interface WorkspaceOptions {
  /** 创建人确认的 IANA 时区，缺省使用当前设备时区。 */
  timezone?: string
  /** 初始模式。 */
  mode: WorkspaceMode
  /** 是否兼任制作人。 */
  joinAsProducer: boolean
  /** 当前模板，缺省时按通用模式创建。 */
  templateCode?: string
  /** 手动选择的模块。 */
  enabledFeatures?: WorkspaceFeature[]
  /** 要复制的角色原型。 */
  templateRoles?: TemplateRole['preset'][]
  /** 只有兼任制作人时才允许选用示例。 */
  includeSamples?: boolean
}

/** 保存时提交完整组合，依靠空间版本检测并发修改。 */
export interface WorkspaceConfiguration {
  /** 当前选择的预设。 */
  mode: WorkspaceMode
  /** 实际启用模块，允许空数组。 */
  enabledFeatures: WorkspaceFeature[]
  /** 最近读取的空间版本。 */
  lockVersion: number
}

/** 工作空间基础信息。 */
export interface Workspace extends Partial<WorkspaceConfiguration> {
  /** 仅用于引导的原始模板来源。 */
  templateCode?: string | null
  id: string
  name: string
  /** IANA 时区名称。 */
  timezone: string
  createdAt: string
}

/** 当前工作空间内只属于本人的文件夹。 */
export interface AssetFolder {
  /** 改名后保持不变的目录标识。 */
  id: string
  /** 显示名称。 */
  name: string
  /** 改名和删除操作需要核对的版本。 */
  lockVersion: number
}

/** 受众只由顶层指定，所有内容沿用原读写权限。 */
export interface TeamFolder extends AssetFolder {
  /** 空值代表顶层。 */
  parentId?: string | null
  /** 可查看该目录的受众。 */
  audience?: string | null
}

/** 服务端按当前账号和空间返回的单条分类信息。 */
export interface AssetMark {
  /** 资产标识。 */
  assetId: string
  /** 当前账号收藏状态。 */
  favorite: boolean
  /** 无标签时为空。 */
  label?: string | null
}

/** 内容资产基础信息。 */
export interface Asset {
  /** 修改资产标题使用的乐观锁，旧服务未提供时禁止改名。 */
  lockVersion?: number
  id: string
  workspaceId: string
  title: string
  /** DRAFT：草稿；PUBLISHED：已发布；WITHDRAWN：已下架。 */
  status: 'DRAFT' | 'PUBLISHED' | 'WITHDRAWN'
  createdAt: string
  currentVersionId?: string | null
}

/** 内容资产关联的文件对象。 */
export interface AssetFile {
  workspaceId: string
  assetId: string
  fileId: string
  originalName: string
  sizeBytes: number
  mimeType: string
  sha256: string
  uploadStatus: 'UPLOADED' | 'IMPORTED'
  securityStatus: 'NOT_SCANNED' | 'SCANNING' | 'CLEAN' | 'INFECTED' | 'SCAN_FAILED'
  contentProcessingStatus: 'NOT_STARTED' | 'PROCESSING' | 'COMPLETED' | 'FAILED'
  storageRevision: number
  /** 业务生命周期；旧响应未提供时视为可用。 */
  lifecycleStatus?: FileLifecycleStatus
  /** 与安全扫描共用的文件并发版本。 */
  lockVersion?: number
  createdAt: string
}

/** 工作空间成员信息。 */
export type WorkspaceRole = `R_${string}` | 'OWNER' | 'ADMIN' | 'OPERATOR' | 'PRODUCER' | 'REVIEWER' | 'PUBLISHER' | 'CONSUMER' | 'VIEWER'
export type WorkspacePermission = 'WORKSPACE_MANAGE_MEMBERS' | 'WORKSPACE_VIEW_AUDIT' | 'ASSET_READ' | 'ASSET_WRITE' | 'ASSET_REVIEW' | 'ASSET_PUBLISH' | 'ASSET_WITHDRAW' | 'FILE_READ' | 'FILE_WRITE' | 'PLAN_READ' | 'PLAN_MANAGE' | 'COVERAGE_RUN' | 'GAP_READ' | 'GAP_MANAGE' | 'WORK_ORDER_READ' | 'WORK_ORDER_CREATE' | 'WORK_ORDER_EXECUTE' | 'WORK_ORDER_MANAGE' | 'WORK_ORDER_REVIEW' | 'RELEASE_READ' | 'RELEASE_MANAGE' | 'RELEASE_CONTROL' | 'CLAIM_READ' | 'CLAIM_USE' | 'FEEDBACK_CREATE' | 'FEEDBACK_READ' | 'FEEDBACK_MANAGE' | 'EXPORT_DATA'

export interface SourceLicense {
  sourceType: string
  sourceName: string
  author: string
  acquisitionMethod: string
  acquiredAt: string | null
  reference: string
  evidence: string
  purposes: string[]
  audiences: string[]
  channels: string[]
  regions: string[]
  validFrom: string | null
  validUntil: string | null
}

export interface VersionContent {
  title: string
  typeCode: string
  tags: string[]
  fileIds: string[]
  sourceLicense: SourceLicense
  acceptanceItems?: string[]
}

export interface PublicationScope {
  purpose: 'INTERNAL' | 'EXTERNAL' | 'RESTRICTED'
  audience: string
  channel: string
  region: string
  from: string
  until: string
}

export interface AssetVersion {
  id: string
  workspaceId: string
  assetId: string
  number: number
  previousVersionId?: string | null
  content: VersionContent
  createdBy: string
  createdAt: string
  status: 'DRAFT' | 'IN_REVIEW' | 'CHANGES_REQUESTED' | 'APPROVED' | 'PUBLISHED' | 'WITHDRAWN'
  licenseStatus: 'UNKNOWN' | 'VERIFIED' | 'DENIED' | 'REVOKED'
  reviewerId?: string | null
  reviewComment?: string | null
  publication?: PublicationScope | null
  lockVersion: number
}

export interface VersionDecision {
  id: string
  actorId: string
  decision: string
  reason: string
  createdAt: string
  checks: Record<string, boolean>
}

export interface ReviewerOption { id: string; displayName: string }

export type PlanStatus = 'DRAFT' | 'ACTIVE' | 'ENDED' | 'CANCELLED'
export type RequirementStatus = 'ACTIVE' | 'INACTIVE'
export type CoverageReason = 'TYPE_MISMATCH' | 'ASSET_WITHDRAWN' | 'VERSION_NOT_PUBLISHED' | 'VERSION_NOT_CURRENT' | 'LICENSE_NOT_VERIFIED' | 'LICENSE_SCOPE_MISMATCH' | 'LICENSE_PERIOD_MISMATCH' | 'FILE_NOT_READY' | 'DUPLICATE_CONTENT' | 'CAPACITY_EXCEEDED'

export interface Plan {
  id: string
  workspaceId: string
  title: string
  purpose: 'INTERNAL' | 'EXTERNAL' | 'RESTRICTED'
  audience: string
  channel: string
  region: string
  timezone: string
  useFrom: string
  useUntil: string
  preparationDeadline: string
  ownerId: string
  status: PlanStatus
  revisionNo: number
  createdBy: string
  createdAt: string
  updatedBy: string
  updatedAt: string
  lockVersion: number
}

export interface RequirementSnapshot {
  requirementId: string
  workspaceId: string
  planId: string
  stableKey: string
  status: RequirementStatus
  revisionId: string
  revisionNo: number
  title: string
  typeCode: string
  quantity: number
  required: boolean
  deadlineAt: string
  acceptanceItems: string[]
  changeReason: string
  revisionCreatedBy: string
  revisionCreatedAt: string
  updatedAt: string
  lockVersion: number
}

export interface CoverageSummary {
  requirementCount: number
  requiredRequirementCount: number
  requiredQuantity: number
  eligibleQuantity: number
  readyQuantity: number
  missingQuantity: number
  pendingListingQuantity: number
  fullyCovered: boolean
  emptyReason?: string | null
}

export interface CoverageExclusion {
  reason: CoverageReason
  count: number
}

export interface CoverageRun {
  id: string
  workspaceId: string
  planId: string
  planRevisionNo: number
  runNumber: number
  rulesVersion: string
  asOf: string
  inputWatermark: Record<string, unknown>
  channelReadinessStatus: 'NOT_CONNECTED' | 'READY'
  summary: CoverageSummary
  status: 'COMPLETED' | 'FAILED'
  createdBy: string
  createdAt: string
}

export interface CoverageLine {
  id: string
  requirementId: string
  requirementRevisionId: string
  stableKey: string
  title: string
  typeCode: string
  required: boolean
  deadlineAt: string
  requiredQuantity: number
  eligibleQuantity: number
  readyQuantity: number
  missingQuantity: number
  pendingListingQuantity: number
  exclusions: CoverageExclusion[]
  selectedVersionIds: string[]
  selectedAssetIds: string[]
}

export type GapStatus = 'OPEN' | 'CLOSED'

export interface Gap {
  id: string
  workspaceId: string
  planId: string
  requirementId: string
  requirementRevisionId: string
  latestRunId: string
  stableKey: string
  audience: string
  status: GapStatus
  episode: number
  missingQuantity: number
  reservedQuantity: number
  fulfilledQuantity: number
  availableQuantity: number
  lastClosedAt?: string | null
  closedAt?: string | null
  createdAt: string
  updatedAt: string
  lockVersion: number
}

export interface DeadlineSnapshot {
  requirementId: string
  requirementRevisionId: string
  stableKey: string
  requiredQuantity: number
  deadlineAt: string
  afterBaseline: boolean
  status: 'PENDING' | 'VERIFIED' | 'UNVERIFIED'
  readyQuantity: number | null
  evidenceRunId: string | null
  frozenAt: string | null
}

export interface CoverageView {
  /** 过时结果只能参考，须重新计算。 */
  stale?: boolean
  deadlines?: DeadlineSnapshot[]
  plan: Plan
  run: CoverageRun | null
  lines: CoverageLine[]
  gaps: Gap[]
}

export type WorkOrderPath = 'REVISE' | 'SOURCE' | 'CREATE'
export type WorkOrderStatus = 'UNASSIGNED' | 'ASSIGNED' | 'IN_PROGRESS' | 'IN_REVIEW' | 'CHANGES_REQUESTED' | 'APPROVED' | 'CANCELLED' | 'PUBLISHED'
export type DeliverableStatus = 'SUBMITTED' | 'CHANGES_REQUESTED' | 'APPROVED'
export type ReviewCheck = 'PASS' | 'ISSUE' | 'NOT_APPLICABLE'

export interface WorkOrder {
  id: string
  workspaceId: string
  planId: string
  requirementId: string
  requirementRevisionId: string
  coverageRunId: string
  gapId: string
  path: WorkOrderPath
  title: string
  typeCode: string
  formatSpec: string
  quantity: number
  purpose: Plan['purpose']
  audience: string
  channel: string
  region: string
  useFrom: string
  useUntil: string
  assigneeId?: string | null
  assigneeDisplayName?: string | null
  reviewerId: string
  reviewerDisplayName?: string | null
  dueAt: string
  requirementDeadlineAt: string
  acceptanceItems: string[]
  stagingAssetId: string
  targetAssetId?: string | null
  status: WorkOrderStatus
  currentDeliverableId?: string | null
  approvedDeliverableId?: string | null
  publishedVersionId?: string | null
  rejectedReason?: string | null
  cancelReason?: string | null
  acceptedAt?: string | null
  submittedAt?: string | null
  approvedAt?: string | null
  publishedAt?: string | null
  createdBy: string
  createdAt: string
  updatedBy: string
  updatedAt: string
  lockVersion: number
}

export interface DeliverableVersion {
  id: string
  workOrderId: string
  submissionNumber: number
  title: string
  fileIds: string[]
  fileDigests: Record<string, string>
  sourceLicense: SourceLicense
  evidence: Record<string, string>
  notes: string
  status: DeliverableStatus
  submittedBy: string
  submittedAt: string
  lockVersion: number
}

export interface DeliverableReview {
  id: string
  workOrderId: string
  deliverableId: string
  reviewerId: string
  approved: boolean
  reason: string
  checks: Record<string, ReviewCheck>
  createdAt: string
}

export interface WorkOrderTimelineEvent {
  id: string
  actorId: string
  eventType: string
  detail: string
  createdAt: string
}

export interface WorkOrderDetail {
  order: WorkOrder
  deliverables: DeliverableVersion[]
  reviews: DeliverableReview[]
  timeline: WorkOrderTimelineEvent[]
}

export interface WorkOrderCandidate {
  userId: string
  username: string
  displayName: string
  canProduce: boolean
  canReview: boolean
}

export interface WorkOrderPrefill {
  gapId: string
  planId: string
  requirementRevisionId: string
}

/** 成员与审计列表共享请求反馈，业务数据仍按授权分开保存。 */
export interface AdminListState {
  /** 正在查询列表，阻止重复翻页。 */
  loading: boolean
  /** 审计列表是否还有更早事件。 */
  more: boolean
  /** 查询或成员写入失败原因。 */
  error: string
  /** 已确认的成员操作结果。 */
  notice: string
}

/** 自定义角色按稳定代码分配，显示名可独立修改。 */
export interface RoleDraft {
  /** 空间内唯一名称。 */
  name: string
  /** 面向管理员的职责说明。 */
  description: string
  /** 仅作用于本角色勾选的操作。 */
  scope: 'RELATED' | 'WORKSPACE'
  /** 明确授予的权限，不含成员管理。 */
  permissions: WorkspacePermission[]
  /** 停用时保留成员关联。 */
  enabled: boolean
  /** 编辑时必须提交最近一次读到的版本。 */
  lockVersion?: number
}

/** 服务端确认的自定义角色。 */
export interface CustomRole extends RoleDraft {
  /** 编辑和删除使用的标识。 */
  id: string
  /** 成员和邀请使用的角色代码。 */
  code: WorkspaceRole
  /** 乐观锁版本。 */
  lockVersion: number
}

/** 当前工作空间管理员可读取的角色目录。 */
export interface RoleCatalog {
  /** 当前空间的全部业务角色。 */
  customRoles: CustomRole[]
  /** 内置角色用于查看及复制，不可修改。 */
  builtIns: Partial<Record<WorkspaceRole, WorkspacePermission[]>>
  /** 支持按本人和受派关系限制的操作。 */
  relatedPermissions: WorkspacePermission[]
}

export interface Member {
  /** 当前成员具备跨归属编辑资产的操作权。 */
  workspaceAssetWrite?: boolean
  workspaceId: string
  userId: string
  username: string
  displayName: string
  /** 兼容主角色，仅供展示；授权使用 permissions。 */
  roleCode: WorkspaceRole
  roles: WorkspaceRole[]
  permissions: WorkspacePermission[]
  /** 显式分配的内容受众组，只有匹配发布受众才能领取内容。 */
  audienceGroups: string[]
  /** 管理员配置的操作拒绝集合。 */
  deniedPermissions?: WorkspacePermission[]
  lockVersion: number
  /** ACTIVE：有效成员；DISABLED：已停用。 */
  status: 'ACTIVE' | 'DISABLED'
}

/** 批量调整单一受众组的成员关系。 */
export interface AudienceBatch {
  /** 区分大小写的目标组名。 */
  audience: string
  /** 加入或移出该组，其他组保持不变。 */
  action: 'ADD' | 'REMOVE'
  /** 勾选时保存版本，阻止并发覆盖。 */
  members: Pick<Member, 'userId' | 'lockVersion'>[]
}

/** 使用成员配置锁版本显式替换受众组。 */
export interface MemberAudienceUpdate {
  audienceGroups: string[]
  lockVersion: number
}

export type ReleaseStatus = 'DRAFT' | 'LOCKED' | 'OPEN' | 'CLOSED' | 'INVALIDATED'
export type ReceiptStatus = 'VERIFIED' | 'REJECTED'
export type ExternalCopyStatus = 'PENDING_DISPOSITION' | 'VERIFIED'

export interface ReleaseItem {
  id: string
  assetId: string
  assetVersionId: string
  title: string
  typeCode: string
}

export interface ReleaseRevision {
  id: string
  revisionNo: number
  title: string
  purpose: 'INTERNAL' | 'EXTERNAL' | 'RESTRICTED'
  audience: string
  channel: string
  region: string
  timezone: string
  useFrom: string
  useUntil: string
  openFrom: string
  openUntil: string
  note: string
}

export interface ChannelReceipt {
  id: string
  releaseRevisionId: string
  releaseItemId: string
  assetVersionId: string
  targetIdentity: string
  entryUrl: string
  evidence: string
  status: ReceiptStatus
  verifierId: string
  verifiedAt: string
  note: string
  createdAt: string
}

export interface ExternalCopyDisposition {
  id: string
  releaseId: string
  releaseItemId: string
  assetVersionId: string
  targetIdentity: string
  entryUrl: string
  status: ExternalCopyStatus
  note: string
  resolvedBy?: string | null
  resolvedAt?: string | null
  lockVersion: number
}

export interface ReleaseView {
  id: string
  workspaceId: string
  planId: string
  status: ReleaseStatus
  currentRevisionNo: number
  lockVersion: number
  revision: ReleaseRevision
  items: ReleaseItem[]
  receipts: ChannelReceipt[]
  dispositions: ExternalCopyDisposition[]
  openBlockers: string[]
}

/** 领取明细的服务端筛选条件。 */
export interface ClaimQuery {
  /** 限定当前成员本人。 */
  mine?: boolean
  /** 曾经确认使用。 */
  confirmed?: boolean
  /** 仅查询失效记录。 */
  invalidated?: boolean
  /** 按清单、内容标题或标识匹配。 */
  keyword?: string
}

/** 单个清单内容项的可见领取情况。 */
export interface ClaimCount {
  /** 清单内容项。 */
  releaseItemId: string
  /** 历史领取记录数。 */
  claimed: number
  /** 已确认使用的领取数，可与已失效重叠。 */
  confirmed: number
  /** 失效领取数。 */
  invalidated: number
}

export interface CatalogView {
  /** 该目录项内的内容项标识到本人最近领取记录标识的映射。 */
  myClaims: Record<string, string>
  releaseId: string
  status: ReleaseStatus
  title: string
  audience: string
  channel: string
  timezone: string
  openFrom: string
  openUntil: string
  items: ReleaseItem[]
}

export interface ClaimFile {
  fileId: string
  originalName: string
  sizeBytes: number
  mimeType: string
  sha256: string
}

export interface ClaimEvent {
  id: string
  eventType: 'CLAIMED' | 'VIEWED' | 'DOWNLOADED' | 'CONFIRMED_USE'
  fileId?: string | null
  detail: string
  occurredAt: string
}

export interface ClaimView {
  id: string
  releaseId: string
  releaseRevisionId: string
  releaseItemId: string
  assetId: string
  assetVersionId: string
  audience: string
  consumerId: string
  status: 'ACTIVE' | 'INVALIDATED'
  claimedAt: string
  invalidatedAt?: string | null
  invalidationReason: string
  lockVersion: number
  releaseStatus: ReleaseStatus
  title: string
  openFrom: string
  openUntil: string
  downloadable: boolean
  blockedReason: string
  files: ClaimFile[]
  events: ClaimEvent[]
}

export type FeedbackStatus = 'OPEN' | 'TRIAGED' | 'ACTIONED' | 'CLOSED' | 'REJECTED'

/** 按登记时间和来源回查报表明细。 */
export interface FeedbackQuery {
  /** 空间起始自然日，含当天。 */
  start?: string
  /** 空间截止自然日，含当天。 */
  end?: string
  /** 关联领取、直接登记或全部来源。 */
  source?: '' | 'linked' | 'direct'
  /** 原文匹配场景。 */
  scenario?: string
  /** 搜索场景、反馈内容及关联标识。 */
  keyword?: string
  /** 仅含待处理、已分流和已转行动。 */
  pending?: boolean
}

/** 当前成员可见范围内的反馈汇总，不含反馈内容。 */
export interface FeedbackSummary {
  /** 空间起始自然日。 */
  start: string
  /** 空间截止自然日。 */
  end: string
  /** 统计使用的工作空间时区。 */
  timezone: string
  /** 服务端统计时间。 */
  observedAt: string
  /** 全部状态的登记数，含零值。 */
  counts: Record<FeedbackStatus, number>
  /** 非空自然日的登记数。 */
  days: Record<string, number>
  /** 高频场景原文与登记量，至多五项。 */
  scenarios: Array<{ scenario: string, count: number }>
}
export type FeedbackActionType = 'REVISION' | 'NEXT_ROUND' | 'NO_ACTION'

export interface FeedbackView {
  id: string
  workspaceId: string
  assetId: string
  assetVersionId: string
  releaseId?: string | null
  claimId?: string | null
  scenario: string
  content: string
  reporterId: string
  status: FeedbackStatus
  resolution: string
  createdAt: string
  updatedAt: string
  closedAt?: string | null
  lockVersion: number
}

export interface FeedbackAction {
  id: string
  actionType: FeedbackActionType
  summary: string
  targetAssetId?: string | null
  planId?: string | null
  requirementId?: string | null
  createdBy: string
  createdAt: string
}

export interface FeedbackEvent {
  id: string
  eventType: 'CREATED' | 'TRIAGED' | 'ACTIONED' | 'CLOSED' | 'REJECTED' | 'REOPENED'
  actorId: string
  detail: string
  createdAt: string
}

export interface FeedbackDetail {
  feedback: FeedbackView
  actions: FeedbackAction[]
  events: FeedbackEvent[]
}

export interface BusinessExport {
  workspaceId: string
  generatedAt: string
  counts: Record<string, number>
  fileManifest: {
    fileId: string
    originalName: string
    sizeBytes: number
    mimeType: string
    sha256: string
    uploadStatus: string
    securityStatus: string
  }[]
  fileManifestComplete: boolean
}

export interface MemberUpdate {
  /** 显式拒绝优先于角色组合；省略时保留原配置。 */
  deniedPermissions?: WorkspacePermission[]
  roles: WorkspaceRole[]
  status: Member['status']
  lockVersion: number
}

/** 上传任务状态；上传与预检同步执行，不返回中间态。 */
export type UploadJobStatus = 'QUEUED' | 'RETRYING' | 'UPLOADING' | 'UPLOADED' | 'CHECKING' | 'READY_FOR_CONFIRM' | 'IMPORTED' | 'FAILED' | 'QUARANTINED' | 'CANCELLED'

/** 上传任务确认动作。 */
export type UploadConfirmAction = 'CREATE_ASSET' | 'APPEND_VERSION' | 'LINK_EXISTING' | 'SKIP'

/** 上传批次。 */
export interface UploadBatch {
  id: string
  createdBy: string
  createdAt: string
}

/** 上传批次详情：批次信息与当前可见任务按状态汇总的数量。 */
export interface UploadBatchDetail extends UploadBatch {
  totalJobs: number
  readyCount: number
  importedCount: number
  failedCount: number
  quarantinedCount: number
  cancelledCount: number
  inFlightCount?: number
}

/** 批次取消结果：本次取消、保留已登记和原本已取消的任务数量。 */
export interface UploadBatchCancelResult {
  batchId: string
  totalJobs: number
  cancelledCount: number
  importedKeptCount: number
  alreadyCancelledCount: number
}

/** 重复候选文件已关联的资产摘要。 */
export interface UploadDuplicateAsset {
  assetId: string
  title: string
  status: Asset['status']
}

/** 独立上传任务及预检结果。 */
export interface UploadJob {
  id: string
  batchId: string
  status: UploadJobStatus
  originalName: string
  sizeBytes: number
  declaredMimeType: string
  detectedMimeType: string
  mimeType: string
  sha256?: string | null
  fileId?: string | null
  fileSecurityStatus?: AssetFile['securityStatus'] | null
  duplicateFileId?: string | null
  duplicateAssets: UploadDuplicateAsset[]
  failureCode: string
  failureReason: string
  confirmAction?: UploadConfirmAction | null
  resultAssetId?: string | null
  resultVersionId?: string | null
  retryOfJobId?: string | null
  createdBy: string
  createdAt: string
  updatedAt: string
  lockVersion: number
}

/** 导入任务状态：PREVIEW 预览待确认、CONFIRMED 已确认并锁定结果。 */
export type ImportJobStatus = 'PREVIEW' | 'CONFIRMED'

/** 导入行可选择的写入动作。 */
export type ImportAction = 'CREATE_ASSET' | 'APPEND_VERSION' | 'LINK_EXISTING' | 'SKIP'

/** 导入行预览建议结果。 */
export type ImportSuggestion = 'CREATE_ASSET' | 'APPEND_VERSION' | 'LINK_EXISTING' | 'PENDING_EVIDENCE' | 'FAILED'

/** 导入行确认结果状态；各状态数量之和等于输入行数。 */
export type ImportRowResult =
  | 'PENDING'
  | 'CREATED'
  | 'APPENDED'
  | 'LINKED'
  | 'SKIPPED'
  | 'PENDING_EVIDENCE'
  | 'FAILED'

/** 导入预览中的重复候选资产。 */
export interface ImportDuplicateCandidate {
  assetId: string
  title: string
  status: Asset['status']
  reason: 'DUPLICATE_CONTENT' | 'SAME_TITLE'
}

/** CSV 导入任务摘要。 */
export interface ImportJobSummary {
  id: string
  batchId: string
  status: ImportJobStatus
  originalName: string
  sourceSizeBytes: number
  sourceSha256: string
  headers: string[]
  mapping: Record<string, string>
  totalRows: number
  createdCount: number
  appendedCount: number
  linkedCount: number
  skippedCount: number
  pendingEvidenceCount: number
  failedCount: number
  createdBy: string
  createdAt: string
  confirmedBy?: string | null
  confirmedAt?: string | null
  updatedAt: string
  lockVersion: number
}

/** 单行导入记录：原始数据、文件匹配、缺失项、建议与确认结果。 */
export interface ImportRow {
  id: string
  rowNo: number
  externalKey: string
  rawData: Record<string, string>
  title: string
  typeCode: string
  fileKey: string
  scenarioCode: string
  tags: string[]
  sourceLabel: string
  licenseRef: string
  validFrom: string
  validTo: string
  validFromAt?: string | null
  validUntilAt?: string | null
  fileMatched: boolean
  uploadJobId?: string | null
  fileId?: string | null
  matchedFileName: string
  duplicateCandidates: ImportDuplicateCandidate[]
  missingFields: string[]
  missingEvidence: string[]
  validationCode: string
  validationMessage: string
  suggestedAction?: ImportAction | null
  suggestedResult: ImportSuggestion
  suggestedAssetId?: string | null
  plannedWrites: string[]
  chosenAction?: ImportAction | null
  targetAssetId?: string | null
  previousVersionId?: string | null
  resultStatus: ImportRowResult
  resultCode: string
  resultMessage: string
  resultAssetId?: string | null
  resultVersionId?: string | null
  resultFileId?: string | null
  createdAt: string
  updatedAt: string
}

/** CSV 导入任务详情：任务摘要与逐行结果。 */
export interface ImportJobDetail extends ImportJobSummary {
  rows: ImportRow[]
}

/** 审计事件记录。 */
export interface AuditEvent {
  id: string
  workspaceId: string | null
  actorUserId: string | null
  subject: string | null
  action: string
  objectType: string | null
  objectId: string | null
  /** SUCCESS：操作成功；DENIED：权限校验拒绝。 */
  outcome: 'SUCCESS' | 'DENIED'
  requestId: string | null
  traceId: string | null
  createdAt: string
}

/** 登录成功后的会话与用户数据。 */
export interface LoginResponse {
  token: string
  user: User
}

/** 认证组件提交给状态层的统一参数。 */
export interface AuthCredentials {
  mode: AuthMode
  username: string
  password: string
  displayName: string
}


/** 空间级上传限制，容量单位均为字节。 */
export interface WorkspaceUploadPolicy {
  allowedExtensions: string[]
  maxFileSizeBytes: number
  workspaceQuotaBytes: number
  lockVersion: number
}

/** 网络上传事件与任务登记回调，切换空间时由调用方中止。 */
export interface UploadTransferOptions {
  /** 同一文件准备请求丢失回执时复用，避免产生两个排队任务。 */
  prepareKey?: string
  signal?: AbortSignal
  onProgress?: (loaded: number, total: number) => void
  onPrepared?: (job: UploadJob) => void
  onStatus?: (job: UploadJob) => void
  retryOfJobId?: string
}

/** 文件业务状态，与上传、安全和内容处理状态独立。 */
export type FileLifecycleStatus = 'ACTIVE' | 'ARCHIVED' | 'DELETED'
/** 当前文件保留和引用保护视图，不含内部存储键。 */
export interface FileLifecycleView {
  fileId: string
  originalName: string
  sizeBytes: number
  sha256: string
  mimeType: string
  lifecycleStatus: FileLifecycleStatus
  securityStatus: AssetFile['securityStatus']
  lockVersion: number
  createdAt: string
  updatedAt: string
  archivedAt: string | null
  retainedUntil: string
  archiveBlockers: string[]
  deletionBlockers: string[]
  canManage: boolean
  canPurge: boolean
}
/** 空间保留策略，默认三十天且关闭物理删除。 */
export interface FileRetentionPolicy {
  minimumRetentionDays: number
  physicalDeletionEnabled: boolean
  lockVersion: number
}

/** 站内邀请只展示冻结授权范围，不传账号凭证。 */
export interface MemberInvitation {
  /** 唯一签发标识，重发会更换。 */
  id: string
  /** 即将加入的空间。 */
  workspaceId: string
  /** 受邀人确认的空间名称。 */
  workspaceName: string
  /** 已注册的受邀用户名。 */
  username: string
  /** 收件箱只读该邀请引用的自定义角色名。 */
  customRoleNames?: Record<string, string>
  /** 接受后授予的角色。 */
  roles: WorkspaceRole[]
  /** 接受后生效的受众组。 */
  audienceGroups: string[]
  /** 本次签发时间。 */
  issuedAt: string
  /** 到期瞬间即失效。 */
  expiresAt: string
}

/** 工作空间指标快照，仅限当前空间。 */
export interface WorkspaceMetrics {
  /** 观测时刻，带时区偏移。 */
  observedAt: string
  /** 部署与工作空间限制取较小值，单位字节。 */
  quotaBytes: number
  /** 去重文件占用字节，包含归档，排除已物理删除。 */
  usedBytes: number
  /** 上传和审计统计。 */
  activity: WorkspaceActivity
  /** 中继与扫描队列，空队列各项为零。 */
  queues: QueueMetrics[]
  /** 最近二十条匹配的任务元数据。 */
  tasks: TaskObservation[]
  /** 是否还有未显示的匹配任务。 */
  truncated: boolean
}

/** 上传与审计统计，仅限当前空间。 */
export interface WorkspaceActivity {
  /** 排队、重试、传输或预检中的上传任务数。 */
  uploading: number
  /** 保留的失败上传记录数，包含重试前失败。 */
  uploadFailed: number
  /** 隔离上传任务数。 */
  quarantined: number
  /** 关联原上传任务的重试记录数。 */
  uploadRetries: number
  /** 最近一次明确的扫描结论时间，包含风险文件，未知时省略。 */
  lastScanAt?: string
  /** 观测时刻前二十四小时成功审计数，左闭右开。 */
  auditSuccess: number
  /** 同一时间窗内的拒绝审计数。 */
  auditDenied: number
}

/** 当前队列统计，仅限当前空间。 */
export interface QueueMetrics {
  /** 异步队列种类。 */
  kind: 'OUTBOX' | 'SCAN'
  /** 待领取总数，含退避。 */
  pending: number
  /** 执行中总数，含租约已过期。 */
  processing: number
  /** 终态失败数。 */
  failed: number
  /** 已中继或已完成数。 */
  completed: number
  /** 待领取中至少尝试过一次的任务数。 */
  retrying: number
  /** 保留任务当前尝试次数扣除首次领取后之和，任务重置后重新累计。 */
  retries: number
  /** 执行中超过租约的任务数。 */
  expired: number
  /** 已到可执行时间但未领取的最长等待秒数，未到期或无等待时为零。 */
  oldestReadySeconds: number
}

/** 任务追踪元数据，仅限当前空间。 */
export interface TaskObservation {
  /** 异步队列种类。 */
  kind: 'OUTBOX' | 'SCAN'
  /** 事件或扫描任务标识。 */
  id: string
  /** 当前持久化状态。 */
  status: 'PENDING' | 'PROCESSING' | 'PUBLISHED' | 'COMPLETED' | 'FAILED'
  /** 领取次数，含首次。 */
  attempts: number
  /** 创建时刻，带时区偏移。 */
  createdAt: string
  /** 待领取时的最早可执行时间。 */
  availableAt?: string
  /** 来源请求标识，历史数据可能缺失。 */
  requestId?: string
  /** 来源链路标识，历史数据可能缺失。 */
  traceId?: string
}
