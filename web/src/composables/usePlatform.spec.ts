import { effectScope } from 'vue'
import { createMemoryHistory } from 'vue-router'
import { createWorkspaceRouter } from '../router'
import { useWorkspaceNavigation } from './useWorkspaceNavigation'
import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiClient } from '../api/client'
import type { Asset, Member, PageResult, WorkspacePermission } from '../types/api'
import { usePlatform } from './usePlatform'

function response(data: unknown, status = 200) {
  return new Response(JSON.stringify(status === 200 ? { data } : { detail: '加载失败' }), {
    status, headers: { 'Content-Type': 'application/json' },
  })
}

function page<T>(items: T[]): PageResult<T> {
  return { items, page: 0, size: 50, hasMore: false }
}

function asset(workspaceId: string, title = workspaceId): Asset {
  return { id: `asset-${workspaceId}`, workspaceId, title, status: 'DRAFT', createdAt: '2026-01-01T00:00:00Z' }
}

function membership(workspaceId: string, permissions: WorkspacePermission[] = ['ASSET_READ', 'FILE_READ']): Member {
  return { workspaceId, userId: 'user', username: 'reader', displayName: 'Reader', roleCode: 'VIEWER',
    roles: ['VIEWER'], permissions, audienceGroups: [], status: 'ACTIVE', lockVersion: 0 }
}

function deferred() {
  let resolve!: (value: Response) => void
  let reject!: (error: Error) => void
  const promise = new Promise<Response>((done, fail) => { resolve = done; reject = fail })
  return { promise, resolve, reject }
}

function setup(overrides: Record<string, () => Response | Promise<Response>> = {}) {
  localStorage.setItem('content-ai-ops.token', 'token')
  localStorage.setItem('content-ai-ops.workspace', 'a')
  const fetchImpl = vi.fn<typeof fetch>(async (input) => {
    const path = String(input).replace('/api/v1', '')
    if (overrides[path]) return overrides[path]()
    if (path === '/auth/me') return response({ id: 'user', username: 'reader', displayName: 'Reader', status: 'ACTIVE' })
    if (path === '/auth/logout') return response(null)
    if (path === '/workspaces?page=0&size=100') return response(page(['a', 'b'].map((id) => ({ id, name: id, timezone: 'UTC' }))))
    const workspaceId = path.includes('/workspaces/a/') ? 'a' : 'b'
    if (path.endsWith('/members/me')) return response(membership(workspaceId))
    if (path.endsWith('/assets?page=0&size=50')) return response(page([asset(workspaceId)]))
    if (path.endsWith('/files?page=0&size=50')) return response(page([]))
    throw new Error(`Unexpected request: ${path}`)
  })
  return { platform: usePlatform(new ApiClient({ fetchImpl })), fetchImpl }
}

beforeEach(() => { localStorage.clear() })

describe('workspace context', () => {
  it('创建空间按用户选择提交时区，加载首页不预读附件', async () => {
    const { platform, fetchImpl } = setup({ '/workspaces': () => response({ id: 'a' }) })
    await platform.restoreSession()
    await platform.createWorkspace('课程', { mode: 'TEAM', joinAsProducer: false, timezone: 'Europe/Paris' })
    const create = fetchImpl.mock.calls.find(([url]) => String(url) === '/api/v1/workspaces')
    expect(JSON.parse(String(create?.[1]?.body))).toEqual({ name: '课程', mode: 'TEAM', joinAsProducer: false, timezone: 'Europe/Paris' })
    expect(fetchImpl.mock.calls.some(([url]) => String(url).includes('/files?'))).toBe(false)
  })

  it('详情附件失败可局部重试，保留成员权限、资产详情和设置入口', async () => {
    let attempts = 0
    const { platform } = setup({
      '/workspaces/a/members/me': () => response(membership('a', ['ASSET_READ', 'FILE_READ', 'WORKSPACE_MANAGE_MEMBERS'])),
      '/workspaces/a/assets/asset-a': () => response(asset('a')),
      '/workspaces/a/assets/asset-a/files?page=0&size=50': () => ++attempts === 1 ? response(null, 503) : response(page([])),
    })
    await platform.restoreSession()
    expect(attempts).toBe(0)
    await platform.openDetail('asset-a')
    expect(platform.assetFilesError.value).toBeTruthy()
    expect(platform.detailError.value).toBe('')
    expect(platform.detailAsset.value).toEqual(asset('a'))
    expect(platform.workspaceLoadFailed.value).toBe(false)
    expect(platform.errorMessage.value).toBe('')
    await platform.refreshAssetFiles()
    expect(attempts).toBe(2)
    expect(platform.assetFilesError.value).toBe('')
    platform.setPage('settings')
    expect(platform.page.value).toBe('settings')
  })

  it('空间模式保存后切换空间，旧权限回执不会覆盖新空间', async () => {
    const pending = deferred()
    let calls = 0
    const { platform } = setup({
      '/workspaces/a/members/me': () => ++calls === 1 ? response(membership('a', ['WORKSPACE_MANAGE_MEMBERS'])) : pending.promise,
    })
    await platform.restoreSession()
    const task = platform.featuresChanged({ id: 'a', name: 'a', timezone: 'UTC', createdAt: '', mode: 'TEAM', lockVersion: 1 })
    await platform.switchWorkspace('b')
    pending.resolve(response(membership('a', ['WORK_ORDER_READ'])))
    await task
    expect(platform.currentMembership.value?.workspaceId).toBe('b')
    expect(platform.permissions.value).not.toContain('WORK_ORDER_READ')
  })

  it('局部刷新资产保留当前权限与页面，最新请求优先且空间切换后不接收旧结果', async () => {
    const pending = deferred()
    let calls = 0
    const { platform } = setup({ '/workspaces/a/assets?page=0&size=50': () => ++calls === 2
      ? pending.promise : response(page([asset('a', calls === 1 ? '原资产' : '新登记资产')])) })
    await platform.restoreSession()
    platform.setPage('assets')
    const previousMembership = platform.currentMembership.value
    const stale = platform.refreshAssets()
    expect(platform.workspaceLoading.value).toBe(false)
    expect(platform.currentMembership.value).toBe(previousMembership)
    expect(platform.page.value).toBe('assets')
    await platform.refreshAssets()
    expect(platform.assets.value[0]?.title).toBe('新登记资产')
    await platform.switchWorkspace('b')
    pending.resolve(response(page([asset('a', '迟到结果')])))
    await stale
    expect(platform.assets.value[0]?.workspaceId).toBe('b')
  })

  it('局部刷新资产不应用旧查询覆盖较新的同空间结果，失败保留现有列表并提示', async () => {
    const pending = deferred()
    let calls = 0
    const { platform } = setup({ '/workspaces/a/assets?page=0&size=50': () => {
      calls += 1
      if (calls === 2) return pending.promise
      if (calls === 4) return response(null, 403)
      return response(page([asset('a', calls === 1 ? '原资产' : '新登记资产')]))
    } })
    await platform.restoreSession()
    const stale = platform.refreshAssets()
    await platform.refreshAssets()
    pending.resolve(response(page([asset('a', '迟到结果')])))
    await stale
    expect(platform.assets.value[0]?.title).toBe('新登记资产')
    await platform.refreshAssets()
    expect(platform.assets.value[0]?.title).toBe('新登记资产')
    expect(platform.errorMessage.value).toContain('加载失败')
  })

  it('clears all old data and permissions before a new workspace finishes loading, including failure', async () => {
    const pending = deferred()
    let attempts = 0
    const { platform } = setup({ '/workspaces/b/members/me': () => ++attempts === 1 ? pending.promise : response(membership('b')) })
    await platform.restoreSession()
    expect(platform.assets.value[0]?.workspaceId).toBe('a')
    platform.members.value = [membership('a')]
    platform.auditEvents.value = [{ id: 'old-audit', workspaceId: 'a', actorUserId: 'user', subject: 'reader',
      action: 'ASSET_READ', objectType: 'Asset', objectId: 'asset-a', outcome: 'SUCCESS',
      requestId: 'request', traceId: 'trace', createdAt: '2026-01-01T00:00:00Z' }]

    const switching = platform.switchWorkspace('b')
    expect(platform.assets.value).toEqual([])
    expect(platform.members.value).toEqual([])
    expect(platform.auditEvents.value).toEqual([])
    expect(platform.assetFiles.value).toEqual([])
    expect(platform.selectedAssetId.value).toBe('')
    expect(platform.permissions.value).toEqual([])

    pending.reject(new Error('B unavailable'))
    await switching
    expect(platform.assets.value).toEqual([])
    expect(platform.errorMessage.value).toBe('B unavailable')
    expect(platform.workspaceLoading.value).toBe(false)
    await platform.refreshWorkspace()
    expect(platform.errorMessage.value).toBe('')
    expect(platform.assets.value[0]?.workspaceId).toBe('b')
  })

  it('ignores an old A response after switching A to B and back to A', async () => {
    const pending = deferred()
    let calls = 0
    const { platform } = setup({ '/workspaces/a/assets?page=0&size=50': () => ++calls === 1
      ? pending.promise : response(page([asset('a', 'Current A')])) })
    const restoring = platform.restoreSession()
    await flushPromises()
    expect(calls).toBe(1)
    await platform.switchWorkspace('b')
    await platform.switchWorkspace('a')
    pending.resolve(response(page([asset('a', 'Outdated A')])))
    await restoring
    expect(platform.assets.value.map((item) => item.title)).toEqual(['Current A'])
  })

  it('does not restore workspace data when a pending response arrives after logout', async () => {
    const pending = deferred()
    const { platform } = setup({ '/workspaces/a/assets?page=0&size=50': () => pending.promise })
    const restoring = platform.restoreSession()
    await flushPromises()
    await platform.logout()
    pending.resolve(response(page([asset('a')])))
    await restoring
    expect(platform.assets.value).toEqual([])
    expect(platform.permissions.value).toEqual([])
    expect(platform.isLoggedIn.value).toBe(false)
  })

  it('loads a metadata administrator without requesting content or granting an assets page', async () => {
    const { platform, fetchImpl } = setup({
      '/workspaces/a/members/me': () => response(membership('a', ['WORKSPACE_MANAGE_MEMBERS', 'WORKSPACE_VIEW_AUDIT'])),
      '/workspaces/a/members?page=0&size=50': () => response(page([])),
      '/workspaces/a/audit?page=0&size=50': () => response(page([])),
    })
    await platform.restoreSession()
    expect(platform.isLoggedIn.value).toBe(true)
    expect(platform.errorMessage.value).toBe('')
    expect(fetchImpl.mock.calls.some(([url]) => String(url).includes('/assets'))).toBe(false)
    platform.setPage('assets')
    expect(platform.page.value).toBe('overview')
  })

  it('does not let an old file operation block or finish an operation in the new workspace', async () => {
    const oldFile = deferred()
    const currentFile = deferred()
    const { platform } = setup({
      '/workspaces/a/assets/asset-a/files?page=0&size=50': () => oldFile.promise,
      '/workspaces/b/assets/asset-b/files?page=0&size=50': () => currentFile.promise,
    })
    await platform.restoreSession()
    const oldOperation = platform.selectAsset('asset-a')
    expect(platform.fileBusy.value).toBe(true)
    await platform.switchWorkspace('b')
    expect(platform.fileBusy.value).toBe(false)
    const newOperation = platform.selectAsset('asset-b')
    oldFile.reject(new Error('Old A request failed'))
    await oldOperation
    expect(platform.assetFilesError.value).toBe('')
    expect(platform.fileBusy.value).toBe(true)
    expect(platform.errorMessage.value).toBe('')
    currentFile.resolve(response(page([])))
    await newOperation
    expect(platform.fileBusy.value).toBe(false)
  })
})


describe('asset creation command recovery', () => {
  it('keeps the same key after unknown results and a refresh of the same workspace', async () => {
    let attempts = 0
    const { platform, fetchImpl } = setup({
      '/workspaces/a/members/me': () => response(membership('a', ['ASSET_READ', 'FILE_READ', 'ASSET_WRITE'])),
      '/workspaces/a/assets': () => { if (++attempts < 3) throw new TypeError('结果未知'); return response(asset('a')) },
    })
    await platform.restoreSession()
    await platform.createAsset('同一草稿')
    expect(platform.errorMessage.value).toContain('结果未知')
    await platform.refreshWorkspace()
    await platform.createAsset('同一草稿')
    const calls = fetchImpl.mock.calls.filter(([url]) => String(url).endsWith('/workspaces/a/assets'))
    expect(calls).toHaveLength(3)
    const keys = calls.map(([, options]) => (options!.headers as Headers).get('Idempotency-Key'))
    expect(new Set(keys).size).toBe(1)
  })
})

// 临时断网保留会话身份，只有服务器明确拒绝登录时才清除令牌。
describe('会话与首屏失败恢复', () => {
  it('身份恢复网络失败后保留令牌，显式重试成功前不暴露业务数据', async () => {
    let attempts = 0
    const { platform, fetchImpl } = setup({ '/auth/me': () => {
      if (++attempts === 1) throw new TypeError('Failed to fetch')
      return response({ id: 'user', username: 'reader', displayName: 'Reader', status: 'ACTIVE' })
    } })
    await platform.restoreSession()
    expect(platform.isLoggedIn.value).toBe(false)
    expect(platform.assets.value).toEqual([])
    expect(localStorage.getItem('content-ai-ops.token')).toBe('token')
    expect(platform.sessionRecoverable.value).toBe(true)
    expect(platform.sessionRestoring.value).toBe(false)
    expect(platform.errorMessage.value).toContain('无法连接服务')
    await platform.restoreSession()
    expect(platform.isLoggedIn.value).toBe(true)
    expect(platform.sessionRecoverable.value).toBe(false)
    expect(platform.errorMessage.value).toBe('')
    expect(platform.assets.value[0]?.workspaceId).toBe('a')
    expect(fetchImpl.mock.calls.every(([, options]) => !options?.method || options.method === 'GET')).toBe(true)
  })

  it('明确的 401 清除原会话且不提供旧令牌重试', async () => {
    const { platform } = setup({ '/auth/me': () => response(null, 401) })
    await platform.restoreSession()
    expect(platform.isLoggedIn.value).toBe(false)
    expect(platform.sessionRecoverable.value).toBe(false)
    expect(platform.sessionRestoring.value).toBe(false)
    expect(localStorage.getItem('content-ai-ops.token')).toBeNull()
    expect(platform.assets.value).toEqual([])
  })

  it('恢复进行中拒绝重复恢复或新登录，退出后迟到结果不能恢复身份', async () => {
    const pending = deferred()
    const { platform, fetchImpl } = setup({ '/auth/me': () => pending.promise })
    const restoring = platform.restoreSession()
    expect(platform.sessionRestoring.value).toBe(true)
    await platform.restoreSession()
    await platform.authenticate({ mode: 'login', username: 'other', password: 'password123', displayName: '' })
    expect(fetchImpl).toHaveBeenCalledTimes(1)
    await platform.logout()
    pending.resolve(response({ id: 'user', username: 'reader', displayName: 'Reader', status: 'ACTIVE' }))
    await restoring
    expect(platform.isLoggedIn.value).toBe(false)
    expect(platform.sessionRecoverable.value).toBe(false)
    expect(platform.assets.value).toEqual([])
  })

  it('空间列表失败不显示业务空态；显式重读列表和当前权限后恢复', async () => {
    let attempts = 0
    const { platform, fetchImpl } = setup({ '/workspaces?page=0&size=100': () => {
      if (++attempts === 1) throw new TypeError('Failed to fetch')
      return response(page([{ id: 'a', name: '空间 A', timezone: 'UTC' }]))
    } })
    await platform.restoreSession()
    expect(platform.isLoggedIn.value).toBe(true)
    expect(platform.workspaceLoadFailed.value).toBe(true)
    expect(platform.permissions.value).toEqual([])
    expect(platform.assets.value).toEqual([])
    await platform.refreshWorkspace()
    expect(attempts).toBe(2)
    expect(platform.workspaceLoadFailed.value).toBe(false)
    expect(platform.errorMessage.value).toBe('')
    expect(platform.permissions.value).toEqual(['ASSET_READ', 'FILE_READ'])
    expect(platform.assets.value[0]?.workspaceId).toBe('a')
    expect(fetchImpl.mock.calls.every(([, options]) => !options?.method || options.method === 'GET')).toBe(true)
  })
})

describe('列表刷新与空间切换竞争', () => {
  it('旧空间列表的迟到失败不能清空新空间或显示旧错误', async () => {
    let attempts = 0
    const lateList = deferred()
    const { platform } = setup({ '/workspaces?page=0&size=100': () => ++attempts === 1
      ? response(page(['a', 'b'].map(id => ({ id, name: id, timezone: 'UTC' })))) : lateList.promise })
    await platform.restoreSession()
    const refreshing = platform.refreshWorkspace()
    await platform.switchWorkspace('b')
    lateList.reject(new TypeError('old request failed'))
    await refreshing
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(platform.assets.value[0]?.workspaceId).toBe('b')
    expect(platform.permissions.value).toEqual(['ASSET_READ', 'FILE_READ'])
    expect(platform.errorMessage.value).toBe('')
    expect(platform.workspaceLoadFailed.value).toBe(false)
  })

  it('旧列表成功也不能提前结束新空间正在进行的权限加载', async () => {
    let attempts = 0
    const lateList = deferred()
    const currentMembership = deferred()
    const { platform } = setup({
      '/workspaces?page=0&size=100': () => ++attempts === 1
        ? response(page(['a', 'b'].map(id => ({ id, name: id, timezone: 'UTC' })))) : lateList.promise,
      '/workspaces/b/members/me': () => currentMembership.promise,
    })
    await platform.restoreSession()
    const refreshing = platform.refreshWorkspace()
    const switching = platform.switchWorkspace('b')
    lateList.resolve(response(page([{ id: 'a', name: '旧列表', timezone: 'UTC' }])))
    await refreshing
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(platform.workspaceLoading.value).toBe(true)
    expect(platform.assets.value).toEqual([])
    currentMembership.resolve(response(membership('b')))
    await switching
    expect(platform.assets.value[0]?.workspaceId).toBe('b')
    expect(platform.workspaceLoading.value).toBe(false)
  })
})

describe('工作空间路由与资产详情', () => {
  // jsdom 不实现滚动，保留路由的滚动回调并隔离浏览器副作用。
  beforeEach(() => { vi.stubGlobal('scrollTo', vi.fn()) })
  afterEach(() => { vi.unstubAllGlobals() })

  /** 使用真实路由表和内存历史，覆盖会话恢复时直接访问子页面的路径。 */
  async function navigateTo(path: string, overrides: Parameters<typeof setup>[0] = {}) {
    const { platform, fetchImpl } = setup(overrides)
    const router = createWorkspaceRouter(createMemoryHistory())
    await router.push(path)
    const scope = effectScope()
    const navigation = scope.run(() => useWorkspaceNavigation(platform, router))!
    await platform.restoreSession()
    await flushPromises()
    return { platform, fetchImpl, router, navigation, scope }
  }

  it('保存模式后以服务端实际权限为准，受限深链接返回概览且不再保留制作单号', async () => {
    let requests = 0
    const { platform, navigation, scope, router } = await navigateTo('/workspaces/a/settings', {
      '/workspaces/a/members/me': () => response(membership('a', ++requests === 1
        ? ['WORKSPACE_MANAGE_MEMBERS', 'WORK_ORDER_READ'] : ['WORKSPACE_MANAGE_MEMBERS'])),
    })
    await platform.featuresChanged({ id: 'a', name: 'a', timezone: 'UTC', createdAt: '', mode: 'SIMPLE', enabledFeatures: [], lockVersion: 1 })
    expect(platform.selectedWorkspace.value?.mode).toBe('SIMPLE')
    expect(platform.permissions.value).toEqual(['WORKSPACE_MANAGE_MEMBERS'])
    await router.push('/workspaces/a/work-orders/order1')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/workspaces/a/dashboard')
    expect(navigation.orderId.value).toBe('')
    scope.stop()
  })

  it('恢复深链接后按成员空间读取首批之外的资产，前进后退同步详情，退出清除地址', async () => {
    const target = { ...asset('b', '第二页的手册'), id: 'remote' }
    const { router, platform, fetchImpl, navigation, scope } = await navigateTo('/workspaces/b/assets/remote', {
      '/workspaces/b/assets/remote': () => response(target),
    })
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(platform.page.value).toBe('assets')
    expect(fetchImpl.mock.calls.some(([path]) => String(path).includes('/workspaces/a/'))).toBe(false)
    expect(platform.detailAsset.value).toEqual(target)
    expect(platform.assets.value).toEqual([asset('b')])
    await navigation.navigate('assets')
    await flushPromises()
    expect(platform.detailAsset.value).toBeNull()
    router.back()
    await flushPromises()
    expect(platform.detailAsset.value).toEqual(target)
    router.forward()
    await flushPromises()
    expect(navigation.detailId.value).toBe('')
    await platform.logout()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/')
    scope.stop()
  })

  it.each([99, 100, 101])('第 %i 个空间可从分享链接直接打开，不加载其他空间正文', async position => {
    const rows = Array.from({ length: 101 }, (_, i) => ({ id: i + 1 === position ? 'b' : 'workspace-' + i, name: '团队' + i, timezone: 'UTC' }))
    const target = { ...asset('b'), id: 'book' }
    const { platform, router, fetchImpl, scope } = await navigateTo('/workspaces/b/assets/book', {
      '/workspaces?page=0&size=100': () => response({ ...page(rows.slice(0, 100)), hasMore: true }),
      '/workspaces?page=1&size=100': () => response({ ...page(rows.slice(100)), page: 1 }),
      '/workspaces/b/assets/book': () => response(target),
    })
    expect(platform.workspaces.value).toHaveLength(101)
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(router.currentRoute.value.path).toBe('/workspaces/b/assets/book')
    expect(platform.detailAsset.value).toEqual(target)
    expect(fetchImpl.mock.calls.some(([path]) => String(path).includes('/workspaces/workspace-'))).toBe(false)
    scope.stop()
  })

  it('第二页失败保留地址且重试成功前不读取首个空间', async () => {
    let calls = 0
    const { router, platform, fetchImpl, scope } = await navigateTo('/workspaces/b/dashboard', {
      '/workspaces?page=0&size=100': () => response({ ...page([{ id: 'a' }]), hasMore: true }),
      '/workspaces?page=1&size=100': () => ++calls === 1 ? response(null, 503) : response(page([{ id: 'b' }])),
    })
    expect(platform.workspaceLoadFailed.value).toBe(true)
    expect(router.currentRoute.value.path).toBe('/workspaces/b/dashboard')
    await platform.refreshWorkspace()
    await flushPromises()
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(platform.workspaceLoadFailed.value).toBe(false)
    expect(fetchImpl.mock.calls.some(([path]) => String(path).includes('/workspaces/a/'))).toBe(false)
    scope.stop()
  })

  it('接受邀请后新加入的老空间位于第二页，仍能进入该空间', async () => {
    let joined = false
    const rows = Array.from({ length: 100 }, (_, i) => ({ id: i ? 'space-' + i : 'a', name: '空间' + i }))
    const { router, platform, navigation, scope } = await navigateTo('/workspaces/a/dashboard', {
      '/workspaces?page=0&size=100': () => response({ ...page(rows), hasMore: joined }),
      '/workspaces?page=1&size=100': () => response(page([{ id: 'b', name: '新加入的老空间' }])),
    })
    expect(platform.workspaces.value).toHaveLength(100)
    joined = true
    await navigation.enterJoinedWorkspace('b')
    await flushPromises()
    expect(platform.workspaces.value).toHaveLength(101)
    expect(platform.currentMembership.value?.workspaceId).toBe('b')
    expect(router.currentRoute.value.path).toBe('/workspaces/b/dashboard')
    scope.stop()
  })

  it('第二页请求期间退出，迟到的空间信息不能恢复会话或触发第三页', async () => {
    const pending = deferred()
    const { platform, fetchImpl } = setup({
      '/workspaces?page=0&size=100': () => response({ ...page([{ id: 'a' }]), hasMore: true }),
      '/workspaces?page=1&size=100': () => pending.promise,
    })
    const restoring = platform.restoreSession()
    await flushPromises()
    expect(fetchImpl.mock.calls.some(([path]) => String(path).includes('/workspaces?page=1'))).toBe(true)
    await platform.logout()
    pending.resolve(response({ ...page([{ id: 'b', name: '上一账号的团队' }]), hasMore: true }))
    await restoring
    expect(platform.workspaces.value).toEqual([])
    expect(platform.isLoggedIn.value).toBe(false)
    expect(fetchImpl.mock.calls.some(([path]) => /workspaces(?:\?page=2|\/)/.test(String(path)))).toBe(false)
  })

  it('已有空间时接受邀请进入确认可见的团队，不向未加入的空间发请求', async () => {
    const { router, platform, fetchImpl, navigation, scope } = await navigateTo('/workspaces/a/dashboard')
    await navigation.enterJoinedWorkspace('b')
    await flushPromises()
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(router.currentRoute.value.path).toBe('/workspaces/b/dashboard')
    await navigation.enterJoinedWorkspace('unknown')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/workspaces/b/dashboard')
    expect(fetchImpl.mock.calls.some(([path]) => String(path).includes('unknown'))).toBe(false)
    scope.stop()
  })

  it('创建空间后保留新空间地址，新建资产后直达该资产详情', async () => {
    const target = { ...asset('b'), id: 'created' }
    const { router, platform, navigation, scope } = await navigateTo('/workspaces/a/dashboard', {
      '/workspaces': () => response({ id: 'b', name: '新空间', timezone: 'UTC' }),
      '/workspaces/b/members/me': () => response(membership('b', ['ASSET_READ', 'ASSET_WRITE', 'FILE_READ'])),
      '/workspaces/b/assets': () => response(target),
      '/workspaces/b/assets/created': () => response(target),
    })
    await navigation.createWorkspace('新空间')
    await flushPromises()
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(router.currentRoute.value.path).toBe('/workspaces/b/dashboard')
    await navigation.navigate('assets')
    await navigation.createAsset(target.title)
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/workspaces/b/assets/created')
    expect(platform.detailAsset.value).toEqual(target)
    scope.stop()
  })

  it('制作单详情可直达与返回，切换到无读取权限的空间后清除任务标识', async () => {
    const { router, navigation, scope } = await navigateTo('/workspaces/a/work-orders/order-a', {
      '/workspaces/a/members/me': () => response(membership('a', ['WORK_ORDER_READ'])),
      '/workspaces/b/members/me': () => response(membership('b', [])),
    })
    expect(navigation.orderId.value).toBe('order-a')
    await navigation.openOrder('')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/workspaces/a/work-orders')
    expect(navigation.orderId.value).toBe('')
    await navigation.openOrder('order-b')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/workspaces/a/work-orders/order-b')
    await router.push('/workspaces/b/work-orders/secret')
    await flushPromises()
    expect(navigation.orderId.value).toBe('')
    expect(router.currentRoute.value.path).toBe('/workspaces/b/dashboard')
    scope.stop()
  })

  it('陌生空间和未授权页面回到概览，不读取目标资产', async () => {
    const { router, platform, fetchImpl, scope } = await navigateTo('/workspaces/unknown/assets/secret', {
      '/workspaces/b/members/me': () => response(membership('b', [])),
    })
    expect(router.currentRoute.value.path).toBe('/workspaces/a/dashboard')
    await router.push('/workspaces/b/assets/secret')
    await flushPromises()
    expect(platform.selectedWorkspaceId.value).toBe('b')
    expect(router.currentRoute.value.path).toBe('/workspaces/b/dashboard')
    expect(platform.errorMessage.value).toContain('此资产链接暂不可访问')
    expect(fetchImpl.mock.calls.some(([path]) => /unknown|secret/.test(String(path)))).toBe(false)
    scope.stop()
  })

  it('撤回和加载失败不会展示默认资产，离开空间后丢弃旧详情及关联文件', async () => {
    const pending = deferred()
    const { router, platform, fetchImpl, scope } = await navigateTo('/workspaces/a/assets/retired', {
      '/workspaces/a/assets/retired': () => response({ ...asset('a'), id: 'retired', status: 'WITHDRAWN' }),
      '/workspaces/a/assets/missing': () => response(null, 404),
      '/workspaces/a/assets/slow': () => pending.promise,
    })
    expect(platform.detailError.value).toContain('撤回')
    expect(platform.detailAsset.value).toBeNull()
    await router.push('/workspaces/a/assets/missing')
    await flushPromises()
    expect(platform.detailError.value).toContain('加载失败')
    expect(platform.detailAsset.value).toBeNull()
    await router.push('/workspaces/a/assets/slow')
    await flushPromises()
    await router.push('/workspaces/b/assets')
    await flushPromises()
    pending.resolve(response({ ...asset('a'), id: 'slow' }))
    await flushPromises()
    expect(platform.detailAsset.value).toBeNull()
    expect(platform.detailError.value).toBe('')
    expect(fetchImpl.mock.calls.some(([path]) => /\/(retired|missing|slow)\/files/.test(String(path)))).toBe(false)
    scope.stop()
  })
})

describe('按需加载空间管理数据', () => {
  // 内存路由仍执行滚动回调，隔离 jsdom 未实现的浏览器行为。
  beforeEach(() => { vi.stubGlobal('scrollTo', vi.fn()) })
  afterEach(() => { vi.unstubAllGlobals() })

  it('设置页仅向成员管理员开放，汇总跨页成员，写入回执只更新目标账号', async () => {
    const admin = membership('a', ['WORKSPACE_MANAGE_MEMBERS'])
    const other = { ...membership('a'), userId: 'other' }
    const { platform, fetchImpl } = setup({
      '/workspaces/a/members/me': () => response(admin),
      '/workspaces/a/members?page=0&size=100': () => response({ ...page([admin]), hasMore: true }),
      '/workspaces/a/members?page=1&size=100': () => response(page([admin, other, membership('foreign')])),
      '/workspaces/a/members/other': () => response({ ...other, status: 'DISABLED', lockVersion: 1 }),
    })
    await platform.restoreSession()
    platform.setPage('settings')
    await flushPromises()
    expect(platform.page.value).toBe('settings')
    expect(fetchImpl.mock.calls.some(([url]) => String(url).includes('members?'))).toBe(false)
    platform.setPage('members')
    await flushPromises()
    expect(platform.members.value.map(row => row.userId)).toEqual(['user', 'other'])
    await platform.updateMember('other', { status: 'DISABLED', roles: ['VIEWER'], lockVersion: 0 })
    expect(platform.members.value[0]?.status).toBe('DISABLED')
    expect(platform.adminList.value.notice).toContain('已保存')
    expect(platform.members.value).toHaveLength(2)
    await platform.switchWorkspace('b')
    platform.setPage('settings')
    expect(platform.page.value).toBe('overview')
    expect(platform.members.value).toEqual([])
  })

  it('审计按需读取更早的记录并去重，切换空间后忽略迟到响应', async () => {
    const first = { id: 'one', workspaceId: 'a', action: 'FILE_UPLOAD' }
    const late = deferred()
    const { platform, fetchImpl } = setup({
      '/workspaces/a/members/me': () => response(membership('a', ['WORKSPACE_VIEW_AUDIT'])),
      '/workspaces/a/audit?page=0&size=50': () => response({ ...page([first]), hasMore: true }),
      '/workspaces/a/audit?page=1&size=50': () => response({ ...page([first, { ...first, id: 'two' }]), hasMore: true }),
      '/workspaces/a/audit?page=2&size=50': () => late.promise,
    })
    await platform.restoreSession()
    expect(fetchImpl.mock.calls.some(([url]) => String(url).includes('/audit'))).toBe(false)
    platform.setPage('audit')
    await flushPromises()
    await platform.readAdministration(true)
    expect(platform.auditEvents.value.map(row => row.id)).toEqual(['one', 'two'])
    const request = platform.readAdministration(true)
    await platform.switchWorkspace('b')
    late.resolve(response(page([{ ...first, id: 'late' }])))
    await request
    expect(platform.auditEvents.value).toEqual([])
    expect(platform.adminList.value.loading).toBe(false)
    expect(platform.adminList.value.more).toBe(false)
  })

  it('只读成员通过设置地址进入时退回概览，不查询设置', async () => {
    const { platform, fetchImpl } = setup()
    const router = createWorkspaceRouter(createMemoryHistory())
    await router.push('/workspaces/a/settings')
    const scope = effectScope()
    scope.run(() => useWorkspaceNavigation(platform, router))
    await platform.restoreSession()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/workspaces/a/dashboard')
    expect(fetchImpl.mock.calls.some(([url]) => String(url).includes('policy'))).toBe(false)
    scope.stop()
  })
})
