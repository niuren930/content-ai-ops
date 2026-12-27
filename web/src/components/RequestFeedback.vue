<script setup lang="ts">
/** 统一播报异步请求状态；重读事件只允许调用方接入查询，避免重放写命令。 */
const props = withDefaults(defineProps<{
  /** 当前请求的错误原因及恢复方向，空值不显示错误区域。 */
  error?: string
  /** 已确认的成功结果，与错误分开播报。 */
  notice?: string
  /** 请求进行中时冻结重读按钮。 */
  pending?: boolean
  /** 指定查询动作名称；省略时不提供按钮。 */
  reloadLabel?: string
}>(), { error: '', notice: '', pending: false, reloadLabel: '' })
/** 通知父组件重新查询当前状态，不保存或重放失败操作。 */
const emit = defineEmits<{ (event: 'reload'): void }>()
</script>

<template>
  <div v-if="props.error" class="notice request-feedback">
    <p role="alert">{{ props.error }}</p>
    <button v-if="props.reloadLabel" class="secondary" type="button" :disabled="props.pending" @click="emit('reload')">{{ props.reloadLabel }}</button>
  </div>
  <p v-if="props.notice" class="success-notice" role="status">{{ props.notice }}</p>
</template>
