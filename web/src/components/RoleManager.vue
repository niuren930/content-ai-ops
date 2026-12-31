<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import type { PlatformApi } from '../api/platform'
import { errorMessageOf } from '../api/feedback'
import type { CustomRole, Member, RoleCatalog, RoleDraft, WorkspacePermission, WorkspaceRole } from '../types/api'
import { permissionLabels, roleOptions } from '../constants/memberRoles'
import UiIcon from './UiIcon.vue'

const props = defineProps<{
  /** 当前管理员已获授权的空间。 */
  workspaceId: string
  /** 当前会话接口。 */
  api: PlatformApi
  /** 后端返回的权限矩阵与自定义角色。 */
  catalog: RoleCatalog
  /** 当前空间已完整读取的成员。 */
  members: Member[]
  /** 成员清单更新时不依赖旧关联数量。 */
  pending: boolean
}>()
const emit = defineEmits<{
  refresh: []
  changed: [code: WorkspaceRole]
  members: [code: WorkspaceRole]
  busy: [value: boolean]
}>()
/** 编辑快照独立于列表，后台更新不能改变提交的锁版本。 */
const source = ref<CustomRole>()
const draft = ref<RoleDraft>()
const removing = ref<CustomRole>()
const template = ref<WorkspaceRole | ''>('')
const confirmed = ref(false)
const saving = ref(false)
const message = ref('')
const error = ref('')
const nameInput = ref<HTMLInputElement>()
let live = true
onBeforeUnmount(() => { live = false })

/** 将权限按实际工作流程组织，成员管理权不可复制。 */
const groups: { title: string; codes: WorkspacePermission[] }[] = [
  { title: '内容和文件', codes: ['ASSET_READ','ASSET_WRITE','FILE_READ','FILE_WRITE','ASSET_REVIEW','ASSET_PUBLISH','ASSET_WITHDRAW'] },
  { title: '协作任务', codes: ['WORK_ORDER_READ','WORK_ORDER_CREATE','WORK_ORDER_MANAGE','WORK_ORDER_EXECUTE','WORK_ORDER_REVIEW'] },
  { title: '内容计划', codes: ['PLAN_READ','PLAN_MANAGE','COVERAGE_RUN','GAP_READ','GAP_MANAGE'] },
  { title: '分发和领取', codes: ['RELEASE_READ','RELEASE_MANAGE','RELEASE_CONTROL','CLAIM_READ','CLAIM_USE'] },
  { title: '反馈和治理', codes: ['FEEDBACK_CREATE','FEEDBACK_READ','FEEDBACK_MANAGE','EXPORT_DATA','WORKSPACE_VIEW_AUDIT'] },
]
/** 范围收窄时显式提示冲突，不悄悄丢弃已选权限。 */
const conflicts = computed(() => draft.value?.scope === 'RELATED'
  ? draft.value.permissions.filter(code => !props.catalog.relatedPermissions.includes(code)) : [])
const used = computed(() => source.value ? assigned(source.value.code) : 0)
const invalid = computed(() => !draft.value?.name.trim() || !draft.value.permissions.length || conflicts.value.length > 0
  || saving.value || props.pending || (used.value > 0 && !confirmed.value))

/** 含停用成员的已有分配也会在恢复后生效。 */
function assigned(code: WorkspaceRole) {
  return props.members.filter(member => member.roles.includes(code)).length
}

/** 从空白、内置角色或自定义角色建立独立草稿。 */
async function edit(role?: CustomRole, copy = false) {
  if (role) template.value = ''
  source.value = copy ? undefined : role
  removing.value = undefined
  confirmed.value = false
  error.value = message.value = ''
  const preset = !role && template.value ? template.value : undefined
  const permissions = role ? [...role.permissions] : preset
    ? (props.catalog.builtIns[preset] ?? []).filter(code => code !== 'WORKSPACE_MANAGE_MEMBERS') : []
  const label = role?.name ?? roleOptions.find(item => item.value === preset)?.label
  draft.value = {
    name: source.value ? source.value.name : label ? label.slice(0, 59) + ' 副本' : '',
    description: role?.description ?? '',
    permissions, enabled: source.value?.enabled ?? true,
    scope: role?.scope ?? (preset && !['REVIEWER','PRODUCER','CONSUMER'].includes(preset) ? 'WORKSPACE' : 'RELATED'),
    lockVersion: source.value?.lockVersion,
  }
  await nextTick()
  nameInput.value?.focus()
  nameInput.value?.select()
}

/** 保存或删除后重读目录，发生冲突时保留草稿供核对。 */
async function submit(deletion?: CustomRole) {
  if (saving.value || props.pending || (deletion ? deletion.id !== removing.value?.id || deletion.lockVersion !== removing.value.lockVersion || assigned(deletion.code) : invalid.value)) return
  const workspace = props.workspaceId
  saving.value = true
  emit('busy', true)
  error.value = message.value = ''
  try {
    let code: WorkspaceRole
    if (deletion) {
      await props.api.deleteRole(workspace, deletion)
      code = deletion.code
    } else {
      const data = draft.value!
      const saved = await props.api.saveRole(workspace, { ...data, name: data.name.trim(), description: data.description.trim() }, source.value?.id)
      code = saved.code
    }
    if (!live || workspace !== props.workspaceId) return
    message.value = deletion ? '角色已删除' : source.value ? '已更新角色，关联成员的权限会在下次请求生效。' : '已创建角色，可在成员列表或邀请时分配。'
    draft.value = removing.value = source.value = undefined
    template.value = ''
    emit('changed', code)
  } catch (cause) {
    if (live) error.value = errorMessageOf(cause, '角色保存失败，请刷新后核对')
  } finally {
    if (live) {
      saving.value = false
      emit('busy', false)
    }
  }
}
</script>

<template>
  <section class="roles" :aria-busy="saving">
    <div v-if="!draft" class="tools">
      <h2>自定义角色</h2>
      <select v-model="template" aria-label="创建角色的起点" :disabled="saving">
        <option value="">从空白开始</option>
        <option v-for="role in roleOptions.filter(item => item.value !== 'ADMIN')" :key="role.value" :value="role.value">复制{{ role.label }}权限</option>
      </select>
      <button class="primary" :disabled="saving" @click="edit()"><UiIcon name="plus" />新建角色</button>
      <button class="quiet" aria-label="刷新角色" title="刷新角色" :disabled="saving || pending" @click="removing = undefined; error = message = ''; emit('refresh')"><UiIcon name="refresh" /></button>
    </div>
    <p v-if="message" class="notice saved" role="status">{{ message }}</p>
    <template v-if="!draft">
      <p v-if="!catalog.customRoles.length" class="muted">例如，为剪辑师开放个人素材和受派任务，保留独立审核。</p>
      <article v-for="item in catalog.customRoles" :key="item.id">
        <div>
          <h3>{{ item.name }} <small v-if="!item.enabled">已停用</small></h3>
          <p v-if="item.description">{{ item.description }}</p>
          <details>
            <summary>{{ item.scope === 'RELATED' ? '本人及受派' : '整个空间' }} · {{ item.permissions.length }} 项权限</summary>
            <p>{{ item.permissions.map(code => permissionLabels[code]).join('、') }}</p>
          </details>
        </div>
        <div class="actions">
          <button type="button" class="quiet" :disabled="pending || saving" @click="emit('members', item.code)">{{ pending ? '核对中' : assigned(item.code) + ' 位成员' }}</button>
          <button class="secondary" :disabled="saving" @click="edit(item)">编辑</button>
          <button class="quiet" :disabled="saving" @click="edit(item, true)">复制</button>
          <button v-if="!pending && !assigned(item.code)" class="quiet danger" :disabled="saving" @click="removing = item; error = ''">删除</button>
        </div>
        <div v-if="removing?.id === item.id" class="confirm">
          确定删除「{{ item.name }}」？删除后无法恢复。
          <button class="secondary" :disabled="saving" @click="removing = undefined">取消</button>
          <button class="secondary danger" :disabled="saving" @click="submit(item)">确认删除</button>
        </div>
      </article>
    </template>
    <form v-else @submit.prevent="submit()" @input="confirmed = false">
      <h2>{{ source ? '编辑角色' : '新建角色' }}</h2>
      <fieldset :disabled="saving">
        <div class="fields">
          <label>角色名称<input ref="nameInput" v-model="draft.name" maxlength="64" required placeholder="例如，视频剪辑师" /></label>
          <label>职责说明<input v-model="draft.description" maxlength="240" placeholder="选填，分配时可见" /></label>
        </div>
        <label class="choice"><input type="checkbox" v-model="draft.enabled" />启用此角色</label>
        <p v-if="!draft.enabled" class="muted">停用后保留成员关联，暂停授予此角色的全部权限。</p>
        <h3>数据访问范围</h3>
        <p v-if="!source && template === 'PUBLISHER'" class="notice">复制发布权限后，请核对制作单范围。选择整个空间后可查看所有制作单。</p>
        <div class="actions">
          <label class="choice"><input type="radio" v-model="draft.scope" value="RELATED" />本人及受派</label>
          <label class="choice"><input type="radio" v-model="draft.scope" value="WORKSPACE" />整个空间</label>
        </div>
        <p class="muted">{{ draft.scope === 'RELATED' ? '仅查看自己创建、领取、提交或受派的内容。标有「全空间」的操作需要更大范围。' : '仅对本角色授予的操作扩大范围。受派审核、防止自审和领取受众限制仍生效。' }}</p>
        <h3>操作权限 · 已选 {{ draft.permissions.length }} 项</h3>
        <p class="muted">按需勾选读取和操作权限。关闭的模块和成员禁止项优先，角色不能授予成员管理权。</p>
        <section v-for="group in groups" :key="group.title" class="group">
          <strong>{{ group.title }}</strong>
          <div class="choices">
            <label class="choice" v-for="code in group.codes" :key="code">
              <input v-model="draft.permissions" type="checkbox" :value="code"
                :disabled="draft.scope === 'RELATED' && !catalog.relatedPermissions.includes(code) && !draft.permissions.includes(code)" />
              {{ permissionLabels[code] }}
              <small v-if="draft.scope === 'RELATED' && !catalog.relatedPermissions.includes(code)">全空间</small>
            </label>
          </div>
        </section>
      </fieldset>
      <p v-if="conflicts.length" role="alert">请取消{{ conflicts.map(code => permissionLabels[code]).join('、') }}，或选择整个空间。</p>
      <p v-if="source" class="muted">修改后，使用此角色的未接受邀请需要重新签发。</p>
      <label v-if="used" class="choice"><input type="checkbox" v-model="confirmed" @input.stop :disabled="saving" />确认将变更应用到 {{ used }} 位关联成员</label>
      <div class="actions">
        <button type="submit" class="primary" :disabled="invalid">{{ saving ? '保存中…' : '保存角色' }}</button>
        <button type="button" class="secondary" :disabled="saving" @click="draft = undefined; error = ''">取消</button>
      </div>
    </form>
    <p v-if="error" role="alert">{{ error }}</p>
  </section>
</template>

<style scoped>
.roles { margin-bottom: 30px; overflow-wrap: anywhere; }
.tools, .actions, article, .confirm, .choice { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.tools { margin-bottom: 16px; }
.saved { background: #f3f4ff; color: #3e419e; border-color: #d7dcff; }
.tools h2 { margin-right: auto; }
.tools select { width: auto; max-width: 100%; }
article { padding: 16px 0; border-top: 1px solid var(--line); }
article > div:first-child { flex: 1 1 240px; min-width: 0; }
article p, summary, small { color: var(--muted); margin: 4px 0; font-size: 13px; }
.confirm { width: 100%; padding: 12px; background: var(--soft); }
fieldset { min-width: 0; border: 0; padding: 0; margin: 16px 0; }
.fields, .choices { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,210px),1fr)); gap: 8px 16px; }
.fields { margin-bottom: 12px; }
fieldset h3 { margin: 20px 0 8px; }
.choice { flex-wrap: nowrap; gap: 7px; min-height: 34px; font-weight: 400; }
.choice input { width: 16px; min-height: 16px; margin: 0; flex: none; }
.choice:has(input:disabled) { color: var(--muted); }
.choice small { font-size: 11px; }
.group { border-top: 1px solid var(--line); padding: 12px 0; }
.choices { margin-top: 6px; }
.danger, [role=alert] { color: #aa3540; }
form > .actions, [role=alert] { margin-top: 16px; }
@media (max-width: 600px) {
  .tools { display: grid; grid-template-columns: minmax(0, 1fr) auto; }
  .tools .quiet { grid-row: 1; grid-column: 2; justify-self: end; }
  .tools select { width: 100%; min-width: 0; }
  .choices { grid-template-columns: repeat(2,minmax(0,1fr)); gap: 6px; font-size: 13px; }
}
</style>
