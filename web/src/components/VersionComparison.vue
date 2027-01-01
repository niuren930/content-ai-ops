<script setup lang="ts">
import { computed, ref } from 'vue'
import { workspaceTime } from '../api/time'
import { channelLabel, dictionaryLabel, itemLabel, licensePurposes, typeLabel } from '../constants/contentDictionary'
import type { AssetFile, AssetVersion } from '../types/api'

/** 只比较本次已加载且可读的版本元数据。没有文件权限时不查询或展示附件名称。 */
const props = defineProps<{
  /** 用户正在查看的版本。 */
  selected: AssetVersion
  /** 已通过当前成员授权的分页结果。 */
  versions: AssetVersion[]
  /** 当前正式版可作为默认比较对象。 */
  currentId?: string | null
  /** 仅传入有权读取的附件列表。 */
  files: AssetFile[]
  /** 两侧使用同一空间时区。 */
  timezone: string
}>()
/** 仅在需要时渲染差异，切换选中版本由上层销毁旧比较状态。 */
const open = ref(false)
/** 手动选择优先于修订来源和当前正式版。 */
const chosen = ref('')
/** 比较时再次限定工作空间和内容归属。 */
const candidates = computed(() => props.versions.filter(row => row.workspaceId === props.selected.workspaceId
  && row.assetId === props.selected.assetId && row.id !== props.selected.id))
/** 优先比较修订来源，缺失时明确展示实际选中的对照版本号。 */
const base = computed(() => candidates.value.find(row => row.id === chosen.value)
  ?? candidates.value.find(row => row.id === props.selected.previousVersionId)
  ?? candidates.value.find(row => row.id === props.currentId)
  ?? candidates.value.find(row => row.number < props.selected.number) ?? candidates.value[0])
/** 附件按真实标识区分，避免同名异文看起来相同。 */
function attachment(id: string) {
  const file = props.files.find(row => row.workspaceId === props.selected.workspaceId && row.assetId === props.selected.assetId && row.fileId === id)
  return (file?.originalName ?? '附件') + ' · ' + id.slice(0, 8)
}
/** 用独立键比较每个自定义字段。多值字段按集合比较，不把排序差异当作改动。 */
function facts(version: AssetVersion) {
  const content = version.content
  const source = content.sourceLicense
  const rows = new Map<string, string[]>([
    ['标题', [content.title]], ['版本摘要', [content.summary ?? '']], ['类型与配置版本', [typeLabel(content.typeCode, content.typeRule)]],
    ['附件', [...content.fileIds].sort()], ['标签', [...content.tags].sort()],
    ['审核要求', (content.acceptanceItems ?? []).map(code => itemLabel(code, content.typeRule) + ' · ' + code).sort()],
    ['来源类型', [source.sourceType]], ['来源名称', [source.sourceName]], ['作者或机构', [source.author]],
    ['取得方式', [source.acquisitionMethod]], ['取得时间', [source.acquiredAt ?? '']], ['出处', [source.reference]],
    ['许可证据', [source.evidence]], ['用途', [...source.purposes].sort()], ['受众', [...source.audiences].sort()],
    ['渠道', [...source.channels].sort()], ['地域', [...source.regions].sort()],
    ['许可开始', [source.validFrom ?? '']], ['许可结束（不含）', [source.validUntil ?? '']],
  ])
  for (const [name, value] of Object.entries(content.businessFields ?? {})) rows.set('业务字段 · ' + name, [value])
  return rows
}
/** 只显示实际变化的字段，缺失值与空数组用清晰文案表示。 */
const differences = computed(() => {
  if (!base.value || !open.value) return []
  const before = facts(base.value)
  const after = facts(props.selected)
  return [...new Set([...before.keys(), ...after.keys()])]
    .filter(key => JSON.stringify(before.get(key)) !== JSON.stringify(after.get(key)))
    .map(key => ({ key, before: display(key, before.get(key)), after: display(key, after.get(key)) }))
})
/** 不把来源、证据或自定义值渲染成可点击链接或 HTML。 */
function display(key: string, values?: string[]) {
  if (!values?.length || !values[0]) return '未填写'
  if (key === '附件') return values.map(attachment).join('、')
  if (key === '渠道') return values.map(channelLabel).join('、')
  if (key === '用途') return values.map(code => dictionaryLabel(licensePurposes, code)).join('、')
  if (['取得时间','许可开始','许可结束（不含）'].includes(key)) return workspaceTime(values[0], props.timezone)
  return values.join('、')
}
</script>

<template>
  <div v-if="base" class="compare">
    <button class="quiet" type="button" :aria-expanded="open" @click="open = !open">{{ open ? '收起版本对比' : '对比版本' }}</button>
    <section v-if="open" aria-label="版本对比">
      <label>对照版本<select :value="base.id" @change="chosen = ($event.target as HTMLSelectElement).value">
        <option v-for="row in candidates" :key="row.id" :value="row.id">v{{ row.number }} · {{ row.content.title }}</option>
      </select></label>
      <p class="muted">从 v{{ base.number }} 到 v{{ selected.number }} · {{ differences.length }} 处变更。仅比较已加载版本的登记信息和附件标识，正文请分别核对。</p>
      <dl><div v-for="row in differences" :key="row.key">
        <dt>{{ row.key }}</dt><dd><small>v{{ base.number }}</small>{{ row.before }}</dd><dd><small>v{{ selected.number }}</small>{{ row.after }}</dd>
      </div></dl>
    </section>
  </div>
</template>

<style scoped>
.compare { margin-block: 10px; overflow-wrap: anywhere; }
.quiet { color: var(--accent); }
section { padding: 16px; background: var(--soft); border-radius: 12px; }
label { max-width: 32rem; grid-template-columns: minmax(0,1fr); }
dl { margin: 0; }
dl div { display: grid; grid-template-columns: 1fr 2fr 2fr; gap: 12px; border-top: 1px solid var(--line); padding: 10px 0; }
dt { font-weight: 600; }
dd { margin: 0; white-space: pre-wrap; }
small { color: var(--muted); margin-right: 8px; }
@media(max-width: 680px) { dl div { grid-template-columns: minmax(0,1fr); gap: 4px; } }
</style>
