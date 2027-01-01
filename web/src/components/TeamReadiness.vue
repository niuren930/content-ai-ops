<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { collectPages } from '../api/pagination'
import { errorMessageOf } from '../api/feedback'
import type { PlatformApi } from '../api/platform'
import type { Member, WorkspaceFeature, WorkspacePermission } from '../types/api'

/** 仅供成员管理员主动检查当前空间分工，结果不参与服务端授权。 */
const props = defineProps<{
  /** 当前登录会话，切换时丢弃旧请求。 */
  api: PlatformApi
  /** 只统计本空间的有效成员。 */
  workspaceId: string
  /** 使用实际启用的模块，不按行业模板推测。 */
  features: WorkspaceFeature[]
  /** 当前操作人的有效权限。 */
  permissions: WorkspacePermission[]
}>()
const emit = defineEmits<{ configureSelf: []; invite: []; manage: [] }>()
/** 折叠即释放成员列表，避免首页默认读取全员。 */
const open = ref(false)
/** 仅检查本次展开期间加载的成员，停用和其他空间的记录不参与。 */
const members = ref<Member[]>([])
/** 无结果及读取失败不能当作全部未分配。 */
const loading = ref(false)
/** 最近一次成员读取错误。 */
const error = ref('')
/** 同页刷新时使旧请求失效。 */
const retry = ref(0)
/** 服务端已扣除显式拒绝和停用角色，不检查角色名称。 */
const allowed = computed(() => props.permissions.includes('WORKSPACE_MANAGE_MEMBERS'))
watch([open, allowed, () => props.api, () => props.workspaceId, retry], async ([expanded, authorized, api, space], _, cancel) => {
  let current = true
  cancel(() => { current = false })
  members.value = []
  error.value = ''
  loading.value = false
  if (!expanded || !authorized || !space) return
  loading.value = true
  try {
    const result = await collectPages((page, size) => api.listMembers(space, page, size),
      row => row.workspaceId + '/' + row.userId, () => current)
    if (current) members.value = result.filter(row => row.workspaceId === space && row.status === 'ACTIVE')
  } catch (cause) {
    if (current) error.value = errorMessageOf(cause, '读取成员失败，请重试。')
  } finally {
    if (current) loading.value = false
  }
})

/** 同一位成员须具备该步骤的完整权限。 */
function assigned(...permissions: WorkspacePermission[]) {
  return members.value.filter(member => permissions.every(permission => member.permissions.includes(permission)))
}
/** 审核须有不同于制作者的人选。检查分工不保证某份内容的读取权或发放资格。 */
const checks = computed(() => {
  const authors = assigned('ASSET_WRITE', 'ASSET_READ', 'FILE_WRITE', 'FILE_READ')
  const reviewers = assigned('ASSET_READ', 'FILE_READ', 'ASSET_REVIEW')
  const steps = [
    { title: '上传并登记内容', help: '制作人或运营负责人', ready: authors.length > 0 },
    { title: '独立审核', help: '审核人须与制作者不同', ready: reviewers.some(person => authors.some(author => author.userId !== person.userId)) },
    { title: '核验许可并入库', help: '发布负责人', ready: assigned('ASSET_READ', 'ASSET_PUBLISH').length > 0 },
  ]
  if (props.features.includes('PLANNING')) steps.push({ title: '安排计划', help: '运营负责人', ready: assigned('PLAN_READ', 'PLAN_MANAGE').length > 0 })
  if (props.features.includes('DISTRIBUTION')) steps.push(
    { title: '创建发放清单', help: '运营负责人', ready: assigned('PLAN_READ', 'ASSET_READ', 'RELEASE_READ', 'RELEASE_MANAGE').length > 0 },
    { title: '锁定并开放领取', help: '发布负责人', ready: assigned('RELEASE_READ', 'RELEASE_CONTROL').length > 0 },
    { title: '接收资料', help: '给内容使用者分配受众组', ready: assigned('CLAIM_READ', 'CLAIM_USE').some(person => person.audienceGroups.length > 0) },
  )
  return steps
})
</script>

<template>
  <section v-if="allowed" class="readiness" aria-label="团队分工检查">
    <button type="button" class="quiet" :aria-expanded="open" @click="open = !open">{{ open ? '收起分工检查' : '检查团队分工' }}</button>
    <p v-if="features.includes('DISTRIBUTION') && !permissions.includes('RELEASE_MANAGE')" class="muted">已启用分发。创建清单需要运营权限，开放领取需要发布权限。管理空间或制作内容不会自动获得这些权限。</p>
    <template v-if="open">
      <p v-if="loading" role="status">正在核对有效成员的权限…</p>
      <p v-else-if="error" role="alert">{{ error }} <button class="quiet" @click="retry++">重试检查</button></p>
      <template v-else>
        <p role="status">{{ checks.filter(step => step.ready).length }} / {{ checks.length }} 项已有分工。实际操作还需核对内容权限、受众和许可。</p>
        <ul><li v-for="step in checks" :key="step.title">
          <span :class="{ missing: !step.ready }">{{ step.ready ? '已安排' : '待安排' }}</span>
          <strong>{{ step.title }}</strong><small>{{ step.help }}</small>
        </li></ul>
        <div class="actions">
          <button class="secondary" @click="emit('manage')">分配角色与受众</button>
          <button class="quiet" @click="emit('invite')">邀请新成员</button>
          <button class="quiet" @click="emit('configureSelf')">调整我的角色</button>
          <button class="quiet" @click="retry++">重新检查</button>
        </div>
      </template>
    </template>
  </section>
</template>

<style scoped>
.readiness { border-block-start: 1px solid var(--line); margin-top: 20px; padding-top: 12px; }
.readiness > button { color: var(--accent); font-size: 15px; }
p, li { font-size: 14px; line-height: 1.7; }
ul { margin: 14px 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,250px),1fr)); gap: 10px; }
li { background: var(--soft); padding: 12px; border-radius: 10px; list-style: none; }
small { display: block; color: var(--muted); }
span { float: right; color: #086858; font-size: 13px; }
.missing { color: #9a500c; }
.actions { display: flex; flex-wrap: wrap; gap: 8px 16px; }
</style>
