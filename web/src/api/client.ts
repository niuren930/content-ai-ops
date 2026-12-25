import type { ApiResponse, ProblemDetails } from '../types/api'

interface ApiClientOptions {
  baseUrl?: string
  fetchImpl?: typeof fetch
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly requestId: string

  constructor(message: string, status: number, code: string, requestId: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.requestId = requestId
  }
}

export class ApiClient {
  private readonly baseUrl: string
  private readonly fetchImpl: typeof fetch
  private token: string | null = null
  private unauthorizedHandler: (() => void) | null = null

  constructor(options: ApiClientOptions = {}) {
    this.baseUrl = options.baseUrl ?? '/api/v1'
    this.fetchImpl = options.fetchImpl ?? globalThis.fetch.bind(globalThis)
  }

  setToken(token: string | null) {
    this.token = token
  }

  setUnauthorizedHandler(handler: (() => void) | null) {
    this.unauthorizedHandler = handler
  }

  async request<T>(path: string, options: RequestInit = {}): Promise<T> {
    const headers = new Headers(options.headers)
    if (this.token) {
      headers.set('satoken', this.token)
    }
    if (options.body && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json')
    }

    const response = await this.fetchImpl(`${this.baseUrl}${path}`, {
      ...options,
      headers,
    })

    if (response.status === 401) {
      this.unauthorizedHandler?.()
    }
    if (!response.ok) {
      throw await this.toError(response)
    }
    if (response.status === 204) {
      return null as T
    }

    const envelope = (await response.json()) as ApiResponse<T>
    return envelope.data
  }

  private async toError(response: Response): Promise<ApiError> {
    let body: Partial<ProblemDetails> = {}
    try {
      body = (await response.json()) as Partial<ProblemDetails>
    } catch {
      body = {}
    }
    const message = body.detail || body.title || `请求失败（${response.status}）`
    return new ApiError(
      message,
      response.status,
      body.code || 'REQUEST_FAILED',
      body.requestId || response.headers.get('X-Request-Id') || 'unknown',
    )
  }
}
