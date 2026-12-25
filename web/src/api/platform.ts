import type {
  Asset,
  AuditEvent,
  LoginResponse,
  Member,
  PageResult,
  User,
  Workspace,
} from '../types/api'
import type { ApiClient } from './client'

export interface RegisterPayload {
  username: string
  password: string
  displayName: string
}

export interface LoginPayload {
  username: string
  password: string
}

export class PlatformApi {
  constructor(private readonly client: ApiClient) {}

  register(payload: RegisterPayload) {
    return this.client.request<User>('/auth/register', {
      method: 'POST',
      body: JSON.stringify(payload),
    })
  }

  login(payload: LoginPayload) {
    return this.client.request<LoginResponse>('/auth/login', {
      method: 'POST',
      body: JSON.stringify(payload),
    })
  }

  logout() {
    return this.client.request<null>('/auth/logout', { method: 'POST' })
  }

  me() {
    return this.client.request<User>('/auth/me')
  }

  listWorkspaces(page = 0, size = 20) {
    return this.client.request<PageResult<Workspace>>(`/workspaces?page=${page}&size=${size}`)
  }

  createWorkspace(name: string, timezone: string) {
    return this.client.request<Workspace>('/workspaces', {
      method: 'POST',
      body: JSON.stringify({ name, timezone }),
    })
  }

  listAssets(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<Asset>>(
      `/workspaces/${workspaceId}/assets?page=${page}&size=${size}`,
    )
  }

  createAsset(workspaceId: string, title: string) {
    return this.client.request<Asset>(`/workspaces/${workspaceId}/assets`, {
      method: 'POST',
      body: JSON.stringify({ title }),
    })
  }

  listMembers(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<Member>>(
      `/workspaces/${workspaceId}/members?page=${page}&size=${size}`,
    )
  }

  listAudit(workspaceId: string, page = 0, size = 50) {
    return this.client.request<PageResult<AuditEvent>>(
      `/workspaces/${workspaceId}/audit?page=${page}&size=${size}`,
    )
  }
}
