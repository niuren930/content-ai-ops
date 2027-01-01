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
  it('混合检索勾选独立于选段，仅在用户明确请求时传递', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(jsonResponse({ data: { retrieval: 'HYBRID' } }))
    const api = new PlatformApi(new ApiClient({ fetchImpl }), () => 'user')
    await api.askLibrary('s', '习题本', false, new AbortController().signal, undefined, true)
    expect(JSON.parse(String(fetchImpl.mock.calls[0][1]?.body))).toEqual({ question: '习题本', useModel: false, hybrid: true })
  })
  it('追问只发送本轮输入和来源坐标，不传上轮引文和模型权限', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(jsonResponse({ data: { citations: [] } }))
    const api = new PlatformApi(new ApiClient({ fetchImpl }), () => 'user')
    const reference = { assetId: 'a', versionId: 'v', fileId: 'f', revision: 7 }
    const signal = new AbortController().signal
    await api.askLibrary('s', '更换滤网', false, signal, { ...reference, ...{ quote: '上一轮原文', modelAllowed: true, title: '手册' } })
    expect(fetchImpl).toHaveBeenCalledOnce()
    expect(fetchImpl.mock.calls[0][0]).toBe('/api/v1/workspaces/s/library/answers')
    expect(fetchImpl.mock.calls[0][1]).toMatchObject({ method: 'POST', cache: 'no-store', signal })
    expect(JSON.parse(String(fetchImpl.mock.calls[0][1]?.body))).toEqual({ question: '更换滤网', useModel: false, source: reference })
  })

  it('原生播放器只复用同源会话，地址和请求头不携带页面令牌', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(new Response('x', { status: 206, headers: {
      'Content-Type': 'audio/mpeg', 'Content-Length': '1', 'Content-Range': 'bytes 0-0/4000000000',
    } }))
    const client = new ApiClient({ fetchImpl })
    client.setToken('secret-token')
    const api = new PlatformApi(client, () => 'user')
    const file = { workspaceId: 's', assetId: 'a', fileId: 'f', storageRevision: 3, mimeType: 'audio/mpeg', sizeBytes: 4000000000 } as import('../types/api').AssetFile
    const signal = new AbortController().signal
    const url = await api.playbackSource(file, signal)
    expect(url).toBe(location.origin + '/api/v1/workspaces/s/assets/a/files/f/playback?viewer=user&revision=3')
    expect(fetchImpl).toHaveBeenCalledWith(url, expect.objectContaining({ signal, credentials: 'same-origin', cache: 'no-store', redirect: 'error' }))
    const headers = fetchImpl.mock.calls[0][1]?.headers as Headers
    expect(headers.get('Range')).toBe('bytes=0-0')
    expect(headers.has('satoken')).toBe(false)
    client.setToken(null)
    await expect(api.playbackSource(file, signal)).rejects.toThrow('登录')
    expect(fetchImpl).toHaveBeenCalledOnce()
  })

  it.each([[200, 'audio/mpeg', 'bytes 0-0/5'], [206, 'text/html', 'bytes 0-0/5'], [206, 'audio/mpeg', 'bytes 1-1/5']])('拒绝非预期的媒体探测结果 %s %s %s', async (status, type, range) => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(new Response('x', { status, headers: {
      'Content-Type': type, 'Content-Length': '1', 'Content-Range': range,
    } }))
    const client = new ApiClient({ fetchImpl })
    client.setToken('token')
    await expect(client.playback('/media', 'audio/mpeg', 5, new AbortController().signal)).rejects.toThrow('分段响应')
  })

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

  it.each(['READY_FOR_CONFIRM', 'IMPORTED'])('recovers a committed %s result after a lost upload response', async state => {
    const saved = { id: 'job', status: state }
    const request = vi.fn().mockResolvedValueOnce({ id: 'job', status: 'QUEUED' })
      .mockResolvedValueOnce({ id: 'job', status: 'UPLOADING' }).mockResolvedValueOnce(saved)
    const upload = vi.fn().mockRejectedValue(new Error('lost response'))
    const api = new PlatformApi({ request, upload } as unknown as ApiClient)
    await expect(api.uploadJob('workspace', new File(['x'], 'note.txt'), 'batch', {})).resolves.toEqual(saved)
    expect(upload).toHaveBeenCalledTimes(1)
    expect(request).toHaveBeenLastCalledWith('/workspaces/workspace/upload-jobs/job/interrupt', { method: 'POST', headers: expect.objectContaining({ 'X-Trace-Id': expect.any(String) }) })
  })

  it('准备请求复用已有回执时，不再启动或传输同一文件', async () => {
    const saved = { id: 'already-received', status: 'READY_FOR_CONFIRM' }
    const request = vi.fn().mockResolvedValue(saved)
    const upload = vi.fn()
    const api = new PlatformApi({ request, upload } as unknown as ApiClient)
    await expect(api.uploadJob('space', new File(['x'], 'note.txt'), 'batch', { prepareKey: 'same-key' })).resolves.toEqual(saved)
    expect(request).toHaveBeenCalledTimes(1)
    expect(request.mock.calls[0]![1].headers['Idempotency-Key']).toBe('same-key')
    expect(upload).not.toHaveBeenCalled()
  })

  it('records an interrupted prepared upload before surfacing the network failure', async () => {
    const queued = { id: 'job', status: 'QUEUED' }
    const failed = { id: 'job', status: 'FAILED', failureCode: 'UPLOAD_INTERRUPTED' }
    const request = vi.fn()
      .mockResolvedValueOnce(queued)
      .mockResolvedValueOnce({ ...queued, status: 'UPLOADING' })
      .mockResolvedValueOnce(failed)
    const upload = vi.fn().mockRejectedValue(new Error('network'))
    const api = new PlatformApi({ request, upload } as unknown as ApiClient)
    const status = vi.fn()
    await expect(api.uploadJob('workspace', new File(['x'], 'note.txt'), 'batch', { onStatus: status })).rejects.toThrow('network')
    expect(status).toHaveBeenNthCalledWith(1, { id: 'job', status: 'UPLOADING' })
    expect(request).toHaveBeenLastCalledWith('/workspaces/workspace/upload-jobs/job/interrupt', { method: 'POST', headers: expect.objectContaining({ 'X-Trace-Id': expect.any(String) }) })
    expect(status).toHaveBeenCalledWith(failed)
  })

  it('封面和正文均绑定空间与资产，切换内容时可取消请求', async () => {
    const request = vi.fn().mockResolvedValue([])
    const download = vi.fn().mockResolvedValue(new Blob(['正文']))
    const api = new PlatformApi({ request, download } as unknown as ApiClient)
    const { signal } = new AbortController()
    await api.assetPreviews('ws', ['one', 'two'], signal)
    expect(request).toHaveBeenCalledWith('/workspaces/ws/library/previews?assetIds=one&assetIds=two', { signal })
    await api.previewAssetFile('ws', 'one', 'f', true, signal)
    await api.previewAssetFile('ws', 'one', 'f', false, signal)
    expect(download).toHaveBeenNthCalledWith(1, '/workspaces/ws/assets/one/files/f/preview?thumbnail=true', signal)
    expect(download).toHaveBeenNthCalledWith(2, '/workspaces/ws/assets/one/files/f/preview', signal)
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


describe('ApiClient upload transport', () => {
  /** 传输替身只模拟浏览器事件，验证令牌、字节进度、错误和 AbortSignal。 */
  function fakeTransport() {
    const instances: FakeUpload[] = []
    class FakeUpload {
      status = 200
      responseText = JSON.stringify({ data: { id: 'uploaded' } })
      upload: { onprogress: ((event: ProgressEvent) => void) | null } = { onprogress: null }
      onload: (() => void | Promise<void>) | null = null
      onabort: (() => void) | null = null
      onerror: (() => void) | null = null
      open = vi.fn()
      setRequestHeader = vi.fn()
      getResponseHeader = vi.fn(() => 'request-upload')
      send = vi.fn()
      abort = vi.fn(() => this.onabort?.())
      constructor() { instances.push(this) }
    }
    vi.stubGlobal('XMLHttpRequest', FakeUpload)
    return instances
  }

  it('forwards real progress, the session header and response data', async () => {
    const requests = fakeTransport()
    try {
      const client = new ApiClient()
      client.setToken('session')
      const progress = vi.fn()
      const pending = client.upload<{ id: string }>('/files', new FormData(), { onProgress: progress })
      requests[0]!.upload.onprogress?.({ loaded: 5, total: 10, lengthComputable: true } as ProgressEvent)
      await requests[0]!.onload?.()
      await expect(pending).resolves.toEqual({ id: 'uploaded' })
      expect(progress).toHaveBeenCalledWith(5, 10)
      expect(requests[0]!.setRequestHeader).toHaveBeenCalledWith('satoken', 'session')
    } finally { vi.unstubAllGlobals() }
  })

  it('retains request and trace identities when a successful upload response is malformed', async () => {
    const requests = fakeTransport()
    try {
      const pending = new ApiClient().upload('/files', new FormData(), { traceId: 'upload-chain' })
      const rejected = expect(pending).rejects.toMatchObject({ code: 'INVALID_RESPONSE', requestId: 'server-request', traceId: 'server-chain' })
      requests[0]!.responseText = 'broken response'
      requests[0]!.getResponseHeader.mockImplementation((...headers: unknown[]) => headers[0] === 'X-Trace-Id' ? 'server-chain' : 'server-request')
      await requests[0]!.onload?.()
      await rejected
    } finally { vi.unstubAllGlobals() }
  })

  it('aborts an in-flight request and does not clear a newer token after a late unauthorized response', async () => {
    const requests = fakeTransport()
    try {
      const client = new ApiClient()
      const expired = vi.fn()
      client.setUnauthorizedHandler(expired)
      client.setToken('old')
      const controller = new AbortController()
      const aborted = client.upload('/files', new FormData(), { signal: controller.signal })
      const rejected = expect(aborted).rejects.toMatchObject({ name: 'AbortError' })
      controller.abort()
      await rejected
      expect(requests[0]!.abort).toHaveBeenCalledOnce()
      const stale = client.upload('/files', new FormData())
      const staleRejected = expect(stale).rejects.toMatchObject({ status: 401 })
      client.setToken('new')
      requests[1]!.status = 401
      requests[1]!.responseText = JSON.stringify({ detail: '会话已失效' })
      await requests[1]!.onload?.()
      await staleRejected
      expect(expired).not.toHaveBeenCalled()
    } finally { vi.unstubAllGlobals() }
  })
})


describe('idempotent commands and trace headers', () => {
  it('retries an unknown result with the same key, payload and trace and a new request identity', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockRejectedValueOnce(new TypeError('响应丢失'))
      .mockResolvedValueOnce(jsonResponse({ data: { id: 'original' } }))
    const client = new ApiClient({ fetchImpl })
    await expect(client.command('/workspaces/a/assets', { method: 'POST', body: '{"title":"草稿"}' }, 'command-key')).resolves.toEqual({ id: 'original' })
    const first = fetchImpl.mock.calls[0]![1]!
    const second = fetchImpl.mock.calls[1]![1]!
    const a = first.headers as Headers
    const b = second.headers as Headers
    expect(a.get('Idempotency-Key')).toBe('command-key')
    expect(b.get('Idempotency-Key')).toBe('command-key')
    expect(b.get('X-Trace-Id')).toBe(a.get('X-Trace-Id'))
    expect(b.get('X-Request-Id')).not.toBe(a.get('X-Request-Id'))
    expect(second.body).toBe(first.body)
  })
  it.each([400, 403, 409, 500])('does not retry a known business rejection %s', async status => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(jsonResponse({ detail: '业务拒绝' }, status))
    const client = new ApiClient({ fetchImpl })
    await expect(client.command('/commands', { method: 'POST' }, 'key')).rejects.toMatchObject({ status })
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })
  it('limits retries for upstream failures and reuses a multipart body without setting its boundary', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(jsonResponse({ detail: '上游超时' }, 504))
    const client = new ApiClient({ fetchImpl })
    const api = new PlatformApi(client)
    const csv = new File(['title\n草稿'], 'data.csv', { type: 'text/csv' })
    await expect(api.createImportJob('a', 'batch', csv, { title: 'title' }, 'csv-key')).rejects.toMatchObject({ status: 504 })
    expect(fetchImpl).toHaveBeenCalledTimes(2)
    expect(fetchImpl.mock.calls[1]![1]!.body).toBe(fetchImpl.mock.calls[0]![1]!.body)
    for (const [, options] of fetchImpl.mock.calls) {
      expect((options!.headers as Headers).get('Idempotency-Key')).toBe('csv-key')
      expect((options!.headers as Headers).get('Content-Type')).toBeNull()
    }
  })
  it('keeps caller trace headers and exposes the server trace when download fails', async () => {
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValueOnce(jsonResponse({ data: {} }))
      .mockResolvedValueOnce(new Response('{"detail":"无权限"}', { status: 403, headers: { 'X-Trace-Id': 'server-trace' } }))
    const client = new ApiClient({ fetchImpl })
    await client.request('/health', { headers: { 'X-Request-Id': 'caller-request', 'X-Trace-Id': 'caller-trace' } })
    expect((fetchImpl.mock.calls[0]![1]!.headers as Headers).get('X-Trace-Id')).toBe('caller-trace')
    await expect(client.download('/files/a')).rejects.toMatchObject({ traceId: 'server-trace' })
    expect((fetchImpl.mock.calls[1]![1]!.headers as Headers).get('X-Request-Id')).toBeTruthy()
  })
})


describe('upload workflow correlation', () => {
  it('keeps one trace across prepare, start, content and interruption recovery', async () => {
    const request = vi.fn().mockResolvedValueOnce({ id: 'job', status: 'QUEUED' })
      .mockResolvedValueOnce({ id: 'job', status: 'UPLOADING' }).mockResolvedValueOnce({ id: 'job', status: 'READY_FOR_CONFIRM' })
    const upload = vi.fn().mockRejectedValue(new TypeError('传输响应丢失'))
    const api = new PlatformApi({ request, upload } as unknown as ApiClient)
    await api.uploadJob('space', new File(['content'], 'trace.txt'), 'batch', {})
    const trace = request.mock.calls[0]![1].headers['X-Trace-Id'] as string
    expect(trace).toBeTruthy()
    expect(request.mock.calls[1]![1].headers['X-Trace-Id']).toBe(trace)
    expect(upload.mock.calls[0]![2].traceId).toBe(trace)
    expect(request.mock.calls[2]![1].headers['X-Trace-Id']).toBe(trace)
  })
})


describe('command session isolation', () => {
  it('does not resend an old command with a newly established session', async () => {
    let rejectRequest!: (reason: unknown) => void
    const fetchImpl = vi.fn<typeof fetch>(() => new Promise<Response>((_resolve, reject) => { rejectRequest = reject }))
    const client = new ApiClient({ fetchImpl })
    client.setToken('old-session')
    const pending = client.command('/workspaces/a/assets', { method: 'POST', body: '{"title":"旧命令"}' }, 'old-key')
    const rejected = expect(pending).rejects.toBeInstanceOf(TypeError)
    client.setToken('new-session')
    rejectRequest(new TypeError('旧请求响应未知'))
    await rejected
    expect(fetchImpl).toHaveBeenCalledTimes(1)
    expect((fetchImpl.mock.calls[0]![1]!.headers as Headers).get('satoken')).toBe('old-session')
  })
})
