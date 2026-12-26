import type { ApiResponse, ProblemDetails } from '../types/api'
import { ERROR_MESSAGES } from '../constants/messages'

/** API 客户端可注入的地址与 fetch 实现。 */
interface ApiClientOptions {
  /** API 根路径，默认使用同源 `/api/v1`。 */
  baseUrl?: string
  /** 测试或特殊运行环境使用的 fetch 实现。 */
  fetchImpl?: typeof fetch
}

/** 将后端 Problem Details 转换为统一的前端异常对象。 */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly requestId: string

  /** 使用状态码、稳定错误码和请求 ID 创建 API 异常。 */
  constructor(message: string, status: number, code: string, requestId: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.requestId = requestId
  }
}

  /** 负责附加认证令牌、解包响应并统一转换错误。 */
export class ApiClient {
  private readonly baseUrl: string
  private readonly fetchImpl: typeof fetch
  private token: string | null = null
  private unauthorizedHandler: (() => void) | null = null

  constructor(options: ApiClientOptions = {}) {
    this.baseUrl = options.baseUrl ?? '/api/v1'
    this.fetchImpl = options.fetchImpl ?? globalThis.fetch.bind(globalThis)
  }

  /** 设置或清除当前会话令牌。 */
  setToken(token: string | null) {
    this.token = token
  }

  /** 设置收到 401 时执行的会话失效处理函数。 */
  setUnauthorizedHandler(handler: (() => void) | null) {
    this.unauthorizedHandler = handler
  }

  /** 发送 HTTP 请求并返回响应外层结构中的业务数据。 */
  async request<T>(path: string, options: RequestInit = {}): Promise<T> {
    const requestToken = this.token
    const headers = new Headers(options.headers)
    // 认证信息通过 Sa-Token 约定的请求头传递。
    if (this.token) {
      headers.set('satoken', this.token)
    }
    // multipart 请求必须由浏览器生成 boundary，其余请求体按 JSON 发送。
    const isFormData = typeof FormData !== 'undefined' && options.body instanceof FormData
    if (options.body && !isFormData && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json')
    }

    const response = await this.fetchImpl(`${this.baseUrl}${path}`, {
      ...options,
      headers,
    })

    // 认证失效时先通知上层清理本地会话，再由调用方接收统一的 401 异常。
    if (response.status === 401 && this.token === requestToken) {
      this.unauthorizedHandler?.()
    }
    if (!response.ok) {
      throw await this.toError(response)
    }
    // 204 没有响应体，直接返回空结果。
    if (response.status === 204) {
      return null as T
    }

    const envelope = (await response.json()) as ApiResponse<T>
    return envelope.data
  }

  /** 下载二进制响应并复用统一的认证、错误与会话失效处理。 */
  async download(path: string): Promise<Blob> {
    const requestToken = this.token
    const headers = new Headers()
    if (this.token) {
      headers.set('satoken', this.token)
    }
    const response = await this.fetchImpl(`${this.baseUrl}${path}`, { headers })
    if (response.status === 401 && this.token === requestToken) {
      this.unauthorizedHandler?.()
    }
    if (!response.ok) {
      throw await this.toError(response)
    }
    return response.blob()
  }

    /** 解析 Problem Details；响应不是 JSON 时回退为通用错误信息。 */
  private async toError(response: Response): Promise<ApiError> {
    let body: Partial<ProblemDetails> = {}
    try {
      body = (await response.json()) as Partial<ProblemDetails>
    } catch {
      body = {}
    }
    const message = body.detail || body.title || ERROR_MESSAGES.requestFailed(response.status)
    return new ApiError(
      message,
      response.status,
      body.code || 'REQUEST_FAILED',
      body.requestId || response.headers.get('X-Request-Id') || 'unknown',
    )
  }
}
