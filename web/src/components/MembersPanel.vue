<script setup lang="ts">
import type { Member } from '../types/api'

const props = defineProps<{
  members: Member[]
  denied: boolean
}>()
</script>

<template>
  <section class="page-section">
    <div class="page-heading">
      <div>
        <h1>成员与权限</h1>
        <p class="muted">当前工作空间的成员和角色。</p>
      </div>
    </div>
    <div class="panel table-panel">
      <table>
        <thead>
          <tr><th>成员</th><th>用户名</th><th>角色</th><th>状态</th></tr>
        </thead>
        <tbody>
          <tr v-for="member in props.members" :key="member.userId">
            <td>{{ member.displayName }}</td>
            <td>{{ member.username }}</td>
            <td>{{ member.roleCode }}</td>
            <td>{{ member.status }}</td>
          </tr>
          <tr v-if="props.denied">
            <td colspan="4" class="empty">当前角色无权查看成员列表</td>
          </tr>
          <tr v-else-if="props.members.length === 0">
            <td colspan="4" class="empty">暂无成员</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
