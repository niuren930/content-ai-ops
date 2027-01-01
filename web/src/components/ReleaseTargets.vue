<script setup lang="ts">
import { ref, watch } from 'vue'
import { errorMessageOf } from '../api/feedback'
import { workspaceTime } from '../api/time'
import type { PlatformApi } from '../api/platform'
import type { ReleaseView, TargetProgress, UnitProgress } from '../types/api'
import UiPager from './UiPager.vue'

/** 开放时的成员进度独立于按内容项计算的领取汇总。 */
const props = defineProps<{
  /** 当前登录会话。 */
  api: PlatformApi
  /** 清单随空间和修订变化重新查询。 */
  release: ReleaseView
}>()
/** 统计口径固定为开放时的有效目标成员。 */
const report = ref<TargetProgress>()
/** 用户主动切换后才读取单位报表。 */
const byUnit = ref(false)
/** 当前单位汇总和授权明细。 */
const unitReport = ref<UnitProgress>()
/** 未领齐成员按页查询，不读取其他成员资料。 */
const page = ref(0)
/** 每次只展开十位需要跟进的成员。 */
const size = 10
/** 手动重读后重新核对权限，不能沿用旧名单。 */
const refresh = ref(0)
/** 请求异常独立显示，不阻止查询已有领取记录。 */
const error = ref('')
watch([() => props.release.workspaceId, () => props.release.id, () => props.api], () => {
  byUnit.value = false
  page.value = 0
})
watch([page, refresh, () => props.release.workspaceId, () => props.release.id, () => props.api, byUnit], async ([index, , workspace, release, api, grouped], _, cancel) => {
  let active = true
  cancel(() => { active = false })
  report.value = undefined
  unitReport.value = undefined
  error.value = ''
  try {
    if (grouped) {
      const result = await api.unitProgress(workspace, release, index, size)
      if (active) unitReport.value = result
      return
    }
    const result = await api.targetProgress(workspace, release, index, size)
    if (active) report.value = result
  } catch (cause) {
    if (active) error.value = errorMessageOf(cause)
  }
}, { immediate: true })
</script>

<template>
  <section class="targets" aria-label="应领成员进度">
    <div class="dist-heading">
      <h3>{{ byUnit ? '组织单位进度' : '应领成员进度' }}</h3>
      <button type="button" class="quiet" :disabled="!error && !report && !unitReport" @click="page = 0; refresh++">刷新进度</button>
    </div>
    <div class="switch">
      <button type="button" class="secondary" :aria-pressed="!byUnit" @click="byUnit = false; page = 0">按成员</button>
      <button type="button" class="secondary" :aria-pressed="byUnit" @click="byUnit = true; page = 0">按组织单位</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-else-if="byUnit">
      <p v-if="!unitReport" role="status">正在核对单位归属…</p>
      <p v-else-if="!unitReport.counts" class="muted">没有开放时的单位快照，无法推算历史单位进度。</p>
      <template v-else>
        <template v-if="unitReport.counts.expected">
          <p><strong>至少一人领齐 {{ unitReport.counts.complete }} / {{ unitReport.counts.expected }} 个单位</strong> · 至少一人确认 {{ unitReport.counts.confirmed }} 个单位</p>
          <p>全员领齐 {{ unitReport.counts.allComplete }} 个单位 · 全员确认 {{ unitReport.counts.allConfirmed }} 个单位</p>
          <progress aria-label="至少一人领齐的单位数" :max="unitReport.counts.expected" :value="unitReport.counts.complete" />
          <template v-if="unitReport.units">
            <p v-for="unit in unitReport.units.items" :key="unit.unitId" class="person"><strong>{{ unit.name }}</strong>
              <span>应领 {{ unit.expected }} 人 · 领齐 {{ unit.complete }} 人 · 确认 {{ unit.confirmed }} 人</span>
            </p>
            <UiPager v-if="page || unitReport.units.hasMore" v-model="page" :count="unitReport.units.items.length" :size="size" :has-more="unitReport.units.hasMore" />
          </template>
          <p v-else class="muted">单位明细仅对同时拥有成员管理权限的负责人可见。</p>
        </template>
        <p v-else>开放时没有具备应领成员的单位。</p>
        <p v-if="unitReport.counts.unassigned">另有 {{ unitReport.counts.unassigned }} 名应领成员未分配单位，仅计入个人进度。</p>
        <p class="muted">按 {{ workspaceTime(unitReport.counts.capturedAt, release.revision.timezone) }} 开放时的归属统计。须由同一人领齐或确认整包。全员只含该单位的应领成员，调动和撤回不改写历史。</p>
      </template>
    </template>
    <p v-else-if="!report" role="status">正在核对名单…</p>
    <p v-else-if="!report.capturedAt || report.expected == null || report.complete == null" class="muted">没有开放时的名单快照，无法推算应领人数。</p>
    <template v-else>
      <p v-if="!report.expected">开放时没有可领取的目标成员。</p>
      <template v-else>
        <p><strong>领齐 {{ report.complete }} / {{ report.expected }} 人</strong> · 未领齐 {{ report.expected - report.complete }} 人 · 全部确认使用 {{ report.confirmed }} 人</p>
        <progress aria-label="整包领取人数" :max="report.expected" :value="report.complete" />
        <template v-if="report.missing">
          <p v-for="person in report.missing.items" :key="person.userId" class="person">
            <span>{{ person.displayName }} <small>· {{ person.userId.slice(0,8) }}</small></span> 尚缺 {{ person.missing }} 项
          </p>
          <UiPager v-if="page || report.missing.hasMore" v-model="page" :count="report.missing.items.length" :size="size" :has-more="report.missing.hasMore" />
        </template>
        <p v-else-if="report.expected > report.complete" class="muted">未领齐成员名单仅对同时拥有成员管理权限的负责人可见。</p>
      </template>
      <p class="muted">按 {{ workspaceTime(report.capturedAt, release.revision.timezone) }}（{{ release.revision.timezone }}）开放时的成员统计。整包每项均须领取，后续移组、停用或撤回不改写历史，人员进度不代表当前使用资格。</p>
    </template>
  </section>
</template>

<style scoped>
.targets { padding: 14px 16px; background: var(--soft); border-radius: 10px; display: grid; gap: 8px; min-width: 0; }
h3, p { margin: 0; font-size: 14px; }
progress { accent-color: var(--accent); width: 100%; height: 8px; }
.switch { display: flex; gap: 8px; flex-wrap: wrap; }
.switch button { font-size: 13px; padding: 6px 10px; }
[aria-pressed=true] { color: var(--accent); border-color: currentColor; }
.person { overflow-wrap: anywhere; display: flex; justify-content: space-between; gap: 12px; flex-wrap: wrap; border-top: 1px solid var(--line); padding-top: 8px; }
small { color: var(--muted); }
</style>
