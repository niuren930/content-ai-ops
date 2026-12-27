<script setup lang="ts">
import { ref } from 'vue'

const props = defineProps<{
  assetCount: number | null
  memberCount: number | null
  auditCount: number | null
  busy: boolean
}>()

const emit = defineEmits<{
  (event: 'createWorkspace', name: string): void
}>()

const workspaceName = ref('')

/** 校验后提交空间名称，网络或业务失败时保留原输入，成功切换空间后重建面板。 */
function submitWorkspace() {
  if (props.busy) return
  const name = workspaceName.value.trim()
  if (!name) return
  emit('createWorkspace', name)
}
</script>

<template>
  <section class="page-section">
    <div class="page-heading">
      <div>
        <h1>工作台</h1>
        <p class="muted">查看当前工作空间的基础运营状态。</p>
      </div>
    </div>
    <div class="metric-grid">
      <article><span>当前已加载资产</span><strong>{{ props.assetCount ?? '未授权' }}</strong></article>
      <article><span>当前已加载成员</span><strong>{{ props.memberCount ?? '未授权' }}</strong></article>
      <article><span>最近已加载审计事件</span><strong>{{ props.auditCount ?? '未授权' }}</strong></article>
    </div>
    <div class="panel">
      <div class="panel-heading"><h3>快速创建工作空间</h3></div>
      <div class="inline-form">
        <input v-model="workspaceName" placeholder="例如：数学教研组" aria-label="工作空间名称" :disabled="props.busy" @keyup.enter="submitWorkspace" />
        <button class="primary" type="button" :disabled="props.busy" @click="submitWorkspace">创建</button>
      </div>
    </div>
  </section>
</template>
