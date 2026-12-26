/** 认证面板当前展示的模式。 */
export type AuthMode = 'login' | 'register'

/** 主工作区当前展示的页面标识。 */
export type PageKey = 'overview' | 'assets' | 'members' | 'audit'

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

/** 工作空间基础信息。 */
export interface Workspace {
  id: string
  name: string
  /** IANA 时区名称。 */
  timezone: string
  createdAt: string
}

/** 内容资产基础信息。 */
export interface Asset {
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
  createdAt: string
}

/** 工作空间成员信息。 */
export type WorkspaceRole = 'OWNER' | 'ADMIN' | 'OPERATOR' | 'PRODUCER' | 'REVIEWER' | 'PUBLISHER' | 'CONSUMER' | 'VIEWER'
export type WorkspacePermission = 'WORKSPACE_MANAGE_MEMBERS' | 'WORKSPACE_VIEW_AUDIT' | 'ASSET_READ' | 'ASSET_WRITE' | 'ASSET_REVIEW' | 'ASSET_PUBLISH' | 'ASSET_WITHDRAW' | 'FILE_READ' | 'FILE_WRITE'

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

export interface Member {
  workspaceId: string
  userId: string
  username: string
  displayName: string
  /** 兼容主角色，仅供展示；授权使用 permissions。 */
  roleCode: WorkspaceRole
  roles: WorkspaceRole[]
  permissions: WorkspacePermission[]
  lockVersion: number
  /** ACTIVE：有效成员；DISABLED：已停用。 */
  status: 'ACTIVE' | 'DISABLED'
}

export interface MemberUpdate {
  roles: WorkspaceRole[]
  status: Member['status']
  lockVersion: number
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
