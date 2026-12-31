<script setup lang="ts">
import { ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { Asset } from '../types/api'
import { errorMessageOf } from '../api/feedback'
import AssetPublication from './AssetPublication.vue'
import UiPager from './UiPager.vue'

const props = defineProps<{
  /** 复用授权资产目录，不能查询其他空间。 */
  api: PlatformApi
  /** 当前制作单所在空间。 */
  workspaceId: string
  /** 提交或读取创建依赖期间冻结选择。 */
  disabled: boolean
  /** 受管上传只允许关联草稿，制作单保留原有可修订范围。 */
  draftsOnly?: boolean
}>()
/** 两个入口仅传递用户明确选中的资产标识。 */
const assetId = defineModel<string>({ required: true })
const emit = defineEmits<{ picked: [asset?: Asset] }>()
const title = ref('')
const page = ref(0)
const size = 6
const results = ref<Asset[]>([])
const selected = ref<Asset>()
const hasMore = ref(false)
const loading = ref(false)
const error = ref('')
const retry = ref(0)

watch(title, () => { page.value = 0 }, { flush: 'sync' })
watch([title, page, retry, () => props.workspaceId], ([keyword, index, , workspaceId], previous, onCleanup) => {
  let active = true
  loading.value = true
  error.value = ''
  /** 只接受最近一次标题与页码对应的结果。 */
  async function search() {
    try {
      // 正式版指针与资产自身状态相互独立，有正式版的草稿也允许追加。
      const result = await props.api.listAssets(workspaceId, index, size, { title: keyword.trim() })
      if (!active) return
      results.value = props.draftsOnly
        ? result.items.filter(asset => asset.workspaceId === workspaceId && asset.status === 'DRAFT')
        : result.items
      hasMore.value = result.hasMore
    } catch (cause) {
      if (active) error.value = errorMessageOf(cause)
    } finally {
      if (active) loading.value = false
    }
  }
  const timer = keyword && keyword !== previous[0] ? setTimeout(search, 250) : undefined
  if (!timer) void search()
  onCleanup(() => { active = false; clearTimeout(timer) })
}, { immediate: true })

/** 已撤回的资产不能作为修订目标，同时保留服务端最终校验。 */
function choose(asset?: Asset) {
  if (props.disabled || asset?.status === 'WITHDRAWN' || (props.draftsOnly && asset && asset.status !== 'DRAFT')) return
  assetId.value = asset?.id ?? ''
  selected.value = asset
  emit('picked', asset)
}
</script>

<template>
  <div class="asset-picker">
    <div v-if="selected" class="selected-target">
      <span>{{ draftsOnly ? '目标草稿' : '修订目标' }}&emsp;<strong>{{ selected.title }}</strong> · {{ selected.id.slice(0, 8) }}</span>
      <button type="button" class="quiet" :disabled="disabled" @click="choose()">重新选择</button>
    </div>
    <template v-else>
      <label>{{ draftsOnly ? '搜索草稿' : '修订目标' }}<input v-model="title" type="search" maxlength="512" placeholder="按资产标题搜索" :disabled="disabled" /></label>
      <p v-if="loading" role="status">正在查询资产…</p>
      <p v-else-if="error" role="alert">{{ error }} <button class="quiet" type="button" @click="retry++">重试</button></p>
      <template v-else>
        <p v-if="!results.length" class="muted">{{ draftsOnly ? (hasMore ? '本页没有草稿，请继续翻页或按标题搜索。' : '本页没有匹配的草稿。') : '未找到匹配的资产。' }}</p>
        <button v-for="asset in results" :key="asset.id" class="target" type="button"
          :disabled="disabled || asset.status === 'WITHDRAWN'" @click="choose(asset)">
          <span>{{ asset.title }} <small>{{ asset.id.slice(0, 8) }}</small></span>
          <AssetPublication :asset="asset" />
        </button>
        <UiPager v-if="page || hasMore" v-model="page" :count="results.length" :size="size" :has-more="hasMore" :hide-range="draftsOnly" />
      </template>
    </template>
  </div>
</template>

<style scoped>
.asset-picker { margin: 14px 0; overflow-wrap: anywhere; }
.selected-target, .target { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px; }
.target { border: 0; border-bottom: 1px solid var(--line); background: white; width: 100%; text-align: left; color: inherit; }
.selected-target, .target:hover:enabled { background: var(--soft); }
.target .status-tag, .quiet { flex: none; }
small { color: var(--muted); }
</style>
