import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import type { Asset } from '../types/api'

/** 发布状态与是否有修订草稿无关，以资产的正式版本指针为准。 */
export const publicationLabels = {
  PENDING: '草稿',
  PUBLISHED: '已有正式版本',
  WITHDRAWN: '资产已撤回',
} as const

/** 与服务端的三种筛选条件对齐，优先展示撤回状态。 */
export function publicationOf(asset: Asset) {
  return asset.status === 'WITHDRAWN' ? 'WITHDRAWN' : asset.currentVersionId ? 'PUBLISHED' : 'PENDING'
}

/** 目录分页独立于上传、计划等模块的资产选项。未连接接口时仅展示传入集合。 */
export function useAssetCatalog(props: {
  /** 工作空间的接口客户端。 */
  api?: PlatformApi
  /** 目录查询必须携带的空间标识。 */
  workspaceId?: string
  /** 工作空间最近的资产，变化时同步更新目录。 */
  assets: Asset[]
  /** 详情打开期间暂停目录请求。 */
  selectedAssetId: string
  /** 从其他页面提交的空间内标题搜索，仅在进入目录时接收。 */
  initialQuery?: string
}) {
  const query = ref(props.initialQuery ?? '')
  const filter = ref('')
  /** 空值为全部内容，两个固定入口之外的标识来自本人目录。 */
  const scope = ref('')
  const sort = ref<'NEWEST' | 'OLDEST' | 'TITLE'>('NEWEST')
  const page = ref(0)
  const size = 12
  const results = ref<Asset[]>([])
  const hasMore = ref(false)
  const loading = ref(false)
  const error = ref('')
  const retry = ref(0)
  const publication = computed(() => (Object.keys(publicationLabels) as Array<keyof typeof publicationLabels>)
    .find(key => publicationLabels[key] === filter.value))
  const keyword = computed(() => query.value.trim())
  const items = computed(() => {
    if (props.api) return results.value
    const matches = props.assets.filter(asset => (!filter.value || publicationOf(asset) === publication.value)
      && asset.title.toLocaleLowerCase().includes(keyword.value.toLocaleLowerCase()))
    if (sort.value === 'TITLE') return matches.sort((a, b) => a.title.localeCompare(b.title))
    return sort.value === 'OLDEST' ? matches.reverse() : matches
  })

  watch([keyword, filter, sort, scope, () => props.workspaceId], () => { page.value = 0 }, { flush: 'sync' })
  watch([keyword, filter, sort, scope, page, retry, () => props.workspaceId, () => props.assets, () => props.selectedAssetId],
    (values, previous, onCleanup) => {
      const { api, workspaceId } = props
      if (!api || !workspaceId || props.selectedAssetId) return
      let active = true
      loading.value = true
      error.value = ''
      /** 仅对连续输入防抖，翻页、切换状态和失败重试立即读取。 */
      async function read() {
        if (!api || !workspaceId) return
        try {
          const result = await api.listAssets(workspaceId, page.value, size, {
            ...(scope.value === 'mine' ? { mine: true } : scope.value === 'unfiled' ? { unfiled: true }
              : scope.value ? { folderId: scope.value } : {}),
            title: keyword.value, publication: publication.value, sort: sort.value,
          })
          if (!active) return
          if (page.value > 0 && !result.items.length) {
            page.value--
            return
          }
          results.value = result.items
          hasMore.value = result.hasMore
        } catch (reason) {
          if (active) error.value = errorMessageOf(reason, '资产列表读取失败')
        } finally {
          if (active) loading.value = false
        }
      }
      const delay = values[0] && values[0] !== previous[0] ? setTimeout(read, 260) : undefined
      if (!delay) void read()
      onCleanup(() => {
        active = false
        clearTimeout(delay)
      })
    }, { immediate: true })

  /** 清空搜索和状态，保留用户选择的排序方式。 */
  function clearFilters() {
    query.value = ''
    filter.value = ''
  }

  return { query, filter, scope, sort, items, page, size, hasMore, loading, error, retry, clearFilters }
}
