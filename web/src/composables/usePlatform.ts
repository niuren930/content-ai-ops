import { canVisit } from '../constants/workspaceMenu'
import { computed, ref, watch } from 'vue'
import { errorMessageOf } from '../api/feedback'
import { browserTimezone } from '../api/time'
import { collectPages } from '../api/pagination'
import { ApiClient } from '../api/client'
import { PlatformApi, type LoginPayload } from '../api/platform'
import { ERROR_MESSAGES } from '../constants/messages'
import type {
  Asset,
  AssetFile,
  AdminListState,
  AuditEvent,
  AuthCredentials,
  AuthMode,
  Member,
  MemberAudienceUpdate,
  MemberUpdate,
  WorkspacePermission,
  WorkspaceRole,
  PageKey,
  PageResult,
  User,
  Workspace,
  WorkspaceOptions,
} from '../types/api'

/** 本地持久化使用的会话令牌键名。 */
const TOKEN_KEY = 'content-ai-ops.token'
/** 本地持久化使用的当前工作空间键名。 */
const WORKSPACE_KEY = 'content-ai-ops.workspace'
/** 触发浏览器保存已经鉴权下载的 Blob。 */
function saveBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}

function emptyPage<T>(): PageResult<T> {
  return { items: [], page: 0, size: 50, hasMore: false }
}

/** 创建平台状态与操作集合，供根组件和各业务面板共享。 */
export function usePlatform(client = new ApiClient()) {
  // 会话恢复所需的基础状态。
  const token = ref(localStorage.getItem(TOKEN_KEY) ?? '')
  const user = ref<User | null>(null)
  const api = new PlatformApi(client, () => user.value?.id)
  // 工作空间及其当前选择。
  const workspaces = ref<Workspace[]>([])
  const selectedWorkspaceId = ref(localStorage.getItem(WORKSPACE_KEY) ?? '')
  // 当前工作空间下的业务数据与权限拒绝标记。
  const assets = ref<Asset[]>([])
  const selectedAssetId = ref('')
  /** 独立查询的资产详情可以位于工作台首批数据之外。 */
  const detailAsset = ref<Asset | null>(null)
  /** 详情读取失败和加载中分别呈现，绝不借用其他资产的数据。 */
  const detailError = ref('')
  let detailRequestSequence = 0
  const assetFiles = ref<AssetFile[]>([])
  /** 附件故障只在文件面板展示，保留可用的资产元数据和工作空间权限。 */
  const assetFilesError = ref('')
  const assetFilePage = ref(0)
  const assetFilesHasMore = ref(false)
  const pendingFileOperations = ref(new Set<symbol>())
  /** 成员与审计按页进入时读取，避免管理查询拖慢其他工作区。 */
  const adminList = ref<AdminListState>({ loading: false, more: false, error: '', notice: '' })
  let adminSequence = 0
  let auditPage = 0
  const members = ref<Member[]>([])
  const auditEvents = ref<AuditEvent[]>([])
  const membersDenied = ref(false)
  const auditDenied = ref(false)
  const currentMembership = ref<Member | null>(null)
  const permissions = computed(() => currentMembership.value?.permissions ?? [])
  const workspaceLoading = ref(false)
  /** 首屏查询失败时显示恢复出口，避免将失败伪装成空列表。 */
  const workspaceLoadFailed = ref(false)
  /** 恢复期间冻结认证表单，避免迟到的恢复请求与新登录竞争。 */
  const sessionRestoring = ref(false)
  /** 临时网络故障保留原令牌供用户显式重试，未恢复身份前不展示业务数据。 */
  const sessionRecoverable = ref(false)
  const memberBusy = ref(false)
  // 页面导航、认证模式和用户反馈状态。
  const page = ref<PageKey>('overview')
  const authMode = ref<AuthMode>('login')
  const authNotice = ref('')
  const errorMessage = ref('')
  const busy = ref(false)
  const fileBusy = computed(() => pendingFileOperations.value.size > 0)
  /** 局部资产列表只接受最新读取结果，不触发空间权限重置和业务面板卸载。 */
  let assetListRequestSequence = 0
  let assetFileRequestSequence = 0
  let workspaceRequestSequence = 0
  let workspaceListSequence = 0
  /** 未知结果的创建命令在原空间和相同输入下复用，当前会话或命令身份改变时另建。 */
  let pendingAssetCreate: { workspaceId: string; session: string; title: string; key: string } | null = null

  if (token.value) {
    client.setToken(token.value)
  }
  // 任意接口返回 401 时统一清理本地会话，避免页面停留在失效登录态。
  client.setUnauthorizedHandler(() => clearSession())

  // 根据已选工作空间 ID 查找完整对象，供标题和下拉框展示。
  const selectedWorkspace = computed(
    () => workspaces.value.find((item) => item.id === selectedWorkspaceId.value) ?? null,
  )
  const isLoggedIn = computed(() => Boolean(token.value && user.value))

  function can(permission: WorkspacePermission) {
    return permissions.value.includes(permission)
  }

  function resetWorkspaceData() {
    currentMembership.value = null
    assets.value = []
    detailRequestSequence += 1
    detailAsset.value = null
    detailError.value = ''
    selectedAssetId.value = ''
    clearAssetFiles()
    clearAdministration()
    membersDenied.value = false
    auditDenied.value = false
    pendingFileOperations.value.clear()
  }

  /** 页面可访问性与导航共用服务端返回的有效权限。 */
  function canOpenPage(nextPage: PageKey) {
    return canVisit(nextPage, permissions.value, currentMembership.value?.canReadTargetProgress)
  }

  /** 标记一次文件操作进行中，避免多个并发请求相互提前清除忙碌状态。 */
  function beginFileOperation() {
    const operation = Symbol('file-operation')
    pendingFileOperations.value.add(operation)
    return operation
  }

  /** 完成一次文件操作并释放全局文件忙碌状态。 */
  function finishFileOperation(operation: symbol) {
    pendingFileOperations.value.delete(operation)
  }

  /** 清空文件列表并使所有旧请求失效，防止切换资产或工作空间后写入过期结果。 */
  function clearAssetFiles() {
    assetFileRequestSequence += 1
    assetFiles.value = []
    assetFilesError.value = ''
    assetFilePage.value = 0
    assetFilesHasMore.value = false
  }

  /** 判断文件响应是否仍对应当前工作空间、资产与最新请求序号。 */
  function isCurrentAssetFileContext(workspaceId: string, assetId: string, requestId: number) {
    return (
      requestId === assetFileRequestSequence &&
      selectedWorkspaceId.value === workspaceId &&
      selectedAssetId.value === assetId
    )
  }

  /** 页面加载时根据本地令牌恢复用户与工作空间上下文。 */
  async function restoreSession() {
    if (!token.value || sessionRestoring.value || busy.value) return
    const requestToken = token.value
    sessionRestoring.value = true
    sessionRecoverable.value = false
    errorMessage.value = ''
    try {
      const restoredUser = await api.me()
      if (token.value !== requestToken) return
      user.value = restoredUser
      await refreshWorkspaces()
    } catch (error) {
      // 401 由客户端清理会话；临时网络故障不能等同于撤销登录。
      if (token.value === requestToken) {
        sessionRecoverable.value = !user.value
        errorMessage.value = errorMessageOf(error, '会话恢复失败，请重试')
      }
    } finally {
      sessionRestoring.value = false
    }
  }

  /** 执行注册或登录，并在登录成功后加载工作空间上下文。 */
  async function authenticate(payload: AuthCredentials) {
    if (busy.value || sessionRestoring.value) return
    sessionRecoverable.value = false
    authNotice.value = ''
    errorMessage.value = ''
    busy.value = true
    try {
      if (payload.mode === 'register') {
        // 注册成功后切回登录模式，由用户显式完成登录。
        await api.register({
          username: payload.username,
          password: payload.password,
          displayName: payload.displayName,
        })
        authMode.value = 'login'
        authNotice.value = ERROR_MESSAGES.registerSuccess
        return
      }
      const result = await api.login({
        username: payload.username,
        password: payload.password,
      } satisfies LoginPayload)
      setToken(result.token)
      user.value = result.user
      await refreshWorkspaces()
    } catch (error) {
      errorMessage.value = errorMessageOf(
        error,
        payload.mode === 'register' ? ERROR_MESSAGES.registerFailed : ERROR_MESSAGES.loginFailed,
      )
    } finally {
      busy.value = false
    }
  }

  /** 刷新可见工作空间列表，并在原选择失效时自动选择第一个工作空间。 */
  async function refreshWorkspaces() {
    const requestId = ++workspaceListSequence
    const requestToken = token.value
    let rows: Workspace[]
    try {
      // 只合并成员空间摘要，整份列表成功后再决定回跳，避免把第二页误判为无权访问。
      rows = await collectPages((page, size) => api.listWorkspaces(page, size), item => item.id,
        () => requestId === workspaceListSequence && requestToken === token.value)
    } catch (error) {
      if (requestId !== workspaceListSequence || requestToken !== token.value) return
      resetWorkspaceData()
      workspaceLoadFailed.value = true
      throw error
    }
    if (requestId !== workspaceListSequence || requestToken !== token.value) return
    workspaces.value = rows
    if (!workspaces.value.some((item) => item.id === selectedWorkspaceId.value)) {
      selectedWorkspaceId.value = workspaces.value[0]?.id ?? ''
    }
    persistWorkspace()
    await loadWorkspace()
  }

  /** 初始化身份与目录摘要，详情附件由资产路由按需读取。 */
  async function loadWorkspace() {
    const workspaceId = selectedWorkspaceId.value
    const requestId = ++workspaceRequestSequence
    resetWorkspaceData()
    workspaceLoadFailed.value = false
    if (!workspaceId) {
      workspaceLoading.value = false
      return
    }
    const isCurrent = () => requestId === workspaceRequestSequence && selectedWorkspaceId.value === workspaceId
    workspaceLoading.value = true
    try {
      const membership = await api.currentMembership(workspaceId)
      if (!isCurrent()) return
      currentMembership.value = membership
      const allowed = (permission: WorkspacePermission) => membership.permissions.includes(permission)
      const assetPage = allowed('ASSET_READ') ? await api.listAssets(workspaceId, 0, 50) : emptyPage<Asset>()
      if (!isCurrent()) return
      assets.value = assetPage.items
      membersDenied.value = !allowed('WORKSPACE_MANAGE_MEMBERS')
      auditDenied.value = !allowed('WORKSPACE_VIEW_AUDIT')
      if (!canOpenPage(page.value)) page.value = 'overview'
    } catch (error) {
      if (isCurrent()) {
        resetWorkspaceData()
        workspaceLoadFailed.value = true
        errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadWorkspaceFailed)
      }
    } finally {
      if (isCurrent()) workspaceLoading.value = false
    }
  }

  /** 离开管理页或切换身份后，先清空含有成员身份和追踪标识的结果。 */
  function clearAdministration() {
    adminSequence++
    auditPage = 0
    members.value = []
    auditEvents.value = []
    memberBusy.value = false
    adminList.value = { loading: false, more: false, error: '', notice: '' }
  }

  /** 成员汇总所有可见页便于按角色检索，审计按需向前翻页，避免一次读取全部历史。 */
  async function readAdministration(append = false) {
    const workspace = selectedWorkspaceId.value
    const target = page.value
    if (!workspace || workspaceLoading.value || !canOpenPage(target) || memberBusy.value || adminList.value.loading
      || (target !== 'members' && target !== 'audit')) return
    if (append && (target !== 'audit' || !adminList.value.more)) return
    const sequence = ++adminSequence
    const current = () => sequence === adminSequence && workspace === selectedWorkspaceId.value && target === page.value && canOpenPage(target)
    adminList.value = { loading: true, more: append, error: '', notice: '' }
    if (!append) {
      members.value = []
      auditEvents.value = []
    }
    try {
      if (target === 'members') {
        // 同一账号可加入多个空间，先按空间与账号组成唯一键，避免跨空间记录覆盖当前成员。
        const rows = await collectPages((index, size) => api.listMembers(workspace, index, size),
          row => row.workspaceId + '/' + row.userId, current)
        if (current()) members.value = rows.filter(row => row.workspaceId === workspace)
      } else {
        const index = append ? auditPage + 1 : 0
        const result = await api.listAudit(workspace, index, 50)
        if (!current()) return
        const events = new Map(auditEvents.value.map(row => [row.id, row]))
        for (const row of result.items) if (row.workspaceId === workspace) events.set(row.id, row)
        auditPage = index
        auditEvents.value = [...events.values()]
        adminList.value.more = result.hasMore
      }
    } catch (error) {
      if (current()) {
        auditEvents.value = []
        adminList.value.more = false
        adminList.value.error = errorMessageOf(error)
      }
    } finally {
      if (current()) adminList.value.loading = false
    }
  }

  watch([page, workspaceLoading], ([target, loading]) => {
    clearAdministration()
    if (!loading && (target === 'members' || target === 'audit')) void readAdministration()
  })

  /** 沿用服务端确认的成员快照。本人权限变化必须重读空间，即便已离开成员页。 */
  async function writeMember(send: (workspace: string) => Promise<Member>, notice: string) {
    const workspace = selectedWorkspaceId.value
    const sequence = adminSequence
    const request = workspaceRequestSequence
    if (!workspace || page.value !== 'members' || !can('WORKSPACE_MANAGE_MEMBERS') || memberBusy.value || adminList.value.loading) return
    memberBusy.value = true
    adminList.value.error = adminList.value.notice = ''
    try {
      const result = await send(workspace)
      if (workspace !== selectedWorkspaceId.value || request !== workspaceRequestSequence || result.workspaceId !== workspace) return
      if (result.userId === currentMembership.value?.userId) {
        await loadWorkspace()
        return
      }
      if (sequence !== adminSequence) return
      members.value = [result, ...members.value.filter(row => row.userId !== result.userId)]
      adminList.value.notice = notice
    } catch (error) {
      if (sequence === adminSequence) adminList.value.error = errorMessageOf(error)
    } finally {
      if (sequence === adminSequence) memberBusy.value = false
    }
  }

  /** 直接加入现有用户，邀请流程另行确认。 */
  function addMember(username: string, roles: WorkspaceRole[]) {
    return writeMember(workspace => api.addMember(workspace, username.trim(), roles), '成员已添加')
  }

  /** 角色与明确禁止的权限在同一版本上更新。 */
  function updateMember(userId: string, update: MemberUpdate) {
    return writeMember(workspace => api.updateMember(workspace, userId, update), '成员配置已保存')
  }

  /** 受众组独立提交，不携带角色草稿。 */
  function updateMemberAudiences(userId: string, update: MemberAudienceUpdate) {
    return writeMember(workspace => api.updateMemberAudiences(workspace, userId, update.audienceGroups, update.lockVersion), '受众组已保存')
  }

  /** 创建工作空间后切换到新空间并刷新数据。 */
  async function createWorkspace(name: string, options?: WorkspaceOptions) {
    const requestToken = token.value
    errorMessage.value = ''
    busy.value = true
    try {
      const workspace = await api.createWorkspace(name.trim(), options?.timezone ?? browserTimezone(), options)
      if (token.value !== requestToken) return
      workspaceRequestSequence += 1
      resetWorkspaceData()
      selectedWorkspaceId.value = workspace.id
      persistWorkspace()
      await refreshWorkspaces()
    } catch (error) {
      if (token.value === requestToken) errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.createWorkspaceFailed)
    } finally {
      busy.value = false
    }
  }

  /** 在当前工作空间创建资产并刷新工作台数据。 */
  async function createAsset(title: string, folderId?: string) {
    const workspaceId = selectedWorkspaceId.value
    const requestId = workspaceRequestSequence
    if (!workspaceId || !can('ASSET_WRITE') || busy.value) return
    if (pendingAssetCreate?.title !== title.trim() || pendingAssetCreate.workspaceId !== workspaceId || pendingAssetCreate.session !== token.value)
      pendingAssetCreate = { workspaceId, session: token.value, title: title.trim(), key: crypto.randomUUID() }
    const commandKey = pendingAssetCreate.key
    errorMessage.value = ''
    busy.value = true
    try {
      const created = await api.createAsset(workspaceId, title.trim(), commandKey)
      if (pendingAssetCreate?.key === commandKey) pendingAssetCreate = null
      if (selectedWorkspaceId.value !== workspaceId || requestId !== workspaceRequestSequence) return
      // 目录归类失败不能抹去已成功的创建结果，也不能再次提交创建命令。
      let filingError = ''
      if (folderId) {
        try {
          await api.moveAssets(workspaceId, [created.id], folderId)
        } catch (cause) {
          filingError = '草稿已创建，归类未确认，请在全部内容中核对。' + errorMessageOf(cause)
        }
        if (selectedWorkspaceId.value !== workspaceId || requestId !== workspaceRequestSequence) return
      }
      await loadWorkspace()
      if (filingError && selectedWorkspaceId.value === workspaceId && !errorMessage.value) errorMessage.value = filingError
      return created
    } catch (error) {
      if (selectedWorkspaceId.value === workspaceId && requestId === workspaceRequestSequence) errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.createAssetFailed)
    } finally {
      busy.value = false
    }
  }

  /** 加载当前选中资产的关联文件；未选择资产时清空文件列表。 */
  async function loadAssetFiles(assetId: string) {
    const workspaceId = selectedWorkspaceId.value
    clearAssetFiles()
    if (!workspaceId || !assetId || !can('FILE_READ')) {
      return
    }
    const requestId = assetFileRequestSequence
    try {
      const result = await api.listAssetFiles(workspaceId, assetId, 0, 50)
      if (!isCurrentAssetFileContext(workspaceId, assetId, requestId)) return
      assetFiles.value = result.items
      assetFilePage.value = result.page
      assetFilesHasMore.value = result.hasMore
    } catch (error) {
      if (isCurrentAssetFileContext(workspaceId, assetId, requestId)) {
        assetFilesError.value = errorMessageOf(error, ERROR_MESSAGES.loadAssetFilesFailed)
      }
    }
  }

  /** 切换当前文件面板选中的资产并刷新文件列表。 */
  async function selectAsset(assetId: string) {
    selectedAssetId.value = assetId
    errorMessage.value = ''
    const operation = beginFileOperation()
    try {
      await loadAssetFiles(assetId)
    } finally {
      finishFileOperation(operation)
    }
  }

  /** 重新加载当前资产文件列表，以获取 Worker 写入的最新安全状态。 */
  async function refreshAssetFiles() {
    if (selectedAssetId.value) {
      await selectAsset(selectedAssetId.value)
    }
  }

  /** 上传登记后只刷新资产选项；切换空间、会话或更新请求后的迟到结果一律丢弃。 */
  async function refreshAssets() {
    const workspaceId = selectedWorkspaceId.value
    const workspaceSequence = workspaceRequestSequence
    const requestId = ++assetListRequestSequence
    if (!workspaceId || !can('ASSET_READ')) return
    const isCurrent = () => workspaceSequence === workspaceRequestSequence && requestId === assetListRequestSequence
    try {
      const result = await api.listAssets(workspaceId, 0, 50)
      if (isCurrent()) assets.value = result.items
    } catch (error) {
      if (isCurrent()) errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadWorkspaceFailed)
    }
  }

  /** 用保存回执更新标题，保留文件与版本编辑状态，并触发当前目录按原条件重新检索。 */
  function assetRenamed(updated: Asset) {
    if (selectedWorkspaceId.value !== updated.workspaceId || !can('ASSET_READ')) return
    assetListRequestSequence++
    if (detailAsset.value?.id === updated.id) detailAsset.value = updated
    assets.value = assets.value.map(asset => asset.id === updated.id ? updated : asset)
  }

  /** 详情读取先校验资产，再加载其文件。离开页面或切换空间时使旧请求失效。 */
  async function openDetail(assetId: string) {
    const requestId = ++detailRequestSequence
    const workspaceId = selectedWorkspaceId.value
    detailAsset.value = null
    detailError.value = ''
    if (!assetId || !workspaceId || !can('ASSET_READ')) {
      if (!workspaceLoading.value && selectedAssetId.value) {
        selectedAssetId.value = ''
        clearAssetFiles()
      }
      return
    }
    selectedAssetId.value = assetId
    clearAssetFiles()
    errorMessage.value = ''
    try {
      const asset = await api.getAsset(workspaceId, assetId)
      if (requestId !== detailRequestSequence) return
      if (asset.workspaceId !== workspaceId || asset.id !== assetId || asset.status === 'WITHDRAWN') {
        detailError.value = '资产已撤回或不可访问'
        return
      }
      detailAsset.value = asset
      await selectAsset(assetId)
    } catch (error) {
      if (requestId === detailRequestSequence) detailError.value = errorMessageOf(error, '无法读取资产详情')
    }
  }

  /** 版本变化后同步目录和详情，保留当前版本面板的输入与选择。 */
  async function refreshAsset() {
    const workspaceId = selectedWorkspaceId.value
    const assetId = selectedAssetId.value
    const sequence = workspaceRequestSequence
    const detailSequence = detailRequestSequence
    if (!workspaceId || !assetId) return
    try {
      const current = await api.getAsset(workspaceId, assetId)
      if (sequence !== workspaceRequestSequence || selectedAssetId.value !== assetId || detailSequence !== detailRequestSequence) return
      if (detailAsset.value && current.status === 'WITHDRAWN') {
        detailAsset.value = null
        detailError.value = '资产已撤回'
        clearAssetFiles()
      } else if (detailAsset.value) detailAsset.value = current
      assets.value = assets.value.map((asset) => asset.id === assetId ? current : asset)
      if (current.status !== 'WITHDRAWN') await loadAssetFiles(assetId)
    } catch (error) {
      if (detailSequence === detailRequestSequence && sequence === workspaceRequestSequence && selectedAssetId.value === assetId) errorMessage.value = errorMessageOf(error)
    }
  }

  /** 上传文件到指定资产，并刷新该资产的文件列表。 */
  async function uploadAssetFile(assetId: string, file: File) {
    const workspaceId = selectedWorkspaceId.value
    const requestId = workspaceRequestSequence
    if (!workspaceId || !can('FILE_WRITE')) return
    errorMessage.value = ''
    const operation = beginFileOperation()
    try {
      await api.uploadAssetFile(workspaceId, assetId, file)
      if (requestId !== workspaceRequestSequence || selectedWorkspaceId.value !== workspaceId || selectedAssetId.value !== assetId) {
        return
      }
      await loadAssetFiles(assetId)
    } catch (error) {
      if (requestId === workspaceRequestSequence && selectedWorkspaceId.value === workspaceId && selectedAssetId.value === assetId) {
        errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.uploadAssetFileFailed)
      }
    } finally {
      finishFileOperation(operation)
    }
  }

  /** 追加加载当前资产的下一页文件，并防止重复项混入列表。 */
  async function loadMoreAssetFiles() {
    const workspaceId = selectedWorkspaceId.value
    const assetId = selectedAssetId.value
    if (!workspaceId || !assetId || !assetFilesHasMore.value) return
    const requestId = assetFileRequestSequence
    const nextPage = assetFilePage.value + 1
    errorMessage.value = ''
    const operation = beginFileOperation()
    try {
      const result = await api.listAssetFiles(workspaceId, assetId, nextPage, 50)
      if (!isCurrentAssetFileContext(workspaceId, assetId, requestId)) {
        return
      }
      const existingIds = new Set(assetFiles.value.map((file) => file.fileId))
      assetFiles.value = [
        ...assetFiles.value,
        ...result.items.filter((file) => !existingIds.has(file.fileId)),
      ]
      assetFilePage.value = result.page
      assetFilesHasMore.value = result.hasMore
    } catch (error) {
      if (isCurrentAssetFileContext(workspaceId, assetId, requestId)) {
        errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadAssetFilesFailed)
      }
    } finally {
      finishFileOperation(operation)
    }
  }

  /** 下载文件内容并交给浏览器保存。 */
  async function downloadAssetFile(file: AssetFile) {
    const workspaceId = selectedWorkspaceId.value
    const requestId = workspaceRequestSequence
    if (!workspaceId || !can('FILE_READ')) return
    errorMessage.value = ''
    const operation = beginFileOperation()
    try {
      const blob = await api.downloadAssetFile(workspaceId, file.fileId)
      if (selectedWorkspaceId.value === workspaceId && requestId === workspaceRequestSequence) saveBlob(blob, file.originalName)
    } catch (error) {
      if (selectedWorkspaceId.value === workspaceId && requestId === workspaceRequestSequence) {
        errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.downloadAssetFileFailed)
      }
    } finally {
      finishFileOperation(operation)
    }
  }

  /** 切换当前工作空间并重新加载其业务数据。 */
  async function switchWorkspace(workspaceId: string) {
    // 显式切换优先于先前的列表刷新，旧查询不得覆盖新空间或提前结束加载。
    workspaceListSequence += 1
    selectedWorkspaceId.value = workspaceId
    persistWorkspace()
    errorMessage.value = ''
    try {
      await loadWorkspace()
    } catch (error) {
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadWorkspaceFailed)
    }
  }

  /** 设置提交后重新读取实际权限，保留当前设置页和其它策略草稿。 */
  async function featuresChanged(updated: Workspace) {
    if (updated.id !== selectedWorkspaceId.value) return
    const sequence = ++workspaceRequestSequence
    workspaces.value = workspaces.value.map(item => item.id === updated.id ? updated : item)
    const current = () => updated.id === selectedWorkspaceId.value && sequence === workspaceRequestSequence
    try {
      const membership = await api.currentMembership(updated.id)
      if (!current()) return
      if (membership.workspaceId !== updated.id) throw new Error('空间成员信息不匹配')
      currentMembership.value = membership
      if (!canOpenPage(page.value)) page.value = 'overview'
    } catch (cause) {
      if (!current()) return
      resetWorkspaceData()
      workspaceLoadFailed.value = true
      errorMessage.value = errorMessageOf(cause)
    }
  }

  /** 显式刷新同时重新读取空间列表与权限，初次列表失败也有恢复出口。 */
  async function refreshWorkspace() {
    if (workspaceLoading.value || busy.value) return
    const requestToken = token.value
    const listRequestId = workspaceListSequence + 1
    errorMessage.value = ''
    workspaceLoading.value = true
    try {
      await refreshWorkspaces()
    } catch (error) {
      if (token.value === requestToken && listRequestId === workspaceListSequence) errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadWorkspaceFailed)
    } finally {
      if (token.value === requestToken && listRequestId === workspaceListSequence) workspaceLoading.value = false
    }
  }

  /** 尽量注销服务端会话，无论网络是否成功都清理本地状态。 */
  async function logout() {
    const pendingLogout = api.logout()
    clearSession()
    try {
      await pendingLogout
    } catch {
      // 服务端不可达时仍必须清理本地会话，避免用户被困在失效登录态。
    }
  }

  /** 切换认证模式，并清除上一次操作的提示。 */
  function setAuthMode(mode: AuthMode) {
    authMode.value = mode
    errorMessage.value = ''
    authNotice.value = ''
  }

  /** 切换主工作区当前页面。 */
  function setPage(nextPage: PageKey) {
    page.value = canOpenPage(nextPage) ? nextPage : 'overview'
  }

  /** 将当前工作空间 ID 持久化，供下次打开页面时恢复。 */
  function persistWorkspace() {
    if (selectedWorkspaceId.value) {
      localStorage.setItem(WORKSPACE_KEY, selectedWorkspaceId.value)
    } else {
      localStorage.removeItem(WORKSPACE_KEY)
    }
  }

  /** 保存并同步登录令牌到 HTTP 客户端。 */
  function setToken(nextToken: string) {
    token.value = nextToken
    client.setToken(nextToken)
    localStorage.setItem(TOKEN_KEY, nextToken)
  }

  /** 清空所有本地会话、工作空间和业务数据状态。 */
  function clearSession() {
    pendingAssetCreate = null
    sessionRecoverable.value = false
    workspaceLoadFailed.value = false
    errorMessage.value = ''
    token.value = ''
    user.value = null
    workspaces.value = []
    selectedWorkspaceId.value = ''
    workspaceRequestSequence += 1
    workspaceListSequence += 1
    resetWorkspaceData()
    workspaceLoading.value = false
    page.value = 'overview'
    client.setToken(null)
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(WORKSPACE_KEY)
  }

  return {
    api,
    token,
    user,
    workspaces,
    selectedWorkspaceId,
    selectedWorkspace,
    assets,
    selectedAssetId,
    detailAsset,
    detailError,
    openDetail,
    assetFiles,
    assetFilesError,
    assetFilesHasMore,
    members,
    auditEvents,
    adminList,
    readAdministration,
    membersDenied,
    auditDenied,
    permissions,
    currentMembership,
    workspaceLoading,
    workspaceLoadFailed,
    sessionRestoring,
    sessionRecoverable,
    memberBusy,
    page,
    authMode,
    authNotice,
    errorMessage,
    busy,
    fileBusy,
    isLoggedIn,
    restoreSession,
    authenticate,
    createWorkspace,
    createAsset,
    addMember,
    updateMember,
    updateMemberAudiences,
    selectAsset,
    refreshAssetFiles,
    refreshAsset,
    refreshAssets,
    assetRenamed,
    uploadAssetFile,
    loadMoreAssetFiles,
    downloadAssetFile,
    switchWorkspace,
    refreshWorkspace,
    featuresChanged,
    logout,
    setAuthMode,
    setPage,
  }
}
