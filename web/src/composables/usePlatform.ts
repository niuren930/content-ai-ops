import { computed, ref } from 'vue'
import { ApiClient, ApiError } from '../api/client'
import { PlatformApi, type LoginPayload } from '../api/platform'
import { ERROR_MESSAGES } from '../constants/messages'
import type {
  Asset,
  AssetFile,
  AuditEvent,
  AuthCredentials,
  AuthMode,
  Member,
  PageKey,
  PageResult,
  User,
  Workspace,
} from '../types/api'

/** 本地持久化使用的会话令牌键名。 */
const TOKEN_KEY = 'content-ai-ops.token'
/** 本地持久化使用的当前工作空间键名。 */
const WORKSPACE_KEY = 'content-ai-ops.workspace'
/** 全局共享的 HTTP 客户端，保证认证状态一致。 */
const client = new ApiClient()
/** 基于统一 HTTP 客户端构建的平台接口集合。 */
const api = new PlatformApi(client)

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

/** 从未知异常中提取可展示的中文提示。 */
function errorMessageOf(error: unknown, fallback: string = ERROR_MESSAGES.operationFailed) {
  return error instanceof Error ? error.message : fallback
}

/** 将可选页面请求转换成“数据 + 是否因权限被拒绝”的结果。 */
async function optionalPage<T>(request: Promise<PageResult<T>>) {
  try {
    return { result: await request, denied: false }
  } catch (error) {
    // 成员和审计接口可能因角色权限返回 403，此时保留页面并展示无权限提示。
    if (error instanceof ApiError && error.status === 403) {
      return { result: null, denied: true }
    }
    throw error
  }
}

/** 创建平台状态与操作集合，供根组件和各业务面板共享。 */
export function usePlatform() {
  // 会话恢复所需的基础状态。
  const token = ref(localStorage.getItem(TOKEN_KEY) ?? '')
  const user = ref<User | null>(null)
  // 工作空间及其当前选择。
  const workspaces = ref<Workspace[]>([])
  const selectedWorkspaceId = ref(localStorage.getItem(WORKSPACE_KEY) ?? '')
  // 当前工作空间下的业务数据与权限拒绝标记。
  const assets = ref<Asset[]>([])
  const selectedAssetId = ref('')
  const assetFiles = ref<AssetFile[]>([])
  const assetFilePage = ref(0)
  const assetFilesHasMore = ref(false)
  const pendingFileOperations = ref(0)
  const members = ref<Member[]>([])
  const auditEvents = ref<AuditEvent[]>([])
  const membersDenied = ref(false)
  const auditDenied = ref(false)
  // 页面导航、认证模式和用户反馈状态。
  const page = ref<PageKey>('overview')
  const authMode = ref<AuthMode>('login')
  const authNotice = ref('')
  const errorMessage = ref('')
  const busy = ref(false)
  const fileBusy = computed(() => pendingFileOperations.value > 0)
  let assetFileRequestSequence = 0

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

  /** 标记一次文件操作进行中，避免多个并发请求相互提前清除忙碌状态。 */
  function beginFileOperation() {
    pendingFileOperations.value += 1
  }

  /** 完成一次文件操作并释放全局文件忙碌状态。 */
  function finishFileOperation() {
    pendingFileOperations.value = Math.max(0, pendingFileOperations.value - 1)
  }

  /** 清空文件列表并使所有旧请求失效，防止切换资产或工作空间后写入过期结果。 */
  function clearAssetFiles() {
    assetFileRequestSequence += 1
    assetFiles.value = []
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
    if (!token.value) return
    try {
      user.value = await api.me()
      await refreshWorkspaces()
    } catch {
      clearSession()
    }
  }

  /** 执行注册或登录，并在登录成功后加载工作空间上下文。 */
  async function authenticate(payload: AuthCredentials) {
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
    const result = await api.listWorkspaces(0, 100)
    workspaces.value = result.items
    if (!workspaces.value.some((item) => item.id === selectedWorkspaceId.value)) {
      selectedWorkspaceId.value = workspaces.value[0]?.id ?? ''
    }
    persistWorkspace()
    await loadWorkspace()
  }

  /** 并行加载当前工作空间的资产、成员和审计数据。 */
  async function loadWorkspace() {
    const workspaceId = selectedWorkspaceId.value
    if (!workspaceId) {
      assets.value = []
      selectedAssetId.value = ''
      clearAssetFiles()
      members.value = []
      auditEvents.value = []
      membersDenied.value = false
      auditDenied.value = false
      return
    }

    clearAssetFiles()
    const [assetPage, memberPage, auditPage] = await Promise.all([
      api.listAssets(workspaceId, 0, 50),
      optionalPage(api.listMembers(workspaceId, 0, 50)),
      optionalPage(api.listAudit(workspaceId, 0, 50)),
    ])
    if (selectedWorkspaceId.value !== workspaceId) {
      return
    }
    assets.value = assetPage.items
    if (!assets.value.some((item) => item.id === selectedAssetId.value)) {
      selectedAssetId.value = assets.value[0]?.id ?? ''
    }
    members.value = memberPage.result?.items ?? []
    auditEvents.value = auditPage.result?.items ?? []
    membersDenied.value = memberPage.denied
    auditDenied.value = auditPage.denied
    await loadAssetFiles(selectedAssetId.value)
  }

  /** 创建工作空间后切换到新空间并刷新数据。 */
  async function createWorkspace(name: string) {
    errorMessage.value = ''
    busy.value = true
    try {
      const workspace = await api.createWorkspace(name.trim(), 'Asia/Shanghai')
      selectedWorkspaceId.value = workspace.id
      persistWorkspace()
      await refreshWorkspaces()
    } catch (error) {
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.createWorkspaceFailed)
    } finally {
      busy.value = false
    }
  }

  /** 在当前工作空间创建资产并刷新工作台数据。 */
  async function createAsset(title: string) {
    if (!selectedWorkspaceId.value) return
    errorMessage.value = ''
    busy.value = true
    try {
      await api.createAsset(selectedWorkspaceId.value, title.trim())
      await loadWorkspace()
    } catch (error) {
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.createAssetFailed)
    } finally {
      busy.value = false
    }
  }

  /** 加载当前选中资产的关联文件；未选择资产时清空文件列表。 */
  async function loadAssetFiles(assetId: string) {
    const workspaceId = selectedWorkspaceId.value
    clearAssetFiles()
    if (!workspaceId || !assetId) {
      return
    }
    const requestId = assetFileRequestSequence
    const result = await api.listAssetFiles(workspaceId, assetId, 0, 50)
    if (!isCurrentAssetFileContext(workspaceId, assetId, requestId)) {
      return
    }
    assetFiles.value = result.items
    assetFilePage.value = result.page
    assetFilesHasMore.value = result.hasMore
  }

  /** 切换当前文件面板选中的资产并刷新文件列表。 */
  async function selectAsset(assetId: string) {
    selectedAssetId.value = assetId
    errorMessage.value = ''
    beginFileOperation()
    try {
      await loadAssetFiles(assetId)
    } catch (error) {
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadAssetFilesFailed)
    } finally {
      finishFileOperation()
    }
  }

  /** 重新加载当前资产文件列表，以获取 Worker 写入的最新安全状态。 */
  async function refreshAssetFiles() {
    if (selectedAssetId.value) {
      await selectAsset(selectedAssetId.value)
    }
  }

  /** 上传文件到指定资产，并刷新该资产的文件列表。 */
  async function uploadAssetFile(assetId: string, file: File) {
    const workspaceId = selectedWorkspaceId.value
    if (!workspaceId) return
    errorMessage.value = ''
    beginFileOperation()
    try {
      await api.uploadAssetFile(workspaceId, assetId, file)
      if (selectedWorkspaceId.value !== workspaceId || selectedAssetId.value !== assetId) {
        return
      }
      await loadAssetFiles(assetId)
    } catch (error) {
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.uploadAssetFileFailed)
    } finally {
      finishFileOperation()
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
    beginFileOperation()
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
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadAssetFilesFailed)
    } finally {
      finishFileOperation()
    }
  }

  /** 下载文件内容并交给浏览器保存。 */
  async function downloadAssetFile(file: AssetFile) {
    const workspaceId = selectedWorkspaceId.value
    if (!workspaceId) return
    errorMessage.value = ''
    beginFileOperation()
    try {
      const blob = await api.downloadAssetFile(workspaceId, file.fileId)
      saveBlob(blob, file.originalName)
    } catch (error) {
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.downloadAssetFileFailed)
    } finally {
      finishFileOperation()
    }
  }

  /** 切换当前工作空间并重新加载其业务数据。 */
  async function switchWorkspace(workspaceId: string) {
    selectedWorkspaceId.value = workspaceId
    persistWorkspace()
    errorMessage.value = ''
    try {
      await loadWorkspace()
    } catch (error) {
      errorMessage.value = errorMessageOf(error, ERROR_MESSAGES.loadWorkspaceFailed)
    }
  }

  /** 尽量注销服务端会话，无论网络是否成功都清理本地状态。 */
  async function logout() {
    try {
      await api.logout()
    } catch {
      // 服务端不可达时仍必须清理本地会话，避免用户被困在失效登录态。
    } finally {
      clearSession()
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
    page.value = nextPage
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
    token.value = ''
    user.value = null
    workspaces.value = []
    selectedWorkspaceId.value = ''
    assets.value = []
    selectedAssetId.value = ''
    clearAssetFiles()
    members.value = []
    auditEvents.value = []
    client.setToken(null)
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(WORKSPACE_KEY)
  }

  return {
    token,
    user,
    workspaces,
    selectedWorkspaceId,
    selectedWorkspace,
    assets,
    selectedAssetId,
    assetFiles,
    assetFilesHasMore,
    members,
    auditEvents,
    membersDenied,
    auditDenied,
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
    selectAsset,
    refreshAssetFiles,
    uploadAssetFile,
    loadMoreAssetFiles,
    downloadAssetFile,
    switchWorkspace,
    logout,
    setAuthMode,
    setPage,
  }
}
