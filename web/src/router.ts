import { createRouter, createWebHistory, type RouterHistory, type RouteRecordRaw } from 'vue-router'
import WorkspaceShell from './components/WorkspaceShell.vue'
import type { PageKey } from './types/api'

/** 地址只描述用户希望打开的页面，权限仍由当前空间的成员信息决定。 */
const pages: Record<PageKey, string> = {
  overview: 'dashboard',
  assets: 'assets',
  uploads: 'uploads',
  planning: 'planning',
  'work-orders': 'work-orders',
  distribution: 'distribution',
  feedback: 'feedback',
  reports: 'reports',
  members: 'members',
  settings: 'settings',
  audit: 'audit',
}

/** 所有页面复用同一个工作区外壳，切换详情时保留目录筛选和视图选择。 */
export function createWorkspaceRouter(history: RouterHistory = createWebHistory(import.meta.env.BASE_URL)) {
  const base = '/workspaces/:workspaceId([a-zA-Z0-9_-]+)'
  const routes: RouteRecordRaw[] = Object.entries(pages).map(([name, segment]) => ({
    path: `${base}/${segment}`, name, component: WorkspaceShell, meta: { page: name },
  }))
  return createRouter({
    history,
    routes: [
      { path: '/', name: 'home', component: WorkspaceShell },
      ...routes,
      { path: `${base}/work-orders/:orderId([a-zA-Z0-9_-]+)`, name: 'order-detail', component: WorkspaceShell, meta: { page: 'work-orders' } },
      { path: `${base}/assets/:assetId([a-zA-Z0-9_-]+)`, name: 'asset-detail', component: WorkspaceShell, meta: { page: 'assets' } },
      { path: '/:pathMatch(.*)*', redirect: '/' },
    ],
    scrollBehavior: (_to, _from, saved) => saved ?? { top: 0 },
  })
}
