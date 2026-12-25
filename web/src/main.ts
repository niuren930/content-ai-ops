import { computed, createApp, ref } from 'vue'
import './style.css'

type User = { id: string; username: string; displayName: string; status: string }
type Workspace = { id: string; name: string; timezone: string; createdAt: string }
type Asset = { id: string; workspaceId: string; title: string; status: string; createdAt: string }
type Member = { workspaceId: string; userId: string; username: string; displayName: string; roleCode: string; status: string }
type AuditEvent = { id: string; action: string; outcome: string; subject: string; objectType: string; createdAt: string; requestId: string }

const App = {
  setup() {
    const token = ref(localStorage.getItem('content-ai-ops.token') || '')
    const user = ref<User | null>(null)
    const workspaces = ref<Workspace[]>([])
    const selectedWorkspaceId = ref(localStorage.getItem('content-ai-ops.workspace') || '')
    const assets = ref<Asset[]>([])
    const members = ref<Member[]>([])
    const auditEvents = ref<AuditEvent[]>([])
    const page = ref('overview')
    const authMode = ref<'login' | 'register'>('login')
    const errorMessage = ref('')
    const busy = ref(false)
    const username = ref('')
    const password = ref('')
    const displayName = ref('')
    const newWorkspaceName = ref('')
    const newAssetTitle = ref('')

    const selectedWorkspace = computed(() => workspaces.value.find(item => item.id === selectedWorkspaceId.value) || null)
    const isLoggedIn = computed(() => Boolean(token.value && user.value))

    // 统一附加 Sa-Token 和当前工作空间请求头，并将后端问题转换成可读错误。
    async function api(path: string, options: RequestInit = {}) {
      const headers = new Headers(options.headers || {})
      headers.set('Content-Type', 'application/json')
      if (token.value) headers.set('satoken', token.value)
      if (selectedWorkspaceId.value) headers.set('X-Workspace-Id', selectedWorkspaceId.value)
      const response = await fetch(path, { ...options, headers })
      if (!response.ok) {
        const body = await response.json().catch(() => ({}))
        throw new Error(body.detail || body.title || `请求失败（${response.status}）`)
      }
      if (response.status === 204) return null
      const body = await response.json()
      return Object.prototype.hasOwnProperty.call(body, 'data') ? body.data : body
    }

    // 执行登录或注册，并在登录成功后加载工作空间上下文。
    async function authenticate() {
      errorMessage.value = ''
      busy.value = true
      try {
        const path = authMode.value === 'login' ? '/api/v1/auth/login' : '/api/v1/auth/register'
        const body = authMode.value === 'login'
          ? { username: username.value, password: password.value }
          : { username: username.value, password: password.value, displayName: displayName.value }
        const result = await api(path, { method: 'POST', body: JSON.stringify(body) })
        if (authMode.value === 'register') {
          authMode.value = 'login'
          errorMessage.value = '注册成功，请登录。'
          return
        }
        token.value = result.token
        user.value = result.user
        localStorage.setItem('content-ai-ops.token', token.value)
        await refreshWorkspaces()
      } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : '操作失败'
      } finally {
        busy.value = false
      }
    }

    // 刷新当前用户可访问的工作空间，并恢复上次选择的空间。
    async function refreshWorkspaces() {
      workspaces.value = await api('/api/v1/workspaces')
      if (!workspaces.value.some(item => item.id === selectedWorkspaceId.value)) {
        selectedWorkspaceId.value = workspaces.value[0]?.id || ''
      }
      if (selectedWorkspaceId.value) {
        localStorage.setItem('content-ai-ops.workspace', selectedWorkspaceId.value)
        await loadWorkspace()
      }
    }

    // 并行读取当前空间的资产、成员和审计数据。
    async function loadWorkspace() {
      if (!selectedWorkspaceId.value) return
      const [assetData, memberData, auditData] = await Promise.all([
        api('/api/v1/assets'),
        api(`/api/v1/workspaces/${selectedWorkspaceId.value}/members`).catch(() => []),
        api(`/api/v1/workspaces/${selectedWorkspaceId.value}/audit`).catch(() => []),
      ])
      assets.value = assetData
      members.value = memberData
      auditEvents.value = auditData
    }

    // 创建工作空间后重新加载空间列表和默认工作台数据。
    async function createWorkspace() {
      if (!newWorkspaceName.value.trim()) return
      try {
        await api('/api/v1/workspaces', {
          method: 'POST',
          body: JSON.stringify({ name: newWorkspaceName.value.trim(), timezone: 'Asia/Shanghai' }),
        })
        newWorkspaceName.value = ''
        await refreshWorkspaces()
      } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : '创建工作空间失败'
      }
    }

    // 在当前工作空间创建一条草稿资产。
    async function createAsset() {
      if (!newAssetTitle.value.trim()) return
      try {
        await api('/api/v1/assets', { method: 'POST', body: JSON.stringify({ title: newAssetTitle.value.trim() }) })
        newAssetTitle.value = ''
        await loadWorkspace()
      } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : '创建资产失败'
      }
    }

    // 注销 Sa-Token 会话并清理浏览器中的本地上下文。
    async function logout() {
      await api('/api/v1/auth/logout', { method: 'POST' }).catch(() => undefined)
      token.value = ''
      user.value = null
      workspaces.value = []
      selectedWorkspaceId.value = ''
      localStorage.removeItem('content-ai-ops.token')
      localStorage.removeItem('content-ai-ops.workspace')
    }

    // 切换工作空间并重新读取所有工作空间范围数据。
    async function switchWorkspace() {
      localStorage.setItem('content-ai-ops.workspace', selectedWorkspaceId.value)
      await loadWorkspace()
    }

    if (token.value) {
      api('/api/v1/auth/me').then(async result => {
        user.value = result
        await refreshWorkspaces()
      }).catch(() => logout())
    }

    return {
      user, workspaces, selectedWorkspaceId, selectedWorkspace, assets, members, auditEvents,
      page, authMode, errorMessage, busy, username, password, displayName, newWorkspaceName, newAssetTitle,
      isLoggedIn, authenticate, createWorkspace, createAsset, logout, switchWorkspace,
    }
  },
  template: `
    <div v-if="!isLoggedIn" class="auth-page">
      <section class="auth-card">
        <div class="brand-mark">CA</div>
        <p class="eyebrow">CONTENT AI OPS</p>
        <h1>内容资产运营平台</h1>
        <p class="muted">管理工作空间、内容资产、版本和运营记录。</p>
        <div class="auth-tabs">
          <button :class="{ active: authMode === 'login' }" @click="authMode = 'login'">登录</button>
          <button :class="{ active: authMode === 'register' }" @click="authMode = 'register'">注册</button>
        </div>
        <form @submit.prevent="authenticate" class="form-stack">
          <label>用户名<input v-model="username" autocomplete="username" required /></label>
          <label v-if="authMode === 'register'">显示名称<input v-model="displayName" required /></label>
          <label>密码<input v-model="password" type="password" autocomplete="current-password" minlength="8" required /></label>
          <p v-if="errorMessage" class="notice">{{ errorMessage }}</p>
          <button class="primary" :disabled="busy">{{ busy ? '处理中…' : authMode === 'login' ? '登录' : '创建账号' }}</button>
        </form>
      </section>
    </div>

    <div v-else class="app-shell">
      <aside class="sidebar">
        <div class="brand"><span class="brand-mark small">CA</span><strong>Content AI Ops</strong></div>
        <div class="workspace-picker">
          <span>当前工作空间</span>
          <select v-model="selectedWorkspaceId" @change="switchWorkspace">
            <option value="" disabled>请选择工作空间</option>
            <option v-for="item in workspaces" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </div>
        <nav>
          <button :class="{ current: page === 'overview' }" @click="page = 'overview'">概览</button>
          <button :class="{ current: page === 'assets' }" @click="page = 'assets'">内容资产</button>
          <button :class="{ current: page === 'members' }" @click="page = 'members'">成员与权限</button>
          <button :class="{ current: page === 'audit' }" @click="page = 'audit'">审计记录</button>
        </nav>
        <div class="sidebar-footer"><span>{{ user?.displayName }}</span><button @click="logout">退出登录</button></div>
      </aside>

      <main class="content">
        <header class="topbar"><div><span class="muted">工作空间</span><h2>{{ selectedWorkspace?.name || '尚未创建工作空间' }}</h2></div><span class="user-pill">{{ user?.username }}</span></header>
        <p v-if="errorMessage" class="notice page-notice">{{ errorMessage }}</p>

        <section v-if="page === 'overview'" class="page-section">
          <div class="page-heading"><div><h1>工作台</h1><p class="muted">查看当前工作空间的基础运营状态。</p></div></div>
          <div class="metric-grid"><article><span>资产数量</span><strong>{{ assets.length }}</strong></article><article><span>工作空间成员</span><strong>{{ members.length }}</strong></article><article><span>最近审计事件</span><strong>{{ auditEvents.length }}</strong></article></div>
          <div class="panel"><div class="panel-heading"><h3>快速创建工作空间</h3></div><div class="inline-form"><input v-model="newWorkspaceName" placeholder="例如：数学教研组" @keyup.enter="createWorkspace" /><button class="primary" @click="createWorkspace">创建</button></div></div>
        </section>

        <section v-else-if="page === 'assets'" class="page-section">
          <div class="page-heading"><div><h1>内容资产</h1><p class="muted">D1 先建立带工作空间边界的资产入口。</p></div><div class="inline-form"><input v-model="newAssetTitle" placeholder="资产标题" @keyup.enter="createAsset" /><button class="primary" @click="createAsset">新增资产</button></div></div>
          <div class="panel table-panel"><table><thead><tr><th>标题</th><th>状态</th><th>创建时间</th></tr></thead><tbody><tr v-for="asset in assets" :key="asset.id"><td>{{ asset.title }}</td><td><span class="status-tag">{{ asset.status }}</span></td><td>{{ new Date(asset.createdAt).toLocaleString() }}</td></tr><tr v-if="assets.length === 0"><td colspan="3" class="empty">暂无资产</td></tr></tbody></table></div>
        </section>

        <section v-else-if="page === 'members'" class="page-section"><div class="page-heading"><div><h1>成员与权限</h1><p class="muted">当前工作空间的成员和角色。</p></div></div><div class="panel table-panel"><table><thead><tr><th>成员</th><th>用户名</th><th>角色</th><th>状态</th></tr></thead><tbody><tr v-for="member in members" :key="member.userId"><td>{{ member.displayName }}</td><td>{{ member.username }}</td><td>{{ member.roleCode }}</td><td>{{ member.status }}</td></tr><tr v-if="members.length === 0"><td colspan="4" class="empty">暂无成员或无权查看</td></tr></tbody></table></div></section>

        <section v-else class="page-section"><div class="page-heading"><div><h1>审计记录</h1><p class="muted">记录工作空间内的关键操作和访问结果。</p></div></div><div class="panel table-panel"><table><thead><tr><th>时间</th><th>动作</th><th>对象</th><th>结果</th><th>请求 ID</th></tr></thead><tbody><tr v-for="event in auditEvents" :key="event.id"><td>{{ new Date(event.createdAt).toLocaleString() }}</td><td>{{ event.action }}</td><td>{{ event.objectType }}</td><td><span :class="['status-tag', event.outcome === 'DENIED' ? 'danger' : '']">{{ event.outcome }}</span></td><td class="mono">{{ event.requestId }}</td></tr><tr v-if="auditEvents.length === 0"><td colspan="5" class="empty">暂无审计记录或无权查看</td></tr></tbody></table></div></section>
      </main>
    </div>
  `,
}

createApp(App).mount('#app')

