import { computed, ref } from 'vue'
import { ApiClient, ApiError } from '../api/client'
import { PlatformApi, type LoginPayload } from '../api/platform'
import type {
  Asset,
  AuditEvent,
  AuthCredentials,
  AuthMode,
  Member,
  PageKey,
  PageResult,
  User,
  Workspace,
} from '../types/api'

const TOKEN_KEY = 'content-ai-ops.token'
const WORKSPACE_KEY = 'content-ai-ops.workspace'
const client = new ApiClient()
const api = new PlatformApi(client)

function errorMessageOf(error: unknown, fallback = '操作失败') {
  return error instanceof Error ? error.message : fallback
}

async function optionalPage<T>(request: Promise<PageResult<T>>) {
  try {
    return { result: await request, denied: false }
  } catch (error) {
    if (error instanceof ApiError && error.status === 403) {
      return { result: null, denied: true }
    }
    throw error
  }
}

export function usePlatform() {
  const token = ref(localStorage.getItem(TOKEN_KEY) ?? '')
  const user = ref<User | null>(null)
  const workspaces = ref<Workspace[]>([])
  const selectedWorkspaceId = ref(localStorage.getItem(WORKSPACE_KEY) ?? '')
  const assets = ref<Asset[]>([])
  const members = ref<Member[]>([])
  const auditEvents = ref<AuditEvent[]>([])
  const membersDenied = ref(false)
  const auditDenied = ref(false)
  const page = ref<PageKey>('overview')
  const authMode = ref<AuthMode>('login')
  const authNotice = ref('')
  const errorMessage = ref('')
  const busy = ref(false)

  if (token.value) {
    client.setToken(token.value)
  }
  client.setUnauthorizedHandler(() => clearSession())

  const selectedWorkspace = computed(
    () => workspaces.value.find((item) => item.id === selectedWorkspaceId.value) ?? null,
  )
  const isLoggedIn = computed(() => Boolean(token.value && user.value))

  async function restoreSession() {
    if (!token.value) return
    try {
      user.value = await api.me()
      await refreshWorkspaces()
    } catch {
      clearSession()
    }
  }

  async function authenticate(payload: AuthCredentials) {
    authNotice.value = ''
    errorMessage.value = ''
    busy.value = true
    try {
      if (payload.mode === 'register') {
        await api.register({
          username: payload.username,
          password: payload.password,
          displayName: payload.displayName,
        })
        authMode.value = 'login'
        authNotice.value = '注册成功，请登录。'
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
      errorMessage.value = errorMessageOf(error, payload.mode === 'register' ? '注册失败' : '登录失败')
    } finally {
      busy.value = false
    }
  }

  async function refreshWorkspaces() {
    const result = await api.listWorkspaces(0, 100)
    workspaces.value = result.items
    if (!workspaces.value.some((item) => item.id === selectedWorkspaceId.value)) {
      selectedWorkspaceId.value = workspaces.value[0]?.id ?? ''
    }
    persistWorkspace()
    await loadWorkspace()
  }

  async function loadWorkspace() {
    const workspaceId = selectedWorkspaceId.value
    if (!workspaceId) {
      assets.value = []
      members.value = []
      auditEvents.value = []
      membersDenied.value = false
      auditDenied.value = false
      return
    }

    const [assetPage, memberPage, auditPage] = await Promise.all([
      api.listAssets(workspaceId, 0, 50),
      optionalPage(api.listMembers(workspaceId, 0, 50)),
      optionalPage(api.listAudit(workspaceId, 0, 50)),
    ])
    assets.value = assetPage.items
    members.value = memberPage.result?.items ?? []
    auditEvents.value = auditPage.result?.items ?? []
    membersDenied.value = memberPage.denied
    auditDenied.value = auditPage.denied
  }

  async function createWorkspace(name: string) {
    errorMessage.value = ''
    busy.value = true
    try {
      const workspace = await api.createWorkspace(name.trim(), 'Asia/Shanghai')
      selectedWorkspaceId.value = workspace.id
      persistWorkspace()
      await refreshWorkspaces()
    } catch (error) {
      errorMessage.value = errorMessageOf(error, '创建工作空间失败')
    } finally {
      busy.value = false
    }
  }

  async function createAsset(title: string) {
    if (!selectedWorkspaceId.value) return
    errorMessage.value = ''
    busy.value = true
    try {
      await api.createAsset(selectedWorkspaceId.value, title.trim())
      await loadWorkspace()
    } catch (error) {
      errorMessage.value = errorMessageOf(error, '创建资产失败')
    } finally {
      busy.value = false
    }
  }

  async function switchWorkspace(workspaceId: string) {
    selectedWorkspaceId.value = workspaceId
    persistWorkspace()
    errorMessage.value = ''
    try {
      await loadWorkspace()
    } catch (error) {
      errorMessage.value = errorMessageOf(error, '加载工作空间失败')
    }
  }

  async function logout() {
    try {
      await api.logout()
    } catch {
      // Local session state must still be cleared if the server is unreachable.
    } finally {
      clearSession()
    }
  }

  function setAuthMode(mode: AuthMode) {
    authMode.value = mode
    errorMessage.value = ''
    authNotice.value = ''
  }

  function setPage(nextPage: PageKey) {
    page.value = nextPage
  }

  function persistWorkspace() {
    if (selectedWorkspaceId.value) {
      localStorage.setItem(WORKSPACE_KEY, selectedWorkspaceId.value)
    } else {
      localStorage.removeItem(WORKSPACE_KEY)
    }
  }

  function setToken(nextToken: string) {
    token.value = nextToken
    client.setToken(nextToken)
    localStorage.setItem(TOKEN_KEY, nextToken)
  }

  function clearSession() {
    token.value = ''
    user.value = null
    workspaces.value = []
    selectedWorkspaceId.value = ''
    assets.value = []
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
    members,
    auditEvents,
    membersDenied,
    auditDenied,
    page,
    authMode,
    authNotice,
    errorMessage,
    busy,
    isLoggedIn,
    restoreSession,
    authenticate,
    createWorkspace,
    createAsset,
    switchWorkspace,
    logout,
    setAuthMode,
    setPage,
  }
}
