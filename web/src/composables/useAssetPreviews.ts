import { computed, ref, watch, type Ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetFile, Member } from '../types/api'
import { errorMessageOf } from '../api/feedback'

/** 索引只在当前目录页生效，附件元数据不能代替打开时的服务端授权。 */
export function useAssetPreviews(props: {
  /** 会话关联的读取接口。 */
  api?: PlatformApi
  /** 只接受当前空间内的候选。 */
  workspaceId?: string
  /** 当前成员的有效权限。 */
  member?: Member
  /** 文件权限与内容权限独立。 */
  canReadFiles: boolean
  /** 详情打开时停止读取后台封面。 */
  selectedAssetId: string
}, items: Ref<Asset[]>, pending: Ref<boolean>) {
  /** 按内容标识索引，每份资产至多一个入口。 */
  const covers = ref(new Map<string, AssetFile>())
  /** 缩略图只保留在此页的内存中。 */
  const thumbs = ref(new Map<string, string>())
  const failure = ref('')
  const attempt = ref(0)
  const active = computed(() => !!props.api && props.canReadFiles && props.member?.workspaceId === props.workspaceId
    && props.member?.permissions.includes('FILE_READ') && props.member.permissions.includes('ASSET_READ')
    && !props.selectedAssetId && !pending.value)
  /** 以内容库排序为准，禁止按附件接口返回顺序重排。 */
  const slides = computed(() => items.value.flatMap(item => covers.value.get(item.id) ?? []))
  watch([active, items, () => props.workspaceId, () => props.member, attempt], async ([enabled, rows, workspace], _, invalidate) => {
    const api = props.api
    covers.value = new Map()
    thumbs.value = new Map()
    failure.value = ''
    if (!enabled || !workspace || !api) return
    const ids = rows.filter(row => row.workspaceId === workspace && row.status !== 'WITHDRAWN').map(row => row.id)
    if (!ids.length) return
    const controller = new AbortController()
    const { signal } = controller
    const urls: string[] = []
    invalidate(() => {
      controller.abort()
      for (const url of urls) URL.revokeObjectURL(url)
    })
    try {
      const data = await api.assetPreviews(workspace, ids, signal)
      if (signal.aborted) return
      for (const file of data) {
        if (file.workspaceId === workspace && ids.includes(file.assetId) && file.securityStatus === 'CLEAN'
          && file.lifecycleStatus === 'ACTIVE') covers.value.set(file.assetId, file)
      }
      const queue = slides.value.filter(file => ['image/jpeg', 'image/png'].includes(file.mimeType) && file.sizeBytes <= 64 * 1024 * 1024)
      /** 同一文件的多个可见关联复用小图，最多两路并发，单图失败时保留格式封面。 */
      async function worker(client: PlatformApi) {
        while (queue.length && !signal.aborted) {
          const file = queue.shift()!
          try {
            const blob = await client.previewAssetFile(file.workspaceId, file.assetId, file.fileId, true, signal)
            if (signal.aborted || blob.type !== 'image/jpeg' || !blob.size) continue
            const url = URL.createObjectURL(blob)
            urls.push(url)
            thumbs.value.set(file.fileId, url)
          } catch { /* 单个封面不可用不影响其余内容，也不回退下载原件。 */ }
        }
      }
      const distinct = Array.from(new Map(queue.map(file => [file.fileId, file])).values())
      queue.splice(0, queue.length, ...distinct)
      await Promise.all([worker(api), worker(api)])
    } catch (cause) {
      if (!signal.aborted) failure.value = errorMessageOf(cause, '封面暂不可用，仍可打开内容详情')
    }
  }, { immediate: true })
  return { covers, thumbs, slides, failure, attempt }
}
