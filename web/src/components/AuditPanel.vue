<script setup lang="ts">
import type { AuditEvent } from '../types/api'

const props = defineProps<{
  events: AuditEvent[]
  denied: boolean
}>()
</script>

<template>
  <section class="page-section">
    <div class="page-heading">
      <div>
        <h1>审计记录</h1>
        <p class="muted">记录工作空间内的关键操作和访问结果。</p>
      </div>
    </div>
    <slot />
    <div class="panel table-panel" tabindex="0" role="region" aria-label="审计记录，可横向滚动">
      <table>
        <thead>
          <tr><th>时间</th><th>动作</th><th>对象</th><th>结果</th><th>请求 ID</th><th>链路 ID</th></tr>
        </thead>
        <tbody>
          <tr v-for="event in props.events" :key="event.id">
            <td>{{ new Date(event.createdAt).toLocaleString() }}</td>
            <td>{{ event.action }}</td>
            <td>{{ event.objectType }}</td>
            <td>
              <span :class="['status-tag', event.outcome === 'DENIED' ? 'danger' : '']">
                {{ event.outcome }}
              </span>
            </td>
            <td class="mono">{{ event.requestId }}</td>
            <td class="mono">{{ event.traceId || '—' }}</td>
          </tr>
          <tr v-if="props.denied">
            <td colspan="6" class="empty">当前角色无权查看审计记录</td>
          </tr>
          <tr v-else-if="props.events.length === 0">
            <td colspan="6" class="empty">暂无审计记录</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
