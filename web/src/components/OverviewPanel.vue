<script setup lang="ts">
import { ref } from 'vue'

const props = defineProps<{
  assetCount: number
  memberCount: number
  auditCount: number
  busy: boolean
}>()

const emit = defineEmits<{
  (event: 'createWorkspace', name: string): void
}>()

const workspaceName = ref('')

/** 校验工作空间名称后发出创建事件，并清空输入框。 */
function submitWorkspace() {
  const name = workspaceName.value.trim()
  if (!name) return
  emit('createWorkspace', name)
  workspaceName.value = ''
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
      <article><span>资产数量</span><strong>{{ props.assetCount }}</strong></article>
      <article><span>工作空间成员</span><strong>{{ props.memberCount }}</strong></article>
      <article><span>最近审计事件</span><strong>{{ props.auditCount }}</strong></article>
    </div>
    <div class="panel">
      <div class="panel-heading"><h3>快速创建工作空间</h3></div>
      <div class="inline-form">
        <input v-model="workspaceName" placeholder="例如：数学教研组" @keyup.enter="submitWorkspace" />
        <button class="primary" type="button" :disabled="props.busy" @click="submitWorkspace">创建</button>
      </div>
    </div>
  </section>
</template>
