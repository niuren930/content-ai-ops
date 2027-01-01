<script setup lang="ts">
import { computed, inject, onBeforeUnmount, ref, watch } from 'vue'
import type { PlatformApi } from '../api/platform'
import type { AssetFile, AssetVersion, MetadataSuggestion } from '../types/api'
import { contentCatalogKey } from '../composables/useContentTypes'
import { errorMessageOf } from '../api/feedback'
import { typeLabel } from '../constants/contentDictionary'

/** 仅供已明确选择修订来源和版本文件的制作人使用。 */
const props = defineProps<{
  /** 当前空间的已登录接口。 */
  api: PlatformApi
  /** 页面所在空间。 */
  workspaceId: string
  /** 当前目标资产。 */
  assetId: string
  /** 部署方已选择的运行方式。 */
  mode: 'RULES' | 'MODEL'
  /** 本人可读的修订来源。 */
  source?: AssetVersion
  /** 本次已勾选且可读的文件。 */
  files: AssetFile[]
  /** 登记时冻结建议操作。 */
  busy: boolean
}>()
const emit = defineEmits<{
  /** 只有用户选中的字段可以带入，实际登记仍走原提交入口。 */
  apply: [result: MetadataSuggestion, summary: boolean, type: boolean, tags: string[]]
}>()
/** 禁用的空间类型不在建议里重新启用。 */
const catalog = inject(contentCatalogKey, null)
/** 显式选择单份资料，不合并多个来源。 */
const fileId = ref('')
/** 结果与勾选只在当前来源有效。 */
const result = ref<MetadataSuggestion>()
/** 默认不采纳任何建议。 */
const summary = ref(false)
/** 类型采纳会更新业务字段定义，须用户明确选择。 */
const type = ref(false)
/** 独立勾选的关键词。 */
const tags = ref<string[]>([])
/** 失败提示不覆盖原表单。 */
const failure = ref('')
/** 只有最新请求可以展示结果。 */
let request: AbortController | undefined
/** 正在等待推理。 */
const pending = ref(false)
/** 仅对同一版本已获许可且仍扫描通过的文件展示入口。 */
const choices = computed(() => props.files.filter(file => file.workspaceId === props.workspaceId && file.assetId === props.assetId
  && file.securityStatus === 'CLEAN' && file.lifecycleStatus !== 'DELETED' && file.lifecycleStatus !== 'ARCHIVED'
  && props.source?.content.fileIds.includes(file.fileId)))
/** 当前原件状态或目标发生变化时不复用旧结果。 */
const current = computed(() => choices.value.find(file => file.fileId === fileId.value))
/** 使用服务端时间作最终判定，不以客户端时钟授权。 */
const eligible = computed(() => props.source?.workspaceId === props.workspaceId && props.source.assetId === props.assetId
  && props.source.status !== 'WITHDRAWN' && props.source.licenseStatus === 'VERIFIED'
  && props.source.content.sourceLicense.purposes.includes('AI_METADATA'))
/** 与当前目录精确匹配的资料类型。 */
const rule = computed(() => catalog?.rules.value.find(item => item.code === result.value?.advice.typeCode))
/** 标签按服务端去重后的顺序标明正文位置。 */
const positions = computed(() => result.value?.advice.evidence.filter(item => item.field === 'TAG') ?? [])
/** 丢弃不能再用于当前版本的结果，同时中断网络等待。 */
function clear() {
  request?.abort()
  request = undefined
  result.value = undefined
  summary.value = type.value = pending.value = false
  tags.value = []
  failure.value = ''
}
watch(choices, files => {
  if (!files.some(file => file.fileId === fileId.value)) fileId.value = files.length === 1 ? files[0]!.fileId : ''
}, { immediate: true, flush: 'sync' })
watch([() => props.source, () => props.workspaceId, () => props.assetId, () => props.mode, eligible, current, () => catalog?.rules.value], clear, { flush: 'sync' })
onBeforeUnmount(clear)
/** 手动触发，不在选择文件、输入字段或页面载入时发送模型请求。 */
async function generate() {
  if (!props.source || !eligible.value || !current.value || pending.value || props.busy) return
  clear()
  const job = new AbortController()
  request = job
  pending.value = true
  try {
    const row = await props.api.suggestMetadata(props.workspaceId, props.assetId, props.source.id, fileId.value, job.signal)
    if (job.signal.aborted) return
    if (row.versionId !== props.source.id || row.fileId !== fileId.value || !row.id || row.engine !== props.mode)
      throw new Error('整理结果与当前来源不符，请重新打开版本。')
    result.value = row
  } catch (error) {
    if (!job.signal.aborted) failure.value = errorMessageOf(error, '暂时无法整理，请手工填写。')
  } finally { if (!job.signal.aborted) pending.value = false }
}
</script>

<template>
  <section class="suggestions" aria-label="辅助整理">
    <strong>{{ mode === 'MODEL' ? 'AI 辅助整理' : '本地规则整理' }}</strong>
    <p v-if="!source">选择修订来源并勾选本次沿用的文件，可为新稿推荐摘要、标签和资料类型。</p>
    <p v-else-if="!eligible">修订来源需要已核验的「AI 辅助整理」用途。未获许可时请手工填写。</p>
    <p v-else-if="!choices.length">请勾选修订来源中已通过扫描的文件。</p>
    <template v-else>
      <p>仅提取 v{{ source.number }} 中一份附件的正文，最多 4,000 字。{{ mode === 'MODEL' ? '将正文片段和可选类型发给部署方配置的本机模型。' : '依照原句和词频整理，不调用模型。' }}</p>
      <div class="controls">
        <label>整理依据<select v-model="fileId" :disabled="busy">
          <option value="" disabled>选择一份附件</option>
          <option v-for="file in choices" :key="file.fileId" :value="file.fileId">{{ file.originalName }} · {{ file.fileId.slice(0, 8) }}</option>
        </select></label>
        <button v-if="!pending" class="secondary" type="button" :disabled="busy || !current" @click="generate">{{ result ? '重新生成建议' : '生成整理建议' }}</button>
        <button v-else class="quiet" type="button" @click="clear">停止等待</button>
      </div>
      <p v-if="pending" role="status">正在整理，停止等待不会撤回已发出的请求。</p>
      <p v-if="failure" role="alert">{{ failure }}</p>
      <fieldset v-if="result" :disabled="busy">
        <legend>选择要带入新稿的建议</legend>
        <p>{{ result.model }}<template v-if="mode === 'MODEL'"> · 模型自评 {{ result.advice.evidence[0]?.confidence }}/100，请核对原件</template>{{ result.truncated ? ' · 只参考了部分正文' : '' }}</p>
        <label class="option"><input v-model="summary" type="checkbox" />摘要 · {{ result.advice.summary }}（正文第 {{ result.advice.evidence[0]?.start }} 字起）</label>
        <label v-if="result.advice.typeCode && rule?.enabled !== false" class="option"><input v-model="type" type="checkbox" />资料类型 · {{ typeLabel(result.advice.typeCode, rule) }}</label>
        <div v-if="result.advice.tags.length" class="tags">
          <label v-for="(tag, i) in result.advice.tags" :key="tag" class="option"><input v-model="tags" type="checkbox" :value="tag" />{{ tag }} · 第 {{ positions[i]?.start }} 字</label>
        </div>
        <p>勾选的摘要和类型会替换对应输入，标签会合并。带入后可继续编辑，确认登记时才保存。</p>
        <div class="controls">
          <button class="secondary" type="button" :disabled="!summary && !type && !tags.length" @click="emit('apply', result, summary, type, tags)">带入选中项</button>
          <button class="quiet" type="button" @click="clear">放弃建议</button>
        </div>
      </fieldset>
    </template>
  </section>
</template>

<style scoped>
.suggestions, fieldset { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; min-width: 0; overflow-wrap: anywhere; }
.suggestions { padding: 16px; background: var(--soft); border-radius: 12px; }
p { font-size: 13px; color: var(--muted); margin: 0; }
[role=alert] { color: #aa3025; }
.controls, .tags, .option { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.controls { align-items: end; }
.controls label { min-width: 0; max-width: 100%; }
select { min-width: 0; max-width: 100%; }
.option { flex-wrap: nowrap; text-align: left; cursor: pointer; }
.option input { flex: none; width: auto; }
.tags .option { padding: 6px 10px; border: 1px solid var(--line); border-radius: 8px; background: var(--paper); }
</style>
