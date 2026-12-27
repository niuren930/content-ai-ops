<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'

/** 浏览器连通性仅作提示，不据此承诺服务可用，也不拦截退出或自动补发业务命令。 */
const offline = ref(!navigator.onLine)
/** 只在经历断网后提示网络恢复，避免首次进入时产生多余播报。 */
const reconnected = ref(false)

/** 响应浏览器事件并保持当前表单，网络恢复后由用户核对业务状态。 */
function updateConnection() {
  const wasOffline = offline.value
  offline.value = !navigator.onLine
  reconnected.value = !offline.value && (wasOffline || reconnected.value)
}

onMounted(() => {
  window.addEventListener('online', updateConnection)
  window.addEventListener('offline', updateConnection)
  updateConnection()
})
onBeforeUnmount(() => {
  window.removeEventListener('online', updateConnection)
  window.removeEventListener('offline', updateConnection)
})
</script>

<template>
  <div v-if="offline || reconnected" class="notice connection-notice" role="status">
    <span v-if="offline">当前处于离线状态，当前页面输入暂时保留。网络恢复后请先重新读取状态，核对已提交操作的结果。</span>
    <span v-else>网络连接已恢复，请重新读取当前状态。未完成的操作需要核对后手动提交。</span>
    <button v-if="!offline" class="secondary" type="button" @click="reconnected = false">关闭网络提示</button>
  </div>
</template>
