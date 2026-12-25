import { describe, expect, it, vi } from 'vitest'
import { ApiClient, ApiError } from './client'
import { PlatformApi } from './platform'

/** 构造带 JSON Content-Type 的模拟响应，供客户端单元测试使用。 */
function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('ApiClient', () => {
  it('attaches the session token and unwraps the response envelope', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(
      jsonResponse({
        code: 'OK',
        message: 'success',
        data: { id: 'workspace-1' },
        requestId: 'request-1',
      }) as unknown as Response,
    )
    const client = new ApiClient({ fetchImpl })
    client.setToken('token-1')

    await expect(client.request<{ id: string }>('/workspaces')).resolves.toEqual({
      id: 'workspace-1',
    })

    const options = fetchImpl.mock.calls[0]?.[1]
    expect((options?.headers as Headers).get('satoken')).toBe('token-1')
  })

  it('surfaces structured problem details as ApiError', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(
      jsonResponse(
        {
          code: 'FORBIDDEN',
          title: 'FORBIDDEN',
          detail: '当前角色无权执行此操作',
          status: 403,
          requestId: 'request-2',
        },
        403,
      ) as unknown as Response,
    )
    const client = new ApiClient({ fetchImpl })

    await expect(client.request('/workspaces/1/assets')).rejects.toEqual(
      expect.objectContaining<Partial<ApiError>>({
        name: 'ApiError',
        status: 403,
        code: 'FORBIDDEN',
        requestId: 'request-2',
      }),
    )
  })

  it('notifies session expiry on 401 responses', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(
      jsonResponse({ code: 'AUTH_REQUIRED', detail: '请先登录' }, 401) as unknown as Response,
    )
    const unauthorizedHandler = vi.fn()
    const client = new ApiClient({ fetchImpl })
    client.setUnauthorizedHandler(unauthorizedHandler)

    await expect(client.request('/auth/me')).rejects.toBeInstanceOf(ApiError)
    expect(unauthorizedHandler).toHaveBeenCalledOnce()
  })
})

describe('PlatformApi', () => {
  it('uses workspace-scoped asset routes and pagination parameters', async () => {
    const client = {
      request: vi.fn().mockResolvedValue({ items: [], page: 2, size: 20, hasMore: false }),
    } as unknown as ApiClient
    const api = new PlatformApi(client)

    await api.listAssets('workspace-1', 2, 20)

    expect(client.request).toHaveBeenCalledWith('/workspaces/workspace-1/assets?page=2&size=20')
  })
})
