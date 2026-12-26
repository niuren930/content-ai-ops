import type {
  Asset,
  AssetFile,
  AuditEvent,
  LoginResponse,
  Member,
  MemberUpdate,
  WorkspaceRole,
  AssetVersion,
  VersionContent,
  VersionDecision,
  ReviewerOption,
  PageResult,
  User,
  Workspace,
  Plan,
  RequirementSnapshot,
  RequirementStatus,
  CoverageView,
  CoverageRun,
  Gap,
  WorkOrder,
  WorkOrderStatus,
  WorkOrderDetail,
  WorkOrderCandidate,
  WorkOrderPath,
  DeliverableVersion,
  DeliverableReview,
  ReviewCheck,
  SourceLicense,
} from '../types/api'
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
  lockVersion: number
  title: string
  fileIds: string[]
  sourceLicense: SourceLicense
  evidence: Record<string, string>
  notes: string
}

/** 封装平台全部业务接口，统一维护路径与请求体结构。 */
export class PlatformApi {
  /** 注入底层 HTTP 客户端。 */
  constructor(private readonly client: ApiClient) {}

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

  /** 分页查询当前用户可访问的工作空间。 */
  listWorkspaces(page = 0, size = 20) {
    return this.client.request<PageResult<Workspace>>(`/workspaces?page=${page}&size=${size}`)
  }

  /** 创建新的工作空间。 */
  createWorkspace(name: string, timezone: string) {
    return this.client.request<Workspace>('/workspaces', {
      method: 'POST',
      body: JSON.stringify({ name, timezone }),
    })
  }

  /** 分页查询指定工作空间内的资产。 */
  listAssets(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<Asset>>(
      `/workspaces/${workspaceId}/assets?page=${page}&size=${size}`,
    )
  }

  /** 在指定工作空间内创建草稿资产。 */
  createAsset(workspaceId: string, title: string) {
    return this.client.request<Asset>(`/workspaces/${workspaceId}/assets`, {
      method: 'POST',
      body: JSON.stringify({ title }),
    })
  }

  getAsset(workspaceId: string, assetId: string) {
    return this.client.request<Asset>(`/workspaces/${workspaceId}/assets/${assetId}`)
  }

  listVersions(workspaceId: string, assetId: string, page = 0) {
    return this.client.request<PageResult<AssetVersion>>(`/workspaces/${workspaceId}/assets/${assetId}/versions?page=${page}&size=50`)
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

  versionDecisions(workspaceId: string, assetId: string, versionId: string, page = 0) {
    return this.client.request<PageResult<VersionDecision>>(`/workspaces/${workspaceId}/assets/${assetId}/versions/${versionId}/decisions?page=${page}&size=50`)
  }

  listReviewers(workspaceId: string, assetId: string, page = 0) {
    return this.client.request<PageResult<ReviewerOption>>(`/workspaces/${workspaceId}/assets/${assetId}/versions/reviewers?page=${page}&size=100`)
  }

  downloadVersionFile(workspaceId: string, assetId: string, versionId: string, fileId: string) {
    return this.client.download(`/workspaces/${workspaceId}/assets/${assetId}/versions/${versionId}/files/${fileId}/content`)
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

  /** 分页查询指定工作空间内的审计事件。 */
  listAudit(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<AuditEvent>>(
      `/workspaces/${workspaceId}/audit?page=${page}&size=${size}`,
    )
  }

  listPlans(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<Plan>>(`/workspaces/${workspaceId}/plans?page=${page}&size=${size}`)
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
    return this.client.request<CoverageView>(`/workspaces/${workspaceId}/plans/${planId}/coverage`)
  }

  recalculateCoverage(workspaceId: string, planId: string, requestKey: string) {
    return this.client.request<CoverageView>(`/workspaces/${workspaceId}/plans/${planId}/coverage/recalculate`, {
      method: 'POST', headers: { 'Idempotency-Key': requestKey },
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

  listWorkOrders(workspaceId: string, status: WorkOrderStatus | '' = '', page = 0, size = 50) {
    const filter = status ? `&status=${status}` : ''
    return this.client.request<PageResult<WorkOrder>>(
      `/workspaces/${workspaceId}/work-orders?page=${page}&size=${size}${filter}`,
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
}
