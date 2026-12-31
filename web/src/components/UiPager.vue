<script setup lang="ts">
import UiIcon from './UiIcon.vue'

/** 以零为起点的接口页码，不推测服务端未提供的总数。 */
const page = defineModel<number>({ required: true })
defineProps<{
  /** 当前页的实际记录数。 */
  count: number
  /** 固定分页大小，用于计算当前区间。 */
  size: number
  /** 服务端确认是否存在后续页。 */
  hasMore: boolean
  /** 对当前页再次筛选后无法推算全局序号，仅展示页码。 */
  hideRange?: boolean
}>()
</script>

<template>
  <div role="group" class="pager" aria-label="分页">
    <span v-if="count && !hideRange" class="muted">第 {{ page * size + 1 }} – {{ page * size + count }} 项</span>
    <button class="secondary" type="button" aria-label="上一页" :disabled="!page" @click="page--"><UiIcon name="back" /></button>
    <span aria-current="page" aria-live="polite" aria-atomic="true">第 {{ page + 1 }} 页</span>
    <button class="secondary" type="button" aria-label="下一页" :disabled="!hasMore" @click="page++"><UiIcon name="arrow" /></button>
  </div>
</template>

<style scoped>
.pager { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding-top: 16px; font-size: 13px; font-variant-numeric: tabular-nums; }
.muted { margin-right: auto; }
.secondary { padding: 7px 9px; }
@media (max-width: 480px) {
  .pager { gap: 8px; }
  .muted { width: 100%; }
}
</style>
