<script setup lang="ts">
import { computed, ref } from 'vue'
import { workspaceTime } from '../api/time'
import type { ReportView } from '../types/reports'
import MetricValue from './MetricValue.vue'
import UiPager from './UiPager.vue'

/** 所有取数与口径已冻结，页面只分页和定位。 */
const props = defineProps<{
  /** 当前授权的预览或历史版本。 */
  view: ReportView
  /** 工作空间显示时区。 */
  timezone: string
}>()
/** 返回原页面时由业务接口再次鉴权。 */
const emit = defineEmits<{ openOrder: [id: string], visit: [target: { page: 'planning' | 'distribution', id: string }] }>()
/** 客户端明细分页不改变任何汇总。 */
const page = ref(0)
/** 每页最多十条。 */
const size = 10
/** 冻结的业务结果。 */
const doc = computed(() => props.view.document)
/** 当前证据页。 */
const rows = computed(() => doc.value.rows.slice(page.value * size, (page.value + 1) * size))
</script>

<template>
  <article class="panel report-document" aria-label="报告内容">
    <header>
      <strong>{{ view.versionNo ? '第 ' + view.versionNo + ' 版' : '待确认预览' }}</strong>
      <span>{{ timezone }}</span>
    </header>
    <h2>{{ doc.title }}</h2>
    <small>数据时间 {{ workspaceTime(doc.observedAt, timezone) }}<template v-if="view.generatedAt"> · 生成时间 {{ workspaceTime(view.generatedAt, timezone) }}</template></small>
    <p>{{ doc.scope }}</p>
    <p v-if="view.warning" class="notice" role="status">{{ view.warning }}</p>
    <div class="metrics"><MetricValue v-for="item in doc.metrics" :key="item.metric.key" v-bind="item" /></div>
    <ul><li v-for="note in doc.notes" :key="note">{{ note }}</li></ul>
    <details>
      <summary>统计口径与来源</summary>
      <p>{{ doc.parameters.template }} · 模板 v{{ doc.templateVersion }} · {{ doc.parameters.details ? '包含业务明细' : '仅汇总' }}</p>
      <p v-for="item in doc.metrics" :key="item.metric.key">{{ item.label }} · {{ item.metric.key }} v{{ item.metric.version }}</p>
      <p v-if="doc.batchId">批次或修订 {{ doc.batchId }}</p>
      <p>版本标识 {{ view.versionId }}</p>
      <button v-if="doc.parameters.sourceId" class="quiet" @click="emit('visit', { page: doc.parameters.template === 'core.usage' ? 'distribution' : 'planning', id: doc.parameters.sourceId })">打开当前来源</button>
    </details>
    <section v-if="doc.parameters.details" aria-label="业务明细">
      <h3>业务明细 · {{ doc.rows.length }} 条</h3>
      <div class="evidence" v-for="item in rows" :key="item.sourceId + item.label">
        <button v-if="doc.parameters.template === 'core.production'" class="quiet" @click="emit('openOrder', item.sourceId)">{{ item.label }}</button>
        <strong v-else>{{ item.label }}</strong>
        <p>{{ item.detail }}</p><small>来源 {{ item.sourceId }}</small>
      </div>
      <UiPager v-if="doc.rows.length > size" v-model="page" :count="rows.length" :size="size" :has-more="(page + 1) * size < doc.rows.length" />
    </section>
  </article>
</template>

<style scoped>
.report-document { min-width: 0; display: grid; gap: 12px; line-height: 1.65; overflow-wrap: anywhere; }
header { display: flex; align-items: center; gap: 12px; font-size: 13px; color: var(--muted); }
header strong { background: var(--soft); color: var(--accent); padding: 4px 9px; border-radius: 6px; }
h2, h3, ul, p { margin: 0; }
ul { padding-left: 1.4em; }
small, details p { color: var(--muted); font-size: 13px; }
summary { color: var(--accent); cursor: pointer; }
.notice { background: var(--soft); border-left: 3px solid var(--accent); padding: 8px 12px; font-size: 14px; }
.metrics { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%,145px),1fr)); gap: 10px; }
.evidence { border-top: 1px solid var(--line); padding: 12px 0; font-size: 14px; }
.evidence button { white-space: normal; text-align: left; padding-left: 0; }
</style>
