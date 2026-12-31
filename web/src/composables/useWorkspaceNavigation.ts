import { computed, ref, watch } from 'vue'
import type { Router } from 'vue-router'
import type { PageKey, WorkspaceOptions } from '../types/api'
import type { usePlatform } from './usePlatform'

/** 将地址映射到已授权的工作空间，刷新、登录回跳和浏览器历史共用这一入口。 */
export function useWorkspaceNavigation(platform: ReturnType<typeof usePlatform>, router: Router) {
  const { selectedWorkspaceId, isLoggedIn, workspaceLoading, workspaceLoadFailed, busy, sessionRestoring, page } = platform
  const route = router.currentRoute
  const creatingWorkspace = ref(false)
  // 首次恢复先用地址作为候选值，refreshWorkspaces 会在成员空间列表中校验后才读取业务数据。
  const initialWorkspace = route.value.params.workspaceId
  if (!isLoggedIn.value && typeof initialWorkspace === 'string') selectedWorkspaceId.value = initialWorkspace

  /** 菜单只改变地址，统一在路由变化后进行权限判断。 */
  function navigate(name: PageKey, workspaceId = selectedWorkspaceId.value) {
    return workspaceId ? router.push({ name, params: { workspaceId } }) : router.push('/')
  }

  /** 从列表、上传或计划打开同一个资产地址。 */
  function openAsset(assetId: string) {
    if (!assetId) return navigate('assets')
    return router.push({ name: 'asset-detail', params: { workspaceId: selectedWorkspaceId.value, assetId } })
  }

  /** 工作台、看板和新建成功后的跳转共用同一制作单地址。 */
  function openOrder(orderId: string) {
    if (!orderId) return navigate('work-orders')
    return router.push({ name: 'order-detail', params: { workspaceId: selectedWorkspaceId.value, orderId } })
  }

  /** 先校验空间与读取权限，具体任务是否可读由详情接口判定。 */
  const orderId = computed(() => {
    const { params } = route.value
    return page.value === 'work-orders' && params.workspaceId === selectedWorkspaceId.value
      && !workspaceLoading.value && platform.permissions.value.includes('WORK_ORDER_READ')
      ? String(params.orderId ?? '') : ''
  })

  /** 新空间创建成功后以新选择为准，避免恢复到创建前的地址。 */
  async function createWorkspace(name: string, options?: WorkspaceOptions) {
    const previous = selectedWorkspaceId.value
    creatingWorkspace.value = true
    try {
      await platform.createWorkspace(name, options)
      if (isLoggedIn.value && selectedWorkspaceId.value !== previous) await navigate('overview')
    } finally {
      creatingWorkspace.value = false
    }
  }

  /** 接受邀请后仅进入重新确认可见的空间，迟到的响应不覆盖主动导航。 */
  async function enterJoinedWorkspace(workspaceId: string) {
    const origin = route.value
    const account = platform.user.value?.id
    await platform.refreshWorkspace()
    if (origin === route.value && isLoggedIn.value && account === platform.user.value?.id && !workspaceLoadFailed.value
      && platform.workspaces.value.some(item => item.id === workspaceId)) await navigate('overview', workspaceId)
  }

  /** 新建成功后直接进入文件登记，迟到的响应不覆盖主动离开的页面。 */
  async function createAsset(title: string, folderId?: string) {
    const origin = route.value
    const asset = await platform.createAsset(title, folderId)
    if (asset && origin === route.value && asset.workspaceId === selectedWorkspaceId.value) await openAsset(asset.id)
  }

  watch(isLoggedIn, loggedIn => {
    if (!loggedIn) void router.replace('/')
  })

  // 等待会话和权限恢复后再处理深链接，避免给未加入的空间发送业务请求。
  watch([route, isLoggedIn, workspaceLoading, workspaceLoadFailed, sessionRestoring, busy, creatingWorkspace], () => {
    if (creatingWorkspace.value || !isLoggedIn.value || sessionRestoring.value || busy.value || workspaceLoading.value) return
    const target = route.value
    const workspaceId = selectedWorkspaceId.value
    const requested = String(target.params.workspaceId ?? '')
    if (requested && requested !== workspaceId && platform.workspaces.value.some(item => item.id === requested)) {
      void platform.switchWorkspace(requested)
      return
    }
    if (workspaceLoadFailed.value) return
    // 分享链接不授予访问权，拒绝时不向陌生空间发送详情请求。
    if (target.name === 'asset-detail' && (requested !== workspaceId || !platform.permissions.value.includes('ASSET_READ'))) {
      platform.errorMessage.value = '此资产链接暂不可访问，请确认已登录正确账号，并联系空间管理员核对权限。'
    }
    if (!workspaceId) {
      if (target.path !== '/') void router.replace('/')
      return
    }
    const next = requested === workspaceId ? target.meta.page as PageKey : 'overview'
    platform.setPage(next)
    if (requested !== workspaceId || page.value !== next) {
      void router.replace({ name: 'overview', params: { workspaceId } })
    }
  }, { immediate: true })

  /** 详情仅在目标空间的资产权限就绪后加载。 */
  const detailId = computed(() => {
    const { params } = route.value
    return page.value === 'assets' && params.workspaceId === selectedWorkspaceId.value
      && !workspaceLoading.value && platform.permissions.value.includes('ASSET_READ')
      ? String(params.assetId ?? '') : ''
  })
  watch(detailId, id => { void platform.openDetail(id) }, { immediate: true })
  return { navigate, enterJoinedWorkspace, openAsset, detailId, openOrder, orderId, createWorkspace, createAsset }
}
