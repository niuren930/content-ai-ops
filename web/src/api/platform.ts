import type {
  Asset,
  AssetFile,
  AuditEvent,
  LoginResponse,
  Member,
  PageResult,
  User,
  Workspace,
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

  /** 分页查询指定工作空间内的审计事件。 */
  listAudit(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<AuditEvent>>(
      `/workspaces/${workspaceId}/audit?page=${page}&size=${size}`,
    )
  }
}
