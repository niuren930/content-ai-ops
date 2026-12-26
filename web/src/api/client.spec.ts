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
  it('does not let a delayed 401 from an old token clear a new session', async () => {
    let resolve!: (value: Response) => void
    const fetchImpl = vi.fn<typeof fetch>(() => new Promise<Response>((done) => { resolve = done }))
    const client = new ApiClient({ fetchImpl })
    const expired = vi.fn()
    client.setUnauthorizedHandler(expired)
    client.setToken('old-token')
    const pending = client.request('/auth/me')
    client.setToken('new-token')
    resolve(jsonResponse({ detail: 'Expired' }, 401))
    await expect(pending).rejects.toMatchObject({ status: 401 })
    expect(expired).not.toHaveBeenCalled()
  })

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

  it('lets the browser set the multipart boundary for FormData requests', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(
      jsonResponse({
        code: 'OK',
        message: 'success',
        data: { fileId: 'file-1' },
        requestId: 'request-3',
      }) as unknown as Response,
    )
    const client = new ApiClient({ fetchImpl })
    client.setToken('token-1')
    const form = new FormData()
    form.append('file', new Blob(['hello'], { type: 'text/plain' }), 'lesson.txt')

    await client.request('/workspaces/1/assets/1/files', { method: 'POST', body: form })

    const options = fetchImpl.mock.calls[0]?.[1]
    expect((options?.headers as Headers).get('Content-Type')).toBeNull()
    expect(options?.body).toBe(form)
  })

  it('downloads binary content with the session token and structured errors', async () => {
    const fetchImpl = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(new Response('hello', { status: 200 }))
      .mockResolvedValueOnce(
        jsonResponse({ code: 'NOT_FOUND', detail: '文件不存在', status: 404 }, 404) as unknown as Response,
      )
    const client = new ApiClient({ fetchImpl })
    client.setToken('token-1')

    const blob = await client.download('/workspaces/1/files/1/content')

    expect(await blob.text()).toBe('hello')
    expect((fetchImpl.mock.calls[0]?.[1]?.headers as Headers).get('satoken')).toBe('token-1')
    await expect(client.download('/workspaces/1/files/2/content')).rejects.toMatchObject({
      status: 404,
      code: 'NOT_FOUND',
    })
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

  it('uses multipart upload and binary download routes for asset files', async () => {
    const request = vi.fn().mockResolvedValue({ fileId: 'file-1' })
    const download = vi.fn().mockResolvedValue(new Blob(['hello']))
    const client = { request, download } as unknown as ApiClient
    const api = new PlatformApi(client)
    const file = new File(['hello'], 'lesson.txt', { type: 'text/plain' })

    await api.uploadAssetFile('workspace-1', 'asset-1', file)
    await api.downloadAssetFile('workspace-1', 'file-1')

    expect(request).toHaveBeenCalledWith(
      '/workspaces/workspace-1/assets/asset-1/files',
      expect.objectContaining({
        method: 'POST',
        body: expect.any(FormData),
      }),
    )
    expect(download).toHaveBeenCalledWith('/workspaces/workspace-1/files/file-1/content')
  })
})
