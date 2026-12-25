export type AuthMode = 'login' | 'register'
export type PageKey = 'overview' | 'assets' | 'members' | 'audit'

export interface ApiResponse<T> {
  code: string
  message: string
  data: T
  requestId: string
}

export interface PageResult<T> {
  items: T[]
  page: number
  size: number
  hasMore: boolean
}

export interface ProblemDetails {
  type: string
  title: string
  status: number
  detail: string
  instance: string
  requestId: string
  code: string
}

export interface User {
  id: string
  username: string
  displayName: string
  status: 'ACTIVE' | 'DISABLED'
}

export interface Workspace {
  id: string
  name: string
  timezone: string
  createdAt: string
}

export interface Asset {
  id: string
  workspaceId: string
  title: string
  status: 'DRAFT' | 'PUBLISHED' | 'WITHDRAWN'
  createdAt: string
}

export interface Member {
  workspaceId: string
  userId: string
  username: string
  displayName: string
  roleCode: 'OWNER' | 'ADMIN' | 'OPERATOR' | 'PRODUCER' | 'REVIEWER' | 'VIEWER'
  status: 'ACTIVE' | 'DISABLED'
}

export interface AuditEvent {
  id: string
  workspaceId: string | null
  actorUserId: string | null
  subject: string | null
  action: string
  objectType: string | null
  objectId: string | null
  outcome: 'SUCCESS' | 'DENIED'
  requestId: string | null
  traceId: string | null
  createdAt: string
}

export interface LoginResponse {
  token: string
  user: User
}

export interface AuthCredentials {
  mode: AuthMode
  username: string
  password: string
  displayName: string
}
