<script setup lang="ts">
import type { ReportParameters } from '../types/reports'
import IndustryInsights from './IndustryInsights.vue'
import { reasonLabels } from '../constants/coverageReasons'
import { typeLabel } from '../constants/contentDictionary'
import { computed, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import { localInWorkspace } from '../api/time'
import type { CoverageView, CoverageRun, Gap, WorkOrderPrefill } from '../types/api'
import UiIcon from './UiIcon.vue'
import ReadinessOverview from './ReadinessOverview.vue'
import UiPager from './UiPager.vue'

const props = defineProps<{
  /** 当前计划的最近批次，历史数据仅供查阅。 */
  view: CoverageView
  /** 读取本空间历史批次的客户端。 */
  api: PlatformApi
  /** 计划写入或重算期间阻止按旧份额派单。 */
  pending: boolean
  /** 当前成员是否可从开放缺口创建制作单。 */
  canCreate: boolean
}>()
const emit = defineEmits<{
  (event: 'prepareReport', params: ReportParameters): void
  (event: 'openAsset', assetId: string): void
  (event: 'openWorkOrder', prefill: WorkOrderPrefill): void
}>()

/** 汇总沿用服务端的必需项口径，待上架与缺件互斥。 */
const summary = computed(() => props.view.run?.summary)
const segments = computed(() => [
  { name: '渠道就绪', count: summary.value?.readyQuantity ?? 0, kind: 'ready' },
  { name: '待上架', count: summary.value?.pendingListingQuantity ?? 0, kind: 'waiting' },
  { name: '缺件', count: summary.value?.missingQuantity ?? 0, kind: 'missing' },
])
const lines = computed(() => new Map(props.view.lines.map(line => [line.requirementId, line])))
/** 复用是允许的，但同类型不同商品或课程仍须核对，按完整版本标识统计。 */
const sharedVersions = computed(() => {
  const selected = new Map<string, Set<string>>()
  for (const line of props.view.lines) {
    for (const id of line.selectedVersionIds) {
      if (!selected.has(id)) selected.set(id, new Set())
      selected.get(id)!.add(line.requirementId)
    }
  }
  return [...selected].filter(([, requirements]) => requirements.size > 1)
})
const scope = ref<'open' | 'available' | 'closed'>('open')
const keyword = ref('')
const showHistory = ref(false)
const page = ref(0)
const pageSize = 5
const history = ref<CoverageRun[]>([])
const more = ref(false)
const loading = ref(false)
const error = ref('')
const retry = ref(0)

/** 按开放状态与可派份额筛选，不自行从缺件数推算剩余数量。 */
const open = computed(() => props.view.gaps.filter(gap => gap.status === 'OPEN'))
const available = computed(() => open.value.reduce((total, gap) => total + gap.availableQuantity, 0))
const visibleGaps = computed(() => props.view.gaps.filter(gap => {
  if (scope.value === 'closed') return gap.status === 'CLOSED'
  return gap.status === 'OPEN' && (scope.value === 'open' || gap.availableQuantity > 0)
}).sort((left, right) => Number(right.availableQuantity > 0) - Number(left.availableQuantity > 0)))
const visibleLines = computed(() => props.view.lines.filter(line => {
  const value = keyword.value.trim().toLowerCase()
  return [line.title, typeLabel(line.typeCode), line.stableKey].some(text => text.toLowerCase().includes(value))
}))

/** 统一使用计划时区展示批次时间与需求交付时间。 */
function time(value: string) {
  return localInWorkspace(value, props.view.plan.timezone).slice(0, 16).replace('T', ' ')
}

/** 过时批次、其他计划或已关闭的缺口不能用于预填派单。 */
function createOrder(gap: Gap) {
  const { plan, stale, run } = props.view
  if (!props.canCreate || props.pending || stale || !run || plan.status !== 'ACTIVE'
    || gap.status !== 'OPEN' || !gap.availableQuantity || gap.planId !== plan.id
    || gap.workspaceId !== plan.workspaceId || gap.latestRunId !== run.id) return
  emit('openWorkOrder', { gapId: gap.id, planId: plan.id, requirementRevisionId: gap.requirementRevisionId })
}

/** 展开后才拉取历史页，翻页、重算或关闭时丢弃上一次的响应。 */
watch(() => props.view.run?.id, () => { page.value = 0; scope.value = 'open' })
watch([showHistory, page, retry, () => props.view.run?.id], async (_, __, onCleanup) => {
  if (!showHistory.value) return
  const plan = props.view.plan
  let active = true
  onCleanup(() => { active = false })
  loading.value = true
  error.value = ''
  try {
    const result = await props.api.listCoverageRuns(plan.workspaceId, plan.id, page.value, pageSize)
    if (!active) return
    history.value = result.items.filter(item => item.workspaceId === plan.workspaceId && item.planId === plan.id)
    more.value = result.hasMore
  } catch (cause) {
    if (active) error.value = errorMessageOf(cause)
  } finally {
    if (active) loading.value = false
  }
})
/** 每个批次只读自身冻结的规则，不用空间当前版本回填。 */
function industryLabels(run: CoverageRun) {
  const rules = run.inputWatermark?.industryRules
  if (!Array.isArray(rules)) return []
  return [...new Set(rules.filter(item => typeof item?.rule === 'string' && Number.isInteger(item.behavior))
    .map(item => item.rule + ' v' + item.behavior + ' · 配置第 ' + item.epoch + ' 版'))]
}
</script>

<template>
  <section class="analysis" aria-label="覆盖批次与缺口">
    <div v-if="!view.run || !summary" class="panel empty-state">
      <UiIcon name="planning" />
      <strong>尚未计算覆盖</strong>
      <span>{{ view.plan.status === 'DRAFT' ? '请先在需求管理中添加有效需求并启用计划。' : '有计算权限的成员可以重新计算覆盖，查看缺件和可派份额。' }}</span>
    </div>
    <template v-else>
      <p v-if="view.stale" class="notice" role="alert">覆盖结果已过时，仅供参考。请重新计算后再派单。</p>
      <div class="coverage-metrics">
        <div class="heading">
          <h3>覆盖批次与缺口</h3>
          <button class="quiet" type="button" :aria-expanded="showHistory" @click="showHistory = !showHistory">
            <UiIcon name="audit" />{{ showHistory ? '收起历史' : '批次历史' }}
          </button>
        </div>
        <div class="meta">第 {{ view.run.runNumber }} 批 · 计划第 {{ view.run.planRevisionNo }} 版 · {{ time(view.run.asOf) }} 计算</div>
        <p class="meta" v-for="label in industryLabels(view.run)" :key="label">行业规则 · {{ label }}</p>
        <ReadinessOverview v-if="view.metrics" :metrics="view.metrics" :stale="view.stale" />
        <div v-if="showHistory" class="history">
          <p>本批计算规则 {{ view.run.rulesVersion }}</p>
          <p v-if="loading" role="status">正在读取历史批次…</p>
          <p v-else-if="error" role="alert">{{ error }} <button class="quiet" type="button" @click="retry++">重试</button></p>
          <template v-else>
            <div v-for="run in history" :key="run.id" class="history-row">
              <b>第 {{ run.runNumber }} 批</b><span>{{ time(run.asOf) }} · 计划第 {{ run.planRevisionNo }} 版</span>
              <span v-if="run.status === 'COMPLETED'">合格 {{ run.summary.eligibleQuantity }} / {{ run.summary.requiredQuantity }} · 缺 {{ run.summary.missingQuantity }} 份</span>
              <span v-else>计算失败</span>
              <small v-for="label in industryLabels(run)" :key="label">{{ label }}</small>
              <IndustryInsights v-if="run.inputWatermark?.industrySnapshots" :api="api" :run="run" collapsed :busy="pending" @prepare-report="emit('prepareReport', $event)" />
            </div>
            <p v-if="!history.length">暂无历史记录</p>
            <UiPager v-if="page || more" v-model="page" :count="history.length" :size="pageSize" :has-more="more" />
          </template>
        </div>
        <template v-if="summary.requiredQuantity">
          <div class="progress-label" :class="{ covered: summary.fullyCovered }">
            <span>必需内容合格 <strong>{{ summary.eligibleQuantity }} / {{ summary.requiredQuantity }}</strong> 份</span>
            <b>{{ summary.fullyCovered ? '整包齐备' : summary.missingQuantity ? '还缺 ' + summary.missingQuantity + ' 份' : '等待渠道上架' }}</b>
          </div>
          <div class="bar" aria-hidden="true">
            <span v-for="segment in segments" v-show="segment.count" :key="segment.kind" :class="segment.kind" :style="{ flexGrow: segment.count }"></span>
          </div>
          <div class="legend">
            <span v-for="segment in segments" :key="segment.kind"><i :class="segment.kind"></i>{{ segment.name }} <b>{{ segment.count }}</b></span>
          </div>
        </template>
        <p v-else class="muted">本批没有有效必需项，可选项不计入缺口汇总。</p>
      </div>
      <IndustryInsights v-if="view.run.inputWatermark?.industrySnapshots" :api="api" :run="view.run" :stale="view.stale" :busy="pending" @prepare-report="emit('prepareReport', $event)" />
      <details v-if="sharedVersions.length" class="evidence reuse">
        <summary>有 {{ sharedVersions.length }} 个版本用于多条需求，请核对适用对象</summary>
        <p>每条需求分别计数。商品、课程等对象不同，即使类型相同也可能需要单独制作。</p>
        <p v-for="[id, requirements] in sharedVersions" :key="id">版本 {{ id.slice(0, 8) }} · {{ view.lines.filter(line => requirements.has(line.requirementId)).map(line => line.title).join('、') }}</p>
      </details>
      <div class="heading gap-heading">
        <h3>制作缺口 <small>{{ view.stale ? '上次计算结果' : '可派 ' + available + ' 份' }}</small></h3>
        <select v-model="scope" aria-label="缺口状态">
          <option value="open">全部开放（{{ open.length }}）</option>
          <option value="available">仅看可派</option>
          <option value="closed">已关闭（{{ view.gaps.length - open.length }}）</option>
        </select>
      </div>
      <table v-if="visibleGaps.length" class="gap-table" aria-label="制作缺口">
        <thead><tr><th>需求</th><th>缺件</th><th>已预占</th><th>已履行</th><th>可派</th><th v-if="canCreate && scope !== 'closed'">操作</th></tr></thead>
        <tbody>
          <tr v-for="gap in visibleGaps" :key="gap.id">
            <td>
              <strong>{{ lines.get(gap.requirementId)?.title || gap.stableKey }}</strong>
              <div class="meta">{{ gap.stableKey }} · {{ gap.audience }} · 第 {{ gap.episode }} 轮</div>
            </td>
            <td data-label="缺件">{{ gap.missingQuantity }}</td>
            <td data-label="已预占">{{ gap.reservedQuantity }}</td>
            <td data-label="已履行">{{ gap.fulfilledQuantity }}</td>
            <td data-label="可派"><strong>{{ gap.availableQuantity }}</strong></td>
            <td v-if="canCreate && gap.status === 'OPEN'">
              <button v-if="gap.availableQuantity > 0" type="button" class="secondary"
                :disabled="pending || view.stale || view.plan.status !== 'ACTIVE' || gap.latestRunId !== view.run.id"
                @click="createOrder(gap)">创建制作单</button>
              <span v-else class="meta">暂无可派份额</span>
            </td>
          </tr>
        </tbody>
      </table>
      <p v-else class="empty">{{ scope === 'closed' ? '暂无已关闭的缺口' : scope === 'available' ? '暂无可派份额' : '当前没有开放缺口' }}</p>

      <div class="heading breakdown">
        <h3>需求覆盖明细</h3>
        <input v-model="keyword" type="search" aria-label="搜索覆盖明细" placeholder="搜索需求或类型" />
      </div>
      <p class="meta">渠道就绪只统计锁定或开放清单中最新回执已核验的版本，其他合格内容计入待上架。</p>
      <details v-for="line in visibleLines" :key="line.id" class="line">
        <summary>
          <strong>{{ line.title }}</strong>
          <span class="meta">{{ line.required ? '必需' : '可选' }} · 合格 {{ line.eligibleQuantity }} / {{ line.requiredQuantity }}</span>
          <b v-if="line.missingQuantity" class="deficit">缺 {{ line.missingQuantity }} 份</b>
          <b v-else-if="line.pendingListingQuantity">待上架 {{ line.pendingListingQuantity }} 份</b>
          <b v-else>已就绪</b>
        </summary>
        <div class="evidence">
          <p>{{ line.stableKey }} · {{ typeLabel(line.typeCode) }} · {{ time(line.deadlineAt) }} 截止</p>
          <p>目标 {{ line.requiredQuantity }} 份 · 渠道就绪 {{ line.readyQuantity }} 份 · 待上架 {{ line.pendingListingQuantity }} 份</p>
          <div>排除原因
            <span v-for="item in line.exclusions" :key="item.reason" class="reason-chip">{{ reasonLabels[item.reason] ?? item.reason }} × {{ item.count }}</span>
            <span v-if="!line.exclusions.length">无</span>
          </div>
          <div>入选版本
            <div v-for="(id, index) in line.selectedAssetIds" :key="id" class="asset">
              <span>版本 {{ line.selectedVersionIds[index]?.slice(0, 8) }}</span>
              <button class="quiet" type="button"
              :title="'对应版本 ' + line.selectedVersionIds[index]" :aria-label="'查看资产 ' + (index + 1) + '，版本 ' + line.selectedVersionIds[index]"
                @click="emit('openAsset', id)">查看资产</button>
            </div>
            <span v-if="!line.selectedAssetIds.length">无</span>
          </div>
        </div>
      </details>
      <p v-if="!visibleLines.length" class="empty">{{ keyword ? '没有匹配的明细' : '本批无结果行' }}</p>
    </template>
  </section>
</template>

<style scoped>
.reuse { color: #8b470b; overflow-wrap: anywhere; }
.heading, .progress-label, .history-row, .legend, .legend span { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.heading, .progress-label, .history-row { justify-content: space-between; }
.coverage-metrics { padding: 12px 20px 18px; border: 1px solid var(--line); border-radius: 12px; }
.meta, .history, .evidence, small { font-size: 12px; color: var(--muted); line-height: 1.7; font-weight: 400; }
.history, .evidence { margin-top: 12px; background: var(--soft); padding: 12px; border-radius: 7px; font-size: 13px; }
.history-row + .history-row { margin-top: 10px; }
.progress-label { margin: 16px 0 8px; font-size: 13px; }
.progress-label strong { font-size: 21px; margin: 0 4px; }
.progress-label.covered b { color: var(--accent); }
.progress-label b, .deficit { color: #a84a20; font-size: 13px; }
.bar { height: 10px; display: flex; gap: 3px; border-radius: 4px; overflow: hidden; }
.ready { background: var(--accent); }
.waiting { background: #a7a1ef; }
.missing { background: repeating-linear-gradient(120deg, #e58e50 0 3px, #fac898 3px 6px); }
.legend { margin-top: 12px; gap: 6px 22px; font-size: 13px; color: var(--muted); }
.legend b { color: var(--ink); }
.legend i { width: 9px; height: 9px; border-radius: 2px; }
.gap-heading, .breakdown { margin: 24px 0 10px; }
.gap-heading small { margin-left: 7px; }
.heading :is(select,input) { width: auto; height: 36px; font-size: 13px; padding: 7px 10px; }
.gap-table { margin: 0; font-size: 13px; }
th, td { padding: 12px 10px; text-align: center; }
th:first-child, td:first-child { text-align: left; white-space: normal; }
td:first-child { min-width: 130px; }
td strong { font-size: 14px; }
td .secondary { color: var(--accent); min-height: 32px; padding: 6px 10px; border-color: #d5d1fa; }
.line { border-bottom: 1px solid var(--line); }
.line summary { display: grid; align-items: center; gap: 12px; grid-template-columns: auto minmax(0, 1fr) auto auto; padding: 15px 4px; }
.line summary::before { content: ''; width: 6px; height: 6px; transform: rotate(-45deg); border: solid var(--muted); border-width: 0 1.5px 1.5px 0; }
.line[open] summary::before { transform: rotate(45deg); }
.line summary b { text-align: right; min-width: 80px; font-size: 13px; }
.line .evidence { margin: 0 0 14px; }
.evidence p { margin-bottom: 6px; }
.asset { display: inline-flex; align-items: center; gap: 4px; margin-left: 10px; }
@container (max-width: 590px) {
  .coverage-metrics { padding: 10px 14px 15px; }
  .legend { gap: 6px 12px; font-size: 12px; }
  .legend span { gap: 4px; }
  table, tbody { display: block; }
  thead { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden; }
  tr { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; padding-block: 14px; border-bottom: 1px solid var(--line); }
  td { border: 0; padding: 0; text-align: left; }
  td:not([data-label]) { grid-column: 1 / -1; }
  td[data-label]::before { display: block; content: attr(data-label); color: var(--muted); font-size: 12px; }
  .line summary { grid-template-columns: auto 1fr auto; gap: 4px 10px; }
  .line summary .meta { grid-row: 2; grid-column: 2 / -1; }
  .line summary b { min-width: auto; }
  .breakdown input { width: 100%; }
}
</style>
