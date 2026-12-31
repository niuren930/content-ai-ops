<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import { audienceError, audienceGroups } from '../constants/memberRoles'
import UiIcon from './UiIcon.vue'
import { useRoleOptions } from '../composables/useRoleOptions'
import AudiencePicker from './AudiencePicker.vue'
import MemberRoles from './MemberRoles.vue'
import { distributionTime } from './distribution'
import type { MemberInvitation, WorkspaceRole } from '../types/api'
import RequestFeedback from './RequestFeedback.vue'

/** 指定空间时管理邀请，概览中仅展示当前登录账号收到的邀请。 */
const props = defineProps<{
  /** 当前会话的邀请接口。 */
  api: PlatformApi
  /** 管理者指定邀请所属空间，个人收件箱不传。 */
  workspaceId?: string
  /** 邀请过期时间按空间时区显示。 */
  timezone?: string
  /** 首次登录时补充加入方式。 */
  first?: boolean
}>()
/** 接受后重新读取可访问空间和当前权限。 */
const emit = defineEmits<{ (event: 'joined', workspaceId: string): void }>()
/** 受邀人的现有登录名，提交后不保留。 */
const username = ref('')
/** 默认仅作为内容使用者加入。 */
const { roleLabel } = useRoleOptions()
const roles = ref<WorkspaceRole[]>(['CONSUMER'])
/** 受众组留空时不额外授予领取范围。 */
const audiences = ref('')
/** 预览与提交共用去重后的受众组。 */
const groups = computed(() => audienceGroups(audiences.value))
const groupError = computed(() => audienceError(groups.value))
/** 失效操作要求核对受邀人，避免点错相邻行。 */
const revokeId = ref('')
/** 当前页的有效收件或空间管理记录。 */
const invitations = ref<MemberInvitation[]>([])
/** 没有邀请时仅展示加入方式，收到邀请直接显示待处理项。 */
const checking = ref(false)
/** 从零开始的页码。 */
const page = ref(0)
/** 服务端是否仍有下一页。 */
const hasMore = ref(false)
/** 查询和写入互斥，防止连点。 */
const busy = ref(false)
/** 最近请求失败的可操作提示。 */
const error = ref('')
/** 已确认的操作结果。 */
const notice = ref('')
/** 离开页面后不再应用响应。 */
let live = true
onBeforeUnmount(() => { live = false })

/** 预览和接受前均显示与角色配置页相同的中文说明。 */
function labels(values: WorkspaceRole[], names?: Record<string, string>) {
  return values.map(value => names?.[value] || roleLabel(value)).join('、')
}

/** 仅允许串行操作；失败后只提供重新读取入口，不重放写入。 */
async function run(operation: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = notice.value = ''
  try {
    await operation()
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause)
  } finally {
    if (live) busy.value = false
  }
}

/** 写入后从首页重读，避免删除末页最后一项后停留在空页。 */
async function read(index: number) {
  const result = await props.api.invitations(props.workspaceId, index)
  if (!live) return
  revokeId.value = ''
  invitations.value = result.items.filter(item => !props.workspaceId || item.workspaceId === props.workspaceId)
  page.value = result.page
  hasMore.value = result.hasMore
}

/** 以表单预览的角色和受众发出邀请，接受前无成员权限。 */
async function issue() {
  const workspace = props.workspaceId
  if (!workspace || groupError.value || !username.value.trim() || !roles.value.length) return
  await run(async () => {
    const sent = await props.api.invite(workspace, username.value.trim(), [...roles.value], groups.value)
    if (!live) return
    username.value = audiences.value = ''
    roles.value = ['CONSUMER']
    notice.value = `已邀请 ${sent.username}，请对方登录后在首页接受。`
    await read(0)
  })
}

/** 操作绑定当前签发标识，过时邀请只允许重新读取。 */
async function change(item: MemberInvitation, action: 'reissue' | 'revoke' | 'accept') {
  await run(async () => {
    if (action === 'accept') {
      await props.api.acceptInvitation(item)
      if (live) emit('joined', item.workspaceId)
      return
    }
    if (action === 'reissue') await props.api.reissueInvitation(item)
    else await props.api.revokeInvitation(item)
    if (!live) return
    invitations.value = invitations.value.filter(entry => entry.id !== item.id)
    notice.value = action === 'reissue' ? '已重发，旧邀请立即失效。' : '已撤销邀请。'
    await read(0)
  })
}

onMounted(() => run(() => read(0)))
</script>

<template>
  <section class="page-section panel invitations" :class="{ inbox: !workspaceId && !invitations.length && !error && !notice }" :aria-busy="busy">
    <button v-if="!workspaceId && !invitations.length && !checking && !error" type="button" class="join-team" :class="{ first }"
      :disabled="busy" @click="checking = true; run(() => read(0))">
      <UiIcon name="distribution" />
      <span>{{ first ? '加入已有团队' : '查看团队邀请' }}<small v-if="first">用当前账号查看并接受邀请</small></span>
      <UiIcon name="arrow" />
    </button>
    <template v-else>
      <div class="plan-summary__heading">
        <h2>{{ workspaceId ? '邀请成员' : '收到的工作空间邀请' }}</h2>
        <button class="secondary" type="button" :disabled="busy" @click="run(() => read(page))">刷新邀请</button>
      </div>
      <form v-if="workspaceId" class="form-stack member-form" @submit.prevent="issue">
        <p class="muted">站内邀请有效期为 7 天，对方接受后才会加入。重发时按原角色的最新权限签发，如需更换角色请先撤销。</p>
        <label>受邀用户名<input v-model.trim="username" required maxlength="160" autocomplete="off" :disabled="busy" /></label>
        <fieldset :disabled="busy">
          <legend>邀请角色</legend>
          <MemberRoles v-model="roles" :limit="7" />
        </fieldset>
        <label>邀请受众组<input v-model="audiences" :disabled="busy" placeholder="可选，多个组用英文逗号分隔" /></label>
        <AudiencePicker v-model="audiences" :disabled="busy" />
        <p v-if="groupError" class="notice" role="alert">{{ groupError }}</p>
        <p v-else class="muted" aria-live="polite">加入后角色为 {{ labels(roles) || '未选择' }}，受众组为 {{ groups.join('、') || '未分配' }}。</p>
        <button class="primary" type="submit" :disabled="busy || !!groupError || !roles.length || !username.trim()">发送邀请</button>
      </form>
      <RequestFeedback :error="error" :notice="notice" />
      <p v-if="!busy && !error && !invitations.length" class="muted">暂无待处理邀请。<template v-if="!workspaceId">请让管理员用你的用户名发出邀请，然后刷新。</template></p>
      <article v-for="item in invitations" :key="item.id">
        <strong>{{ workspaceId ? item.username : item.workspaceName }}</strong>
        <p>角色为 {{ labels(item.roles, item.customRoleNames) }}，受众组为 {{ item.audienceGroups.join('、') || '未分配' }}。</p>
        <p class="muted">{{ Date.parse(item.expiresAt) <= Date.now() ? '已过期' : '有效期至' }} {{ timezone ? distributionTime(item.expiresAt, timezone) + ' · ' + timezone : new Date(item.expiresAt).toLocaleString() }}</p>
        <div class="inline-form">
          <template v-if="workspaceId">
            <button class="secondary" type="button" :disabled="busy" @click="change(item, 'reissue')">重发邀请</button>
            <button v-if="revokeId !== item.id" class="secondary" type="button" :disabled="busy" @click="revokeId = item.id">撤销邀请</button>
            <template v-else>
              <button class="secondary danger-button" type="button" :disabled="busy" @click="change(item, 'revoke')">确认撤销 {{ item.username }} 的邀请</button>
              <button class="quiet" type="button" :disabled="busy" @click="revokeId = ''">取消</button>
            </template>
          </template>
          <button v-else class="primary" type="button" :disabled="busy" @click="change(item, 'accept')">接受邀请</button>
        </div>
      </article>
      <div v-if="page || hasMore" class="inline-form">
        <button type="button" class="secondary" :disabled="busy || !page" @click="run(() => read(page - 1))">上一页</button>
        <button type="button" class="secondary" :disabled="busy || !hasMore" @click="run(() => read(page + 1))">下一页</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.invitations { margin-top: 20px; overflow-wrap: anywhere; }
.invitations article { margin: 14px 0; padding-top: 14px; border-top: 1px solid #dfe4e8; }
.invitations p { margin: 8px 0; }
.invitations.inbox { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 14px; border: 0; padding: 10px 0; }
.inbox .plan-summary__heading { display: contents; }
.inbox h2 { font-size: 14px; font-weight: 550; }
.inbox p { font-size: 13px; }
.inbox .secondary { order: 1; margin-left: auto; color: var(--accent); border: none; }
</style>
