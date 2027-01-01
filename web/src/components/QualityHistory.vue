<script setup lang="ts">
import { workspaceTime } from '../api/time'
import type { QualityCheck } from '../types/industry'

/** 展示已授权版本的原始检查依据，不重新运行规则。 */
defineProps<{
  /** 当前稿件或版本的检查记录。 */
  checks?: QualityCheck[]
  /** 只引用已冻结的业务名称。 */
  labels?: Record<string, string>
  /** 按空间时区展示。 */
  timezone?: string
}>()
/** 状态动作与审核页用语保持一致。 */
const stages = { SUBMIT: '送审', APPROVE: '批准', PUBLISH: '入库' }
</script>

<template>
  <section v-if="checks?.length" class="quality-history" aria-label="行业检查记录">
    <strong>行业检查记录</strong>
    <div v-for="row in checks" :key="row.action">
      <p class="muted">{{ stages[row.action] }} · {{ workspaceTime(row.checkedAt, timezone ?? 'UTC') }} · 配置第 {{ row.epoch }} 版 · {{ row.rule }}</p>
      <p v-if="!row.findings.length">本次检查未发现问题</p>
      <p v-for="(finding, index) in row.findings" :key="index">
        <strong>{{ finding.severity === 'REVIEW' ? '人工复核' : '提示' }} · {{ labels?.[finding.evidence] ?? finding.evidence }}</strong> {{ finding.suggestedFix }}
      </p>
    </div>
  </section>
</template>

<style scoped>
.quality-history { padding: 12px; margin-block: 12px; border-left: 3px solid var(--accent); background: var(--soft); overflow-wrap: anywhere; }
.quality-history p { margin: 4px 0; line-height: 1.6; }
.quality-history div + div { border-top: 1px solid var(--line); margin-top: 10px; padding-top: 6px; }
</style>
