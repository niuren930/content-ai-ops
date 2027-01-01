import type { IndustryInsights, IndustryQuery, IndustryAnswer } from '../types/insights'
import type { QualityCheck, IndustryChange, IndustryChoice, IndustryModule, IndustryPreview, IndustryReceipt } from '../types/industry'
import { reportApi } from './reports'
import type { FileLifecycleStatus, FileLifecycleView, FileRetentionPolicy, WorkspaceUploadPolicy, UploadTransferOptions } from '../types/api'
import type {
  Asset,
  AssetFolder,
  ContentTypeRule,
  TeamFolder,
  AssetMark,
  AssetFile,
  FileTextSearch,
  KnowledgeAnswer,
  KnowledgeReference,
  AuditEvent,
  LoginResponse,
  Member,
  MemberUpdate,
  AudienceBatch,
  MemberInvitation,
  WorkspaceMetrics,
  WorkspaceRole,
  CustomRole, RoleDraft, RoleCatalog,
  AssetVersion,
  VersionContent,
  MetadataSuggestion,
  VersionDecision,
  ReviewerOption,
  PageResult,
  User,
  Workspace,
  WorkspaceOptions,
  WorkspaceTemplate,
  WorkspaceConfiguration,
  Plan,
  RequirementSnapshot,
  RequirementStatus,
  CoverageView,
  CoverageRun,
  Gap,
  WorkOrder,
  WorkOrderStatus,
  ProductionQuery,
  ProductionReport,
  UsageReport,
  WorkOrderDetail,
  WorkOrderCandidate,
  WorkOrderPath,
  DeliverableVersion,
  DeliverableReview,
  ReviewCheck,
  SourceLicense,
  ReleaseView,
  ReleaseStatus,
  ReceiptStatus,
  ExternalCopyDisposition,
  CatalogView,
  ClaimView,
  ClaimCount,
  TargetProgress, WorkspaceUnit, UnitProgress, InboxNotice, InboxFilter,
  ClaimQuery,
  ClaimEvent,
  FeedbackView,
  FeedbackQuery,
  FeedbackSummary,
  FeedbackStatus,
  FeedbackDetail,
  BusinessExport,
  UploadJob,
  UploadJobStatus,
  UploadBatch,
  UploadBatchCancelResult,
  UploadBatchDetail,
  UploadConfirmAction,
  ImportJobSummary,
  ImportJobDetail,
  ImportJobStatus,
  ImportAction,
} from '../types/api'
import { hashParts, partBytes, sendParts } from './uploadParts'
import type { ApiClient } from './client'

/** 注册接口请求体。 */
export interface RegisterPayload {
  username: string
  password: string
  displayName: string
}

/** 登录接口请求体。 */
export interface LoginPayload {
  username: string
  password: string
}

/** 创建或修改计划时提交的可编辑配置。 */
export interface PlanPayload {
  title: string
  purpose: Plan['purpose']
  audience: string
  channel: string
  region: string
  timezone: string
  useFrom: string
  useUntil: string
  preparationDeadline: string
  ownerId?: string | null
}

/** 创建或修改需求时提交的不可变修订字段。 */
export interface RequirementPayload {
  /** 行业需求编辑时看到的规则绑定代次。 */
  bindingEpoch?: number
  /** 更新时省略保留旧条件，空对象清除条件。 */
  matchFields?: Record<string, string>
  /** 更新时省略沿用现有的独占设置。 */
  exclusive?: boolean
  stableKey?: string
  status?: RequirementStatus
  title: string
  typeCode: string
  quantity: number
  required: boolean
  deadlineAt: string
  acceptanceItems: string[]
  changeReason: string
  lockVersion?: number
}

/** 从缺口创建制作单。 */
export interface CreateWorkOrderPayload {
  gapId: string
  requirementRevisionId: string
  path: WorkOrderPath
  title: string
  formatSpec: string
  quantity: number
  assigneeId: string | null
  reviewerId: string
  dueAt: string
  targetAssetId: string | null
}

/** 提交不可变制作稿件。 */
export interface DeliverablePayload {
  /** 制作人补充的行业事实，派单条件保持不变。 */
  businessFields?: Record<string, string>
  lockVersion: number
  title: string
  fileIds: string[]
  sourceLicense: SourceLicense
  evidence: Record<string, string>
  notes: string
}

/** 发布清单锁定内容项。 */
export interface ReleaseItemPayload {
  assetId: string
  versionId: string
}

/** 创建或追加发布清单修订。 */
export interface ReleasePayload {
  planId?: string
  title: string
  items: ReleaseItemPayload[]
  openFrom: string
  openUntil: string
  timezone?: string
  note: string
}

/** 确认上传任务的请求体。 */
export interface UploadJobConfirmPayload {
  action: UploadConfirmAction
  assetId?: string
  title?: string
  previousVersionId?: string
  content?: VersionContent
}

/** 导入单行确认选择：未提交的行按预览建议执行。 */
export interface ImportRowDecisionPayload {
  rowNo: number
  action: ImportAction
  assetId?: string
  previousVersionId?: string
}

/** 人工渠道回执。 */
export interface ReceiptPayload {
  releaseItemId: string
  targetIdentity: string
  entryUrl: string
  evidence: string
  status: ReceiptStatus
  note: string
}

/** 封装平台全部业务接口，统一维护路径与请求体结构。 */
export class PlatformApi {
  /** 所有报告请求沿用同一登录会话。 */
  reports(workspaceId: string) { return reportApi(this.client, workspaceId) }

  /** 播放时取当前已确认的账号标识，防止另一标签页变更 Cookie 后沿用旧页面。 */
  constructor(private readonly client: ApiClient, private readonly viewer: () => string | undefined = () => undefined) {}

  /** 仅用于展示检查能力，禁止从健康状态推断单个文件可用。 */
  scanConfig() {
    return this.client.request<import('../composables/useScanner').ScanConfig>('/health', { cache: 'no-store' })
  }

  /** 仅请求当前空间的审计级指标，按标识精确筛选任务。 */
  workspaceMetrics(workspaceId: string, correlation: string) {
    const query = correlation ? `?correlation=${encodeURIComponent(correlation)}` : ''
    return this.client.request<WorkspaceMetrics>(`/workspaces/${workspaceId}/operations/metrics${query}`)
  }

  /** 管理员查本空间邀请，未指定空间时只查本人收件箱。 */
  invitations(workspaceId: string | undefined, page: number) {
    const base = workspaceId ? `/workspaces/${workspaceId}` : '/workspaces'
    return this.client.request<PageResult<MemberInvitation>>(`${base}/invitations?page=${page}&size=20`)
  }

  /** 冻结用户名、角色组合和受众组，不直接授予权限。 */
  invite(workspaceId: string, username: string, roles: WorkspaceRole[], audienceGroups: string[]) {
    return this.client.request<MemberInvitation>(`/workspaces/${workspaceId}/invitations`, {
      method: 'POST', body: JSON.stringify({ username, roles, audienceGroups }),
    })
  }

  /** 重发时沿用原邀请范围，旧标识立即失效。 */
  reissueInvitation(item: MemberInvitation) {
    return this.client.request<MemberInvitation>(`/workspaces/${item.workspaceId}/invitations/${item.id}/reissue`, { method: 'POST' })
  }

  /** 撤销当前签发，不自动重试。 */
  revokeInvitation(item: MemberInvitation) {
    return this.client.request<void>(`/workspaces/${item.workspaceId}/invitations/${item.id}`, { method: 'DELETE' })
  }

  /** 受邀人不能在接受时改写授权参数。 */
  acceptInvitation(item: MemberInvitation) {
    return this.client.request<Member>(`/workspaces/${item.workspaceId}/invitations/${item.id}/accept`, { method: 'POST' })
  }

  /** 每次下载由服务端重验导出权与对象可见范围。 */
  downloadBusinessDetails(workspaceId: string) {
    return this.client.download(`/workspaces/${workspaceId}/exports/business/details`)
  }

  /** 获取当前导入任务的失败和待补证据行。 */
  downloadImportErrors(workspaceId: string, jobId: string) {
    return this.client.download(`/workspaces/${workspaceId}/import-jobs/${jobId}/errors.csv`)
  }

  /** 注册新用户。 */
  register(payload: RegisterPayload) {
    return this.client.request<User>('/auth/register', {
      method: 'POST',
      body: JSON.stringify(payload),
    })
  }

  /** 登录并创建会话。 */
  login(payload: LoginPayload) {
    return this.client.request<LoginResponse>('/auth/login', {
      method: 'POST',
      body: JSON.stringify(payload),
    })
  }

  /** 注销当前会话。 */
  logout() {
    return this.client.request<null>('/auth/logout', { method: 'POST' })
  }

  /** 查询当前登录用户。 */
  me() {
    return this.client.request<User>('/auth/me')
  }

  /** 创建前读取可信目录，避免前后端分开维护行业配置。 */
  listWorkspaceTemplates() {
    return this.client.request<WorkspaceTemplate[]>('/workspaces/templates')
  }

  /** 分页查询当前用户可访问的工作空间。 */
  listWorkspaces(page = 0, size = 20) {
    return this.client.request<PageResult<Workspace>>(`/workspaces?page=${page}&size=${size}`)
  }

  /** 创建新的工作空间。 */
  createWorkspace(name: string, timezone: string, options?: WorkspaceOptions) {
    return this.client.request<Workspace>('/workspaces', {
      method: 'POST',
      body: JSON.stringify({ name, ...options, timezone }),
    })
  }

  /** 更新当前空间的功能组合，保留既有成员与数据。 */
  updateWorkspaceFeatures(workspaceId: string, configuration: WorkspaceConfiguration) {
    return this.client.request<Workspace>(`/workspaces/${workspaceId}/features`, {
      method: 'PUT',
      body: JSON.stringify(configuration),
    })
  }

  /** 目录条件在授权范围内先筛选再分页，工作台省略条件时沿用原始地址。 */
  listAssets(workspaceId: string, page = 0, size = 50, filters: {
    /** 在授权范围内检索内容、标签和附件。 */
    keyword?: string
    /** 人工分类标签。 */
    label?: string
    /** 不含点的文件扩展名。 */
    extension?: string
    /** 顶层含子目录。 */
    teamFolderId?: string
    /** 个人收藏或最近访问。 */
    view?: 'RECENT' | 'FAVORITES'
    /** 按本人在当前空间的归类筛选。 */
    folderId?: string
    /** 仅未归类的内容。 */
    unfiled?: boolean
    /** 仅本人创建的内容。 */
    mine?: boolean
    /** 标题字面片段，百分号和下划线不作通配符。 */
    title?: string
    /** 根据撤回标记与正式版指针区分发布状态。 */
    publication?: 'PENDING' | 'PUBLISHED' | 'WITHDRAWN'
    /** 由服务端统一处理同值排序。 */
    sort?: 'NEWEST' | 'OLDEST' | 'TITLE'
  } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) })
    for (const key of ['keyword', 'teamFolderId', 'view', 'label', 'extension'] as const) {
      const value = filters[key]?.trim()
      if (value) params.set(key, value)
    }
    if (filters.title?.trim()) params.set('title', filters.title.trim())
    if (filters.publication) params.set('publication', filters.publication)
    if (filters.sort) params.set('sort', filters.sort)
    if (filters.folderId) params.set('folderId', filters.folderId)
    if (filters.unfiled) params.set('unfiled', 'true')
    if (filters.mine) params.set('mine', 'true')
    return this.client.request<PageResult<Asset>>(`/workspaces/${workspaceId}/assets?${params}`)
  }

  /** 读取可见的两级团队目录。 */
  teamFolders(workspace: string) {
    return this.client.request<TeamFolder[]>(`/workspaces/${workspace}/library/folders`)
  }

  /** 创建或按原版本修改目录。 */
  saveTeamFolder(workspace: string, folder: Partial<TeamFolder> & { name: string }) {
    return this.client.request<TeamFolder>(`/workspaces/${workspace}/library/folders`, { method: 'POST', body: JSON.stringify(folder) })
  }

  /** 删除目录仅解除团队归类。 */
  deleteTeamFolder(workspace: string, folder: TeamFolder) {
    return this.client.request<void>(`/workspaces/${workspace}/library/folders/${folder.id}?lockVersion=${folder.lockVersion}`, { method: 'DELETE' })
  }

  /** 和个人目录分开提交，空目标明确表示移出团队目录。 */
  placeAssets(workspace: string, assetIds: string[], folderId?: string) {
    return this.client.request<void>(`/workspaces/${workspace}/library/placement`, {
      method: 'PUT', body: JSON.stringify({ assetIds, folderId, remove: !folderId }),
    })
  }

  /** 批量修改一个共享分类标签。 */
  labelAssets(workspace: string, assetIds: string[], label: string, remove: boolean) {
    return this.client.request<void>(`/workspaces/${workspace}/library/labels`, {
      method: 'PUT', body: JSON.stringify({ assetIds, label, remove }),
    })
  }

  /** 同一页只读取一次个人收藏状态和共享标签。 */
  assetMarks(workspace: string, ids: string[]) {
    const params = new URLSearchParams()
    ids.forEach(id => params.append('assetIds', id))
    return this.client.request<AssetMark[]>(`/workspaces/${workspace}/library/marks?${params}`)
  }

  /** 直接设置目标状态，重试不反转。 */
  favoriteAsset(workspace: string, assetId: string, favorite: boolean) {
    return this.client.request<void>(`/workspaces/${workspace}/library/favorites/${assetId}?favorite=${favorite}`, { method: 'PUT' })
  }

  /** 只在成功打开详情时写入。 */
  visitAsset(workspace: string, assetId: string) {
    return this.client.request<void>(`/workspaces/${workspace}/library/visits/${assetId}`, { method: 'POST' })
  }

  /** 仅在展开个人目录时读取当前账号的文件夹。 */
  assetFolders(workspaceId: string) {
    return this.client.request<AssetFolder[]>(`/workspaces/${workspaceId}/asset-folders`)
  }

  /** 新建或基于旧版本重命名文件夹。 */
  saveAssetFolder(workspaceId: string, name: string, folder?: AssetFolder) {
    return this.client.request<AssetFolder>(`/workspaces/${workspaceId}/asset-folders${folder ? '/' + folder.id : ''}`, {
      method: folder ? 'PUT' : 'POST', body: JSON.stringify({ name, lockVersion: folder?.lockVersion }),
    })
  }

  /** 移除目录只会解除当前成员的归类。 */
  deleteAssetFolder(workspaceId: string, folder: AssetFolder) {
    return this.client.request<void>(`/workspaces/${workspaceId}/asset-folders/${folder.id}?lockVersion=${folder.lockVersion}`, { method: 'DELETE' })
  }

  /** 同一批次进入指定目录，目标为空字符串时明确移回未归类。 */
  moveAssets(workspaceId: string, assetIds: string[], folderId: string) {
    // 统一处理快速上传和空白草稿携带的目录位置，团队前缀不会发到个人目录接口。
    if (folderId.startsWith('team:')) return this.placeAssets(workspaceId, assetIds, folderId.slice(5))
    return this.client.request<void>(`/workspaces/${workspaceId}/asset-folders/items`, {
      method: 'PUT', body: JSON.stringify({ assetIds, folderId: folderId || undefined, unfiled: !folderId }),
    })
  }

  /** 在指定工作空间内创建草稿资产。 */
  createAsset(workspaceId: string, title: string, requestKey: string = crypto.randomUUID()) {
    return this.client.command<Asset>(`/workspaces/${workspaceId}/assets`, {
      method: 'POST',
      body: JSON.stringify({ title }),
    }, requestKey)
  }

  getAsset(workspaceId: string, assetId: string) {
    return this.client.request<Asset>(`/workspaces/${workspaceId}/assets/${assetId}`)
  }

  /** 仅更新当前草稿标题，版本冲突须由用户重新核对。 */
  renameAsset(workspaceId: string, assetId: string, title: string, lockVersion: number) {
    return this.client.request<Asset>(`/workspaces/${workspaceId}/assets/${assetId}/title`, {
      method: 'PUT', body: JSON.stringify({ title, lockVersion }),
    })
  }

  /** 顶栏只查询当前账号在该空间的未读数量。 */
  unreadNotices(workspaceId: string) {
    return this.client.request<number>('/workspaces/' + workspaceId + '/inbox/unread', { cache: 'no-store' })
  }

  /** 通过服务端业务时钟和实时权限读取一页消息。 */
  inbox(workspaceId: string, filter: InboxFilter | 'EXPIRING' | 'EXPIRING_SOON' | 'EXPIRED', page: number, size: number) {
    const query = new URLSearchParams({ filter, page: String(page), size: String(size) })
    return this.client.request<PageResult<InboxNotice>>('/workspaces/' + workspaceId + '/inbox?' + query, { cache: 'no-store' })
  }

  /** 按已展示的键标记本人已读，实际业务处理仍需单独提交。 */
  readNotices(workspaceId: string, keys: string[]) {
    return this.client.request<null>('/workspaces/' + workspaceId + '/inbox/read', { method: 'POST', body: JSON.stringify({ keys }) })
  }

  /** 定位早于首屏的版本时也须由服务端重新校验读取范围。 */
  getVersion(workspaceId: string, assetId: string, versionId: string) {
    return this.client.request<AssetVersion>('/workspaces/' + workspaceId + '/assets/' + assetId + '/versions/' + versionId, { cache: 'no-store' })
  }

  listVersions(workspaceId: string, assetId: string, page = 0) {
    return this.client.request<PageResult<AssetVersion>>(`/workspaces/${workspaceId}/assets/${assetId}/versions?page=${page}&size=50`)
  }

  /** 建议按精确版本和附件生成，不提交文件正文、地址或身份。 */
  suggestMetadata(workspaceId: string, assetId: string, versionId: string, fileId: string, signal: AbortSignal) {
    return this.client.request<MetadataSuggestion>(`/workspaces/${workspaceId}/assets/${assetId}/versions/${versionId}/files/${fileId}/metadata-suggestions`, {
      method: 'POST', signal, cache: 'no-store',
    })
  }

  createVersion(workspaceId: string, assetId: string, requestKey: string, content: VersionContent, previousVersionId: string | null) {
    return this.client.request<AssetVersion>(`/workspaces/${workspaceId}/assets/${assetId}/versions`, {
      method: 'POST', headers: { 'Idempotency-Key': requestKey }, body: JSON.stringify({ content, previousVersionId }),
    })
  }

  versionAction(workspaceId: string, assetId: string, versionId: string,
    action: 'submit' | 'review' | 'license' | 'publish' | 'withdraw', body: object) {
    return this.client.request<AssetVersion>(`/workspaces/${workspaceId}/assets/${assetId}/versions/${versionId}/${action}`, {
      method: 'POST', body: JSON.stringify(body),
    })
  }

  /** 读取当前有权查看的具体版本的专业检查结果。 */
  qualityChecks(workspaceId: string, assetId: string, versionId: string) {
    return this.client.request<QualityCheck[]>('/workspaces/' + workspaceId + '/assets/' + assetId + '/versions/' + versionId + '/quality-checks', { cache: 'no-store' })
  }

  versionDecisions(workspaceId: string, assetId: string, versionId: string, page = 0) {
    return this.client.request<PageResult<VersionDecision>>(`/workspaces/${workspaceId}/assets/${assetId}/versions/${versionId}/decisions?page=${page}&size=50`)
  }

  listReviewers(workspaceId: string, assetId: string, page = 0) {
    return this.client.request<PageResult<ReviewerOption>>(`/workspaces/${workspaceId}/assets/${assetId}/versions/reviewers?page=${page}&size=100`)
  }

  downloadVersionFile(workspaceId: string, assetId: string, versionId: string, fileId: string) {
    return this.client.download(`/workspaces/${workspaceId}/assets/${assetId}/versions/${versionId}/files/${fileId}/content`)
  }

  /** 文件生命周期列表按当前对象读取范围分页，不加载文件正文。 */
  listFiles(workspaceId: string, status: FileLifecycleStatus | '' = '', page = 0, size = 20) {
    const query = new URLSearchParams({ page: String(page), size: String(size) })
    if (status) query.set('lifecycleStatus', status)
    return this.client.request<PageResult<FileLifecycleView>>(`/workspaces/${workspaceId}/files?${query}`)
  }
  /** 在操作前读取最新版本、保留期和引用阻断。 */
  fileLifecycle(workspaceId: string, fileId: string) {
    return this.client.request<FileLifecycleView>(`/workspaces/${workspaceId}/files/${fileId}/lifecycle`)
  }
  /** 默认业务归档保留字节和历史引用。 */
  archiveFile(workspaceId: string, fileId: string, lockVersion: number, reason: string) {
    return this.client.request<FileLifecycleView>(`/workspaces/${workspaceId}/files/${fileId}/archive`, { method: 'POST', body: JSON.stringify({ lockVersion, reason }) })
  }
  /** 恢复会由服务端核对字节完整性，不改变安全与许可状态。 */
  restoreFile(workspaceId: string, fileId: string, lockVersion: number, reason: string) {
    return this.client.request<FileLifecycleView>(`/workspaces/${workspaceId}/files/${fileId}/restore`, { method: 'POST', body: JSON.stringify({ lockVersion, reason }) })
  }
  /** 管理员二次确认清理，服务端仍重新检查所有引用和保留策略。 */
  purgeFile(workspaceId: string, fileId: string, payload: { lockVersion: number; sha256: string; confirmation: string; reason: string }) {
    return this.client.request<FileLifecycleView>(`/workspaces/${workspaceId}/files/${fileId}/purge`, { method: 'POST', body: JSON.stringify(payload) })
  }
  /** 读取空间保留期限与人工清理开关。 */
  fileRetentionPolicy(workspaceId: string) {
    return this.client.request<FileRetentionPolicy>(`/workspaces/${workspaceId}/file-retention-policy`)
  }
  /** 管理员使用策略并发版本提交完整限制。 */
  updateFileRetentionPolicy(workspaceId: string, policy: FileRetentionPolicy) {
    return this.client.request<FileRetentionPolicy>(`/workspaces/${workspaceId}/file-retention-policy`, { method: 'PUT', body: JSON.stringify(policy) })
  }

  /** 每页批量选择一次封面，未授权的附件不返回元数据。 */
  assetPreviews(workspaceId: string, ids: string[], signal: AbortSignal) {
    const params = new URLSearchParams()
    ids.forEach(id => params.append('assetIds', id))
    return this.client.request<AssetFile[]>(`/workspaces/${workspaceId}/library/previews?${params}`, { signal })
  }

  /** 直接按空间、资产和文件核验预览；切换或关闭时取消响应流。 */
  previewAssetFile(workspaceId: string, assetId: string, fileId: string, thumbnail: boolean, signal: AbortSignal) {
    return this.client.download(`/workspaces/${workspaceId}/assets/${assetId}/files/${fileId}/preview${thumbnail ? '?thumbnail=true' : ''}`, signal)
  }

  /** 为当前附件构造仅在同源登录会话有效的播放地址，不把登录凭据交给播放器。 */
  async playbackSource(file: AssetFile, signal: AbortSignal) {
    const viewer = this.viewer()
    if (!viewer || !['audio/mpeg', 'video/mp4'].includes(file.mimeType)) throw new Error('请重新登录并选择音视频附件。')
    const params = new URLSearchParams({ viewer, revision: String(file.storageRevision) })
    const path = `/workspaces/${file.workspaceId}/assets/${file.assetId}/files/${file.fileId}/playback?${params}`
    return this.client.playback(path, file.mimeType, file.sizeBytes, signal)
  }

  /** 查询正式版引文，原问题不进入 URL、浏览器缓存或自动重试。 */
  askLibrary(workspaceId: string, question: string, useModel: boolean, signal: AbortSignal, reference?: KnowledgeReference, hybrid = false) {
    // 即便调用方传入整条引文，也只提交限定范围所需的四个坐标。
    const source = reference && { assetId: reference.assetId, versionId: reference.versionId, fileId: reference.fileId, revision: reference.revision }
    return this.client.request<KnowledgeAnswer>('/workspaces/' + workspaceId + '/library/answers', {
      method: 'POST', body: JSON.stringify({ question, useModel, source, hybrid: hybrid || undefined }), cache: 'no-store', signal,
    })
  }

  /** 正文关键词仅放请求体，不通过 URL、自动建议或缓存传递。 */
  searchFileText(workspaceId: string, keyword: string, page: number, size: number, signal: AbortSignal, currentOnly = false) {
    const params = new URLSearchParams({ page: String(page), size: String(size) })
    return this.client.request<FileTextSearch>('/workspaces/' + workspaceId + '/library/text-search?' + params,
      { method: 'POST', body: JSON.stringify({ keyword, currentOnly }), signal, cache: 'no-store' })
  }

  /** 分页查询指定资产关联的文件。 */
  listAssetFiles(workspaceId: string, assetId: string, page = 0, size = 50) {
    return this.client.request<PageResult<AssetFile>>(
      `/workspaces/${workspaceId}/assets/${assetId}/files?page=${page}&size=${size}`,
    )
  }

  /** 上传文件并幂等关联到指定资产。 */
  uploadAssetFile(workspaceId: string, assetId: string, file: File) {
    const form = new FormData()
    form.append('file', file)
    return this.client.request<AssetFile>(`/workspaces/${workspaceId}/assets/${assetId}/files`, {
      method: 'POST',
      body: form,
    })
  }

  /** 下载指定文件内容。 */
  downloadAssetFile(workspaceId: string, fileId: string) {
    return this.client.download(`/workspaces/${workspaceId}/files/${fileId}/content`)
  }

  /** 分页查询指定工作空间内的成员。 */
  listMembers(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<Member>>(
      `/workspaces/${workspaceId}/members?page=${page}&size=${size}`,
    )
  }

  /** 当前成员读取资料类型，不缓存其他空间的配置。 */
  contentTypes(workspaceId: string) {
    return this.client.request<ContentTypeRule[]>(`/workspaces/${workspaceId}/content-types`)
  }

  /** 按上次读取的修订号追加类型定义，冲突时由管理员重新核对。 */
  saveContentType(workspaceId: string, rule: ContentTypeRule) {
    return this.client.request<ContentTypeRule>(`/workspaces/${workspaceId}/content-types`, {
      method: 'POST', body: JSON.stringify(rule),
    })
  }

  /** 按页读取组织单位，不能由受众组名推测。 */
  units(workspaceId: string, page: number, size: number) {
    return this.client.request<PageResult<WorkspaceUnit>>(`/workspaces/${workspaceId}/units?page=${page}&size=${size}`)
  }

  /** 新建时仅提交名称，改名或调整状态明确提交旧版本。 */
  saveUnit(workspaceId: string, name: string, unit?: WorkspaceUnit) {
    const body = unit ? { name, enabled: unit.enabled, lockVersion: unit.lockVersion } : { name }
    return this.client.request<WorkspaceUnit>('/workspaces/' + workspaceId + '/units' + (unit ? '/' + unit.id : ''), {
      method: unit ? 'PUT' : 'POST', body: JSON.stringify(body),
    })
  }

  /** 使用原始选择中的成员版本，禁止提交角色、权限和受众。 */
  changeUnitMembers(workspaceId: string, unit: WorkspaceUnit, assign: boolean, selection: Member[]) {
    const members = selection.map(({ userId, lockVersion }) => ({ userId, lockVersion }))
    return this.client.request<null>('/workspaces/' + workspaceId + '/units/' + unit.id + '/members', {
      method: 'POST', body: JSON.stringify({ lockVersion: unit.lockVersion, assign, members }),
    })
  }

  /** 读取当前空间角色目录，服务端复核成员管理权限。 */
  roleCatalog(workspaceId: string) {
    return this.client.request<RoleCatalog>(`/workspaces/${workspaceId}/roles`)
  }

  /** 新建或按角色版本更新，不重试未知的写入结果。 */
  saveRole(workspaceId: string, draft: RoleDraft, id?: string) {
    return this.client.request<CustomRole>(`/workspaces/${workspaceId}/roles${id ? '/' + id : ''}`, {
      method: id ? 'PUT' : 'POST', body: JSON.stringify(draft),
    })
  }

  /** 服务端拒绝移除仍在使用的角色。 */
  deleteRole(workspaceId: string, role: CustomRole) {
    return this.client.request<void>(`/workspaces/${workspaceId}/roles/${role.id}?lockVersion=${role.lockVersion}`, { method: 'DELETE' })
  }

  currentMembership(workspaceId: string) {
    return this.client.request<Member>(`/workspaces/${workspaceId}/members/me`)
  }

  addMember(workspaceId: string, username: string, roles: WorkspaceRole[]) {
    return this.client.request<Member>(`/workspaces/${workspaceId}/members`, {
      method: 'POST', body: JSON.stringify({ username, roles }),
    })
  }

  updateMember(workspaceId: string, userId: string, update: MemberUpdate) {
    return this.client.request<Member>(`/workspaces/${workspaceId}/members/${userId}`, {
      method: 'PUT', body: JSON.stringify(update),
    })
  }

  /** 按输入搜索本空间受众名称，计划表单不读取成员名单。 */
  audienceNames(workspaceId: string, query: string) {
    return this.client.request<string[]>(`/workspaces/${workspaceId}/audience-groups?query=${encodeURIComponent(query)}`)
  }

  /** 一次只调整一个受众组，使用选中时的成员版本。 */
  changeAudienceMembers(workspaceId: string, batch: AudienceBatch) {
    return this.client.request<void>(`/workspaces/${workspaceId}/audience-groups/members`, {
      method: 'PUT', body: JSON.stringify(batch),
    })
  }

  /** 单成员编辑仍提交完整受众组。 */
  updateMemberAudiences(workspaceId: string, userId: string, audienceGroups: string[], lockVersion: number) {
    return this.client.request<Member>(`/workspaces/${workspaceId}/members/${userId}/audiences`, {
      method: 'PUT',
      body: JSON.stringify({ audienceGroups, lockVersion }),
    })
  }

  /** 分页查询指定工作空间内的审计事件。 */
  listAudit(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<AuditEvent>>(
      `/workspaces/${workspaceId}/audit?page=${page}&size=${size}`,
    )
  }

  listPlans(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<Plan>>(`/workspaces/${workspaceId}/plans?page=${page}&size=${size}`)
  }

  /** 分发时重新核对指定计划的锁版本，避免误启用他人改动的草稿。 */
  getPlan(workspaceId: string, planId: string) {
    return this.client.request<Plan>(`/workspaces/${workspaceId}/plans/${planId}`)
  }

  createPlan(workspaceId: string, requestKey: string, payload: PlanPayload) {
    return this.client.request<Plan>(`/workspaces/${workspaceId}/plans`, {
      method: 'POST', headers: { 'Idempotency-Key': requestKey }, body: JSON.stringify(payload),
    })
  }

  updatePlan(workspaceId: string, planId: string, lockVersion: number, payload: PlanPayload) {
    return this.client.request<Plan>(`/workspaces/${workspaceId}/plans/${planId}`, {
      method: 'PATCH', body: JSON.stringify({ ...payload, lockVersion }),
    })
  }

  activatePlan(workspaceId: string, planId: string, lockVersion: number) {
    return this.client.request<Plan>(`/workspaces/${workspaceId}/plans/${planId}/activate`, {
      method: 'POST', body: JSON.stringify({ lockVersion }),
    })
  }

  /** 仅工作空间管理员可查看装配及启用状态。 */
  industryModules(workspaceId: string) {
    return this.client.request<IndustryModule[]>('/workspaces/' + workspaceId + '/extensions', { cache: 'no-store' })
  }

  /** 预检仅记录操作和影响范围。 */
  previewIndustry(workspaceId: string, key: string, change: IndustryChange) {
    return this.client.request<IndustryPreview>('/workspaces/' + workspaceId + '/extensions/' + encodeURIComponent(key) + '/preview', {
      method: 'POST', body: JSON.stringify(change),
    })
  }

  /** 提交唯一预检标识及并发前置条件，网络重发沿用同一键。 */
  confirmIndustry(workspaceId: string, preview: IndustryPreview, key: string) {
    return this.client.command<IndustryReceipt>('/workspaces/' + workspaceId + '/extensions/' + encodeURIComponent(preview.key) + '/' + preview.action.toLowerCase(), {
      method: 'POST', headers: { 'If-Match': '"' + preview.epoch + '"' }, body: JSON.stringify({ previewId: preview.previewId }),
    }, key)
  }

  /** 计划维护人员只获得本空间已启用的规则。 */
  industryChoices(workspaceId: string) {
    return this.client.request<IndustryChoice[]>('/workspaces/' + workspaceId + '/plans/industry-rules', { cache: 'no-store' })
  }

  listRequirements(workspaceId: string, planId: string, page = 0, size = 50) {
    return this.client.request<PageResult<RequirementSnapshot>>(
      `/workspaces/${workspaceId}/plans/${planId}/requirements?page=${page}&size=${size}`,
    )
  }

  createRequirement(workspaceId: string, planId: string, payload: RequirementPayload) {
    return this.client.request<RequirementSnapshot>(`/workspaces/${workspaceId}/plans/${planId}/requirements`, {
      method: 'POST', body: JSON.stringify(payload),
    })
  }

  updateRequirement(workspaceId: string, planId: string, requirementId: string, payload: RequirementPayload) {
    return this.client.request<RequirementSnapshot>(
      `/workspaces/${workspaceId}/plans/${planId}/requirements/${requirementId}`,
      { method: 'PATCH', body: JSON.stringify(payload) },
    )
  }

  getCoverage(workspaceId: string, planId: string) {
    return this.client.request<CoverageView>(`/workspaces/${workspaceId}/plans/${planId}/coverage`, { cache: 'no-store' })
  }

  recalculateCoverage(workspaceId: string, planId: string, requestKey: string) {
    return this.client.request<CoverageView>(`/workspaces/${workspaceId}/plans/${planId}/coverage/recalculate`, {
      method: 'POST', headers: { 'Idempotency-Key': requestKey },
    })
  }

  /** 只读指定计划内原始批次的指标与证据。 */
  industryInsights(workspaceId: string, planId: string, runId: string) {
    return this.client.request<IndustryInsights>('/workspaces/' + workspaceId + '/plans/' + planId + '/coverage/runs/' + runId + '/industry-insights', { cache: 'no-store' })
  }

  /** 明确传递只读查询和当前分组，禁止缓存复用。 */
  queryIndustry(workspaceId: string, planId: string, runId: string, query: IndustryQuery) {
    return this.client.request<IndustryAnswer>('/workspaces/' + workspaceId + '/plans/' + planId + '/coverage/runs/' + runId + '/industry-tools', {
      method: 'POST', body: JSON.stringify(query), cache: 'no-store',
    })
  }

  listCoverageRuns(workspaceId: string, planId: string, page = 0, size = 20) {
    return this.client.request<PageResult<CoverageRun>>(
      `/workspaces/${workspaceId}/plans/${planId}/coverage/runs?page=${page}&size=${size}`,
    )
  }

  listGaps(workspaceId: string, planId: string, page = 0, size = 100) {
    return this.client.request<PageResult<Gap>>(
      `/workspaces/${workspaceId}/plans/${planId}/gaps?page=${page}&size=${size}`,
    )
  }

  /** 制作指标与看板共用来源范围，汇总与本页任务证据由一次请求取得。 */
  productionReport(workspaceId: string, query: ProductionQuery, page = 0, size = 10, signal?: AbortSignal) {
    const params = new URLSearchParams({ period: query.period, focus: query.focus, page: String(page), size: String(size) })
    if (query.typeCode) params.set('typeCode', query.typeCode)
    return this.client.request<ProductionReport>('/workspaces/' + workspaceId + '/work-orders/report?' + params, { cache: 'no-store', signal })
  }

  listWorkOrders(workspaceId: string, status: WorkOrderStatus | '' = '', page = 0, size = 50, overview = false) {
    const filter = status ? `&status=${status}` : ''
    return this.client.request<PageResult<WorkOrder>>(
      `/workspaces/${workspaceId}/work-orders?page=${page}&size=${size}${filter}${overview ? '&overview=true' : ''}`,
    )
  }

  listWorkOrderCandidates(workspaceId: string, page = 0, size = 100) {
    return this.client.request<PageResult<WorkOrderCandidate>>(
      `/workspaces/${workspaceId}/work-orders/candidates?page=${page}&size=${size}`,
    )
  }

  createWorkOrder(workspaceId: string, requestKey: string, payload: CreateWorkOrderPayload) {
    return this.client.request<WorkOrder>(`/workspaces/${workspaceId}/work-orders`, {
      method: 'POST', headers: { 'Idempotency-Key': requestKey }, body: JSON.stringify(payload),
    })
  }

  getWorkOrder(workspaceId: string, workOrderId: string) {
    return this.client.request<WorkOrderDetail>(`/workspaces/${workspaceId}/work-orders/${workOrderId}`)
  }

  workOrderAction(workspaceId: string, workOrderId: string,
    action: 'assign' | 'accept' | 'reject' | 'cancel' | 'publish', body: object) {
    return this.client.request<WorkOrder>(
      `/workspaces/${workspaceId}/work-orders/${workOrderId}/${action}`,
      { method: 'POST', body: JSON.stringify(body) },
    )
  }

  submitDeliverable(workspaceId: string, workOrderId: string, requestKey: string, payload: DeliverablePayload) {
    return this.client.request<DeliverableVersion>(
      `/workspaces/${workspaceId}/work-orders/${workOrderId}/deliverables`,
      { method: 'POST', headers: { 'Idempotency-Key': requestKey }, body: JSON.stringify(payload) },
    )
  }

  reviewDeliverable(workspaceId: string, workOrderId: string, deliverableId: string,
    body: { lockVersion: number; approved: boolean; reason: string; checks: Record<string, ReviewCheck> }) {
    return this.client.request<DeliverableReview>(
      `/workspaces/${workspaceId}/work-orders/${workOrderId}/deliverables/${deliverableId}/review`,
      { method: 'POST', body: JSON.stringify(body) },
    )
  }

  downloadDeliverableFile(workspaceId: string, workOrderId: string, deliverableId: string, fileId: string) {
    return this.client.download(
      `/workspaces/${workspaceId}/work-orders/${workOrderId}/deliverables/${deliverableId}/files/${fileId}/content`,
    )
  }

  listReleases(workspaceId: string, status: ReleaseStatus | '' = '', page = 0, size = 50) {
    const filter = status ? `&status=${status}` : ''
    return this.client.request<PageResult<ReleaseView>>(
      `/workspaces/${workspaceId}/releases?page=${page}&size=${size}${filter}`,
    )
  }

  createRelease(workspaceId: string, requestKey: string, payload: ReleasePayload) {
    return this.client.request<ReleaseView>(`/workspaces/${workspaceId}/releases`, {
      method: 'POST',
      headers: { 'Idempotency-Key': requestKey },
      body: JSON.stringify(payload),
    })
  }

  getRelease(workspaceId: string, releaseId: string) {
    return this.client.request<ReleaseView>(`/workspaces/${workspaceId}/releases/${releaseId}`)
  }

  reviseRelease(workspaceId: string, releaseId: string, lockVersion: number, payload: Omit<ReleasePayload, 'planId'>) {
    return this.client.request<ReleaseView>(`/workspaces/${workspaceId}/releases/${releaseId}/revisions`, {
      method: 'POST',
      body: JSON.stringify({ ...payload, lockVersion }),
    })
  }

  releaseAction(workspaceId: string, releaseId: string, action: 'lock' | 'open' | 'close', lockVersion: number) {
    return this.client.request<ReleaseView>(`/workspaces/${workspaceId}/releases/${releaseId}/${action}`, {
      method: 'POST',
      body: JSON.stringify({ lockVersion }),
    })
  }

  invalidateRelease(workspaceId: string, releaseId: string, lockVersion: number, reason: string) {
    return this.client.request<ReleaseView>(`/workspaces/${workspaceId}/releases/${releaseId}/invalidate`, {
      method: 'POST',
      body: JSON.stringify({ lockVersion, reason }),
    })
  }

  recordReceipt(workspaceId: string, releaseId: string, requestKey: string, payload: ReceiptPayload) {
    return this.client.request<ReleaseView['receipts'][number]>(
      `/workspaces/${workspaceId}/releases/${releaseId}/receipts`,
      {
        method: 'POST',
        headers: { 'Idempotency-Key': requestKey },
        body: JSON.stringify(payload),
      },
    )
  }

  listDispositions(workspaceId: string, releaseId: string, page = 0, size = 50) {
    return this.client.request<PageResult<ExternalCopyDisposition>>(
      `/workspaces/${workspaceId}/releases/${releaseId}/dispositions?page=${page}&size=${size}`,
    )
  }

  resolveDisposition(workspaceId: string, dispositionId: string, lockVersion: number, note: string) {
    return this.client.request<ExternalCopyDisposition>(
      `/workspaces/${workspaceId}/external-copies/${dispositionId}/resolve`,
      { method: 'POST', body: JSON.stringify({ lockVersion, note }) },
    )
  }

  listClaimCatalog(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<CatalogView>>(
      `/workspaces/${workspaceId}/claim-catalog?page=${page}&size=${size}`,
    )
  }

  createClaim(workspaceId: string, releaseId: string, itemId: string, requestKey: string) {
    return this.client.request<ClaimView>(
      `/workspaces/${workspaceId}/releases/${releaseId}/items/${itemId}/claims`,
      { method: 'POST', headers: { 'Idempotency-Key': requestKey } },
    )
  }

  /** 查阅单页领取历史，权限和下载资格由服务端独立计算。 */
  listClaims(workspaceId: string, releaseId = '', page = 0, size = 50, filter: ClaimQuery = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) })
    for (const [key, value] of Object.entries({ releaseId, ...filter })) {
      if (value) params.set(key, String(value))
    }
    return this.client.request<PageResult<ClaimView>>(`/workspaces/${workspaceId}/claims?${params}`)
  }

  /** 清单使用率仅统计冻结的应领人员，返回当前修订供调用方核验。 */
  usageReport(workspaceId: string, releaseId: string, signal?: AbortSignal) {
    return this.client.request<UsageReport>('/workspaces/' + workspaceId + '/claims/usage?' + new URLSearchParams({ releaseId }), { cache: 'no-store', signal })
  }

  /** 仅在展开清单统计时汇总领取，不读取领取文件和事件。 */
  claimReport(workspaceId: string, releaseId: string) {
    return this.client.request<ClaimCount[]>(`/workspaces/${workspaceId}/claims/report?releaseId=${releaseId}`)
  }

  /** 分页核对当前清单开放时的应领名单，成员详情由服务端单独授权。 */
  targetProgress(workspaceId: string, releaseId: string, page: number, size: number) {
    const params = new URLSearchParams({ releaseId, page: String(page), size: String(size) })
    return this.client.request<TargetProgress>(`/workspaces/${workspaceId}/claims/targets?${params}`)
  }

  /** 按开放时的单位归属和同一人的整包完成情况汇总。 */
  unitProgress(workspaceId: string, releaseId: string, page: number, size: number, filter?: 'NO_RECIPIENT' | 'INCOMPLETE' | 'NO_CONFIRMATION' | 'NOT_ALL_CONFIRMED') {
    const params = new URLSearchParams({ releaseId, page: String(page), size: String(size) })
    if (filter) params.set('filter', filter)
    return this.client.request<UnitProgress>('/workspaces/' + workspaceId + '/claims/unit-targets?' + params, { cache: 'no-store' })
  }

  getClaim(workspaceId: string, claimId: string) {
    return this.client.request<ClaimView>(`/workspaces/${workspaceId}/claims/${claimId}`)
  }

  recordClaimView(workspaceId: string, claimId: string) {
    return this.client.request<ClaimView>(`/workspaces/${workspaceId}/claims/${claimId}/view`, {
      method: 'POST',
    })
  }

  confirmClaimUse(workspaceId: string, claimId: string, note: string) {
    return this.client.request<ClaimView>(`/workspaces/${workspaceId}/claims/${claimId}/confirm-use`, {
      method: 'POST',
      body: JSON.stringify({ note }),
    })
  }

  downloadClaimFile(workspaceId: string, claimId: string, fileId: string) {
    return this.client.download(`/workspaces/${workspaceId}/claims/${claimId}/files/${fileId}/content`)
  }

  listClaimEvents(workspaceId: string, claimId: string, page = 0, size = 20) {
    return this.client.request<PageResult<ClaimEvent>>(
      `/workspaces/${workspaceId}/claims/${claimId}/events?page=${page}&size=${size}`,
    )
  }

  /** 将队列筛选和图表范围传给服务端，避免浏览器扫描全部明细。 */
  listFeedback(workspaceId: string, status: FeedbackStatus | '' = '', page = 0, size = 50, filter: FeedbackQuery = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) })
    for (const [key, value] of Object.entries({ status, ...filter })) {
      if (value) params.set(key, String(value))
    }
    return this.client.request<PageResult<FeedbackView>>(`/workspaces/${workspaceId}/feedback?${params}`)
  }

  /** 读取独立于队列搜索和分页的统计快照。 */
  feedbackReport(workspaceId: string, period: number, source: FeedbackQuery['source']) {
    const params = new URLSearchParams({ period: String(period) })
    if (source) params.set('source', source)
    return this.client.request<FeedbackSummary>(`/workspaces/${workspaceId}/feedback/report?${params}`, { cache: 'no-store' })
  }

  createFeedback(
    workspaceId: string,
    requestKey: string,
    payload: {
      assetId: string
      versionId: string
      releaseId: string | null
      claimId: string | null
      scenario: string
      content: string
    },
  ) {
    return this.client.request<FeedbackDetail>(`/workspaces/${workspaceId}/feedback`, {
      method: 'POST',
      headers: { 'Idempotency-Key': requestKey },
      body: JSON.stringify(payload),
    })
  }

  getFeedback(workspaceId: string, feedbackId: string) {
    return this.client.request<FeedbackDetail>(`/workspaces/${workspaceId}/feedback/${feedbackId}`)
  }

  feedbackAction(
    workspaceId: string,
    feedbackId: string,
    action: 'triage' | 'actions' | 'close' | 'reject' | 'reopen',
    body: Record<string, unknown>,
  ) {
    return this.client.request<FeedbackDetail>(`/workspaces/${workspaceId}/feedback/${feedbackId}/${action}`, {
      method: 'POST',
      body: JSON.stringify(body),
    })
  }

  businessExport(workspaceId: string) {
    return this.client.request<BusinessExport>(`/workspaces/${workspaceId}/exports/business`)
  }

  /** 创建上传批次，用于归组多个连续上传的文件。 */
  createUploadBatch(workspaceId: string, requestKey: string = crypto.randomUUID()) {
    return this.client.command<UploadBatch>(`/workspaces/${workspaceId}/upload-batches`, { method: 'POST' }, requestKey)
  }

  /** 上传单个文件并返回带服务端预检结果的上传任务。 */
  uploadJob(workspaceId: string, file: File, batchId = '', options?: UploadTransferOptions) {
    if (options) return this.managedUpload(workspaceId, file, batchId, options)
    const form = new FormData()
    form.append('file', file)
    const query = batchId ? `?batchId=${encodeURIComponent(batchId)}` : ''
    return this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs${query}`, {
      method: 'POST',
      body: form,
    })
  }

  /** 上传前可见的实际空间限制。 */
  uploadPolicy(workspaceId: string) {
    return this.client.request<WorkspaceUploadPolicy>(`/workspaces/${workspaceId}/upload-policy`)
  }

  /** 管理员替换完整限制，使用读取到的版本防止并发覆盖。 */
  updateUploadPolicy(workspaceId: string, policy: WorkspaceUploadPolicy) {
    return this.client.request<WorkspaceUploadPolicy>(`/workspaces/${workspaceId}/upload-policy`, { method: 'PUT', body: JSON.stringify(policy) })
  }

  /** 先登记任务，再开始网络传输；失败与取消仍可按稳定任务身份查询。 */
  private async managedUpload(workspaceId: string, file: File, batchId: string, options: UploadTransferOptions): Promise<UploadJob> {
    const traceId = crypto.randomUUID()
    const headers = { 'X-Trace-Id': traceId }
    const hashes = options.resumeJob || file.size > partBytes ? await hashParts(file, options) : null
    const job = options.resumeJob ?? await this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/prepare`, {
      method: 'POST', signal: options.signal,
      headers: { ...headers, 'Idempotency-Key': options.prepareKey ?? crypto.randomUUID() },
      body: JSON.stringify({ batchId, originalName: file.name, declaredMimeType: file.type, declaredSizeBytes: file.size, retryOfJobId: options.retryOfJobId }),
    })
    options.onPrepared?.(job)
    if (hashes && ['QUEUED', 'RETRYING', 'UPLOADING'].includes(job.status)) {
      const root = `/workspaces/${workspaceId}/upload-jobs/${job.id}`
      try {
        if (job.status !== 'UPLOADING') {
          const started = await this.client.request<UploadJob>(root + '/start', { method: 'POST', headers, signal: options.signal })
          options.onStatus?.(started)
        }
        return await sendParts(this.client, root, job, file, hashes, options, traceId)
      } catch (error) {
        // 暂停或断网均保留清单。仅查询回执，不能用普通中断接口清除断点。
        if (!options.signal?.aborted) {
          const updated = await this.getUploadJob(workspaceId, job.id).catch(() => null)
          if (updated) {
            options.onStatus?.(updated)
            if (['READY_FOR_CONFIRM', 'IMPORTED'].includes(updated.status)) return updated
          }
        }
        throw error
      }
    }
    // 同键查询可能取回已结束的任务，不能再次启动、传输或中断该任务。
    if (!['QUEUED', 'RETRYING'].includes(job.status)) {
      if (['UPLOADING', 'UPLOADED', 'CHECKING'].includes(job.status)) throw new Error('任务仍在处理中，请稍后刷新状态')
      return job
    }
    if (options.signal?.aborted) {
      await this.client.request(`/workspaces/${workspaceId}/upload-jobs/${job.id}/cancel`, { method: 'POST', headers })
      throw new DOMException('上传已取消', 'AbortError')
    }
    try {
      const started = await this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/${job.id}/start`, { method: 'POST', signal: options.signal, headers })
      options.onStatus?.(started)
      const form = new FormData()
      form.append('file', file)
      return await this.client.upload<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/${job.id}/content`, form, { ...options, traceId })
    } catch (error) {
      try {
        const updated = await this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/${job.id}/${options.signal?.aborted ? 'cancel' : 'interrupt'}`, { method: 'POST', headers })
        options.onStatus?.(updated)
        // 服务端可能已提交，只有响应丢失；以已核实的成功结果结束当前尝试。
        if (!options.signal?.aborted && ['READY_FOR_CONFIRM', 'IMPORTED'].includes(updated.status)) return updated
      } catch { /* 原始网络或权限错误保留；无法报告时由后台超时恢复。 */ }
      throw error
    }
  }

  /** 分页查询上传任务，支持上传人、状态、批次、类型、失败原因与创建时间范围组合筛选。 */
  listUploadJobs(
    workspaceId: string,
    filters: {
      status?: UploadJobStatus | ''
      batchId?: string
      createdBy?: string
      extension?: string
      failureCode?: string
      createdFrom?: string
      createdTo?: string
      page?: number
      size?: number
    } = {},
  ) {
    const params = new URLSearchParams({
      page: String(filters.page ?? 0),
      size: String(filters.size ?? 50),
    })
    if (filters.status) params.set('status', filters.status)
    if (filters.batchId) params.set('batchId', filters.batchId)
    if (filters.createdBy) params.set('createdBy', filters.createdBy)
    if (filters.extension?.trim()) params.set('extension', filters.extension.trim())
    if (filters.failureCode?.trim()) params.set('failureCode', filters.failureCode.trim())
    if (filters.createdFrom) params.set('createdFrom', filters.createdFrom)
    if (filters.createdTo) params.set('createdTo', filters.createdTo)
    return this.client.request<PageResult<UploadJob>>(
      `/workspaces/${workspaceId}/upload-jobs?${params.toString()}`,
    )
  }

  /** 查询单个上传任务详情。 */
  getUploadJob(workspaceId: string, jobId: string) {
    return this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/${jobId}`)
  }

  /** 确认上传任务：新建资产、关联已有资产、追加版本或跳过。 */
  confirmUploadJob(workspaceId: string, jobId: string, payload: UploadJobConfirmPayload) {
    return this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/${jobId}/confirm`, {
      method: 'POST',
      body: JSON.stringify(payload),
    })
  }

  /** 取消尚未确认登记的上传任务。 */
  cancelUploadJob(workspaceId: string, jobId: string) {
    return this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/${jobId}/cancel`, {
      method: 'POST',
    })
  }

  /** 单项重试失败或隔离的上传任务：用替换文件重新预检并返回新任务。 */
  retryUploadJob(workspaceId: string, jobId: string, file: File, options?: UploadTransferOptions & { batchId: string }) {
    if (options) return this.managedUpload(workspaceId, file, options.batchId, { ...options, retryOfJobId: jobId })
    const form = new FormData()
    form.append('file', file)
    return this.client.request<UploadJob>(`/workspaces/${workspaceId}/upload-jobs/${jobId}/retry`, {
      method: 'POST',
      body: form,
    })
  }

  /** 分页查询上传批次，用于上传队列筛选和 CSV 导入选择目标批次。 */
  listUploadBatches(workspaceId: string, page = 0, size = 20) {
    return this.client.request<PageResult<UploadBatch>>(
      `/workspaces/${workspaceId}/upload-batches?page=${page}&size=${size}`,
    )
  }

  /** 查询上传批次详情与任务状态汇总数量。 */
  getUploadBatch(workspaceId: string, batchId: string) {
    return this.client.request<UploadBatchDetail>(`/workspaces/${workspaceId}/upload-batches/${batchId}`)
  }

  /** 取消上传批次内未登记任务，保留已登记任务与资产。 */
  cancelUploadBatch(workspaceId: string, batchId: string) {
    return this.client.request<UploadBatchCancelResult>(`/workspaces/${workspaceId}/upload-batches/${batchId}/cancel`, {
      method: 'POST',
    })
  }

  /** 上传 UTF-8 CSV 并生成逐行导入预览；可选字段映射为目标字段到 CSV 列名的对象。 */
  createImportJob(workspaceId: string, batchId: string, file: File, mapping?: Record<string, string>, requestKey: string = crypto.randomUUID()) {
    const form = new FormData()
    form.append('file', file)
    let query = `?batchId=${encodeURIComponent(batchId)}`
    if (mapping && Object.keys(mapping).length > 0) {
      query += `&mapping=${encodeURIComponent(JSON.stringify(mapping))}`
    }
    return this.client.command<ImportJobDetail>(`/workspaces/${workspaceId}/import-jobs${query}`, {
      method: 'POST',
      body: form,
    }, requestKey)
  }

  /** 分页查询导入任务摘要，支持批次与状态筛选。 */
  listImportJobs(
    workspaceId: string,
    filters: { batchId?: string; status?: ImportJobStatus | ''; page?: number; size?: number } = {},
  ) {
    const page = filters.page ?? 0
    const size = filters.size ?? 20
    const batch = filters.batchId ? `&batchId=${encodeURIComponent(filters.batchId)}` : ''
    const status = filters.status ? `&status=${filters.status}` : ''
    return this.client.request<PageResult<ImportJobSummary>>(
      `/workspaces/${workspaceId}/import-jobs?page=${page}&size=${size}${batch}${status}`,
    )
  }

  /** 查询导入任务详情与逐行预览/结果。 */
  getImportJob(workspaceId: string, importJobId: string) {
    return this.client.request<ImportJobDetail>(`/workspaces/${workspaceId}/import-jobs/${importJobId}`)
  }

  /** 确认导入任务：未提交逐行选择时按预览建议执行，同一选择重复确认保持幂等。 */
  confirmImportJob(workspaceId: string, importJobId: string, payload?: { decisions?: ImportRowDecisionPayload[] }) {
    return this.client.request<ImportJobDetail>(`/workspaces/${workspaceId}/import-jobs/${importJobId}/confirm`, {
      method: 'POST',
      ...(payload ? { body: JSON.stringify(payload) } : {}),
    })
  }
}
