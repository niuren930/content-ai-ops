<script setup lang="ts">
import { ref } from 'vue'
import type { Asset } from '../types/api'

const props = defineProps<{
  assets: Asset[]
  busy: boolean
}>()

const emit = defineEmits<{
  (event: 'createAsset', title: string): void
}>()

const title = ref('')

/** 校验资产标题后发出创建事件，并清空输入框。 */
function submitAsset() {
  const value = title.value.trim()
  if (!value) return
  emit('createAsset', value)
  title.value = ''
}
</script>

<template>
  <section class="page-section">
    <div class="page-heading">
      <div>
        <h1>内容资产</h1>
        <p class="muted">D1 先建立带工作空间边界的资产入口。</p>
      </div>
      <div class="inline-form">
        <input v-model="title" placeholder="资产标题" @keyup.enter="submitAsset" />
        <button class="primary" type="button" :disabled="props.busy" @click="submitAsset">新增资产</button>
      </div>
    </div>
    <div class="panel table-panel">
      <table>
        <thead>
          <tr><th>标题</th><th>状态</th><th>创建时间</th></tr>
        </thead>
        <tbody>
          <tr v-for="asset in props.assets" :key="asset.id">
            <td>{{ asset.title }}</td>
            <td><span class="status-tag">{{ asset.status }}</span></td>
            <td>{{ new Date(asset.createdAt).toLocaleString() }}</td>
          </tr>
          <tr v-if="props.assets.length === 0">
            <td colspan="3" class="empty">暂无资产</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
