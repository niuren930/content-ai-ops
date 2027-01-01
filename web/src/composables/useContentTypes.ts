import { computed, inject, provide, ref, watch, type InjectionKey } from 'vue'
import type { ContentTypeRule } from '../types/api'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'

/** 同一个工作空间下的类型选择、配置和业务表单共用目录，切换时丢弃旧结果。 */
function catalog(api: () => PlatformApi | undefined, space: () => string, user: () => string | undefined) {
  /** 模块只缓存代码和配置，不缓存业务值。 */
  const rules = ref<ContentTypeRule[]>([])
  /** 刷新过程中避免将已注册的类型当成自由类型。 */
  const loading = ref(false)
  /** 目录失败独立于版本详情显示。 */
  const error = ref('')
  /** 异步请求按代次隔离，避免刷新或切换时结果倒灌。 */
  let generation = 0
  /** 返回服务端的最新配置，失败时不自动提交写入。 */
  async function reload() {
    const client = api()
    const workspace = space()
    const current = ++generation
    error.value = ''
    loading.value = false
    if (!client?.contentTypes || !workspace || !user()) return
    loading.value = true
    try {
      const result = await client.contentTypes(workspace)
      if (current === generation) rules.value = result
    } catch (cause) {
      if (current === generation) error.value = errorMessageOf(cause, '读取资料类型失败')
    } finally {
      if (current === generation) loading.value = false
    }
  }
  watch([api, space, user], () => {
    rules.value = []
    void reload()
  }, { immediate: true, flush: 'sync' })
  /** 保存成功后只替换同空间、同编码的本地副本。 */
  function saved(workspace: string, rule: ContentTypeRule) {
    if (space() !== workspace) return
    generation++
    loading.value = false
    rules.value = [...rules.value.filter(item => item.code !== rule.code), rule].sort((a, b) => a.code.localeCompare(b.code))
  }
  return { rules, loading, error, reload, saved }
}

/** 仅在当前工作台组件树内共享。 */
export const contentCatalogKey: InjectionKey<ReturnType<typeof catalog>> = Symbol('content-catalog')

/** 在工作台入口绑定会话和工作空间。 */
export function provideContentTypes(...args: Parameters<typeof catalog>) {
  const value = catalog(...args)
  provide(contentCatalogKey, value)
  return value
}

/** 未配置的编码继续使用通用文本输入。 */
export function useContentType(code: () => string) {
  const directory = inject(contentCatalogKey, null)
  return computed(() => directory?.rules.value.find(rule => rule.code === code().trim()))
}
