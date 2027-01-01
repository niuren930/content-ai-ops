<script setup lang="ts">
import SavedAssetFilters from './SavedAssetFilters.vue'
import { workspaceTime } from '../api/time'
import { computed, defineAsyncComponent, nextTick, ref, watch } from 'vue'
import AssetViewer from './AssetViewer.vue'
import { useAssetPreviews } from '../composables/useAssetPreviews'
import { fileExtension } from './uploadFiles'
import UiIcon from './UiIcon.vue'
import UiPager from './UiPager.vue'
import AssetActions from './AssetActions.vue'
import AssetDetailPanel from './AssetDetailPanel.vue'
import AssetPublication from './AssetPublication.vue'
import { publicationLabels, useAssetCatalog } from '../composables/useAssetCatalog'
import type { PlatformApi } from '../api/platform'
import type { Asset, AssetFile, AssetFolder, Member, TeamFolder } from '../types/api'

/** 用户主动切换后才加载正文检索，不把输入写入目录筛选。 */
const FileTextSearch = defineAsyncComponent(() => import('./FileTextSearch.vue'))
/** 单独保留目录状态，搜索不会修改上传位置。 */
const searchingText = ref(false)

/** 目录工具只在进入内容库后加载。 */
const AssetOrganizer = defineAsyncComponent(() => import('./AssetOrganizer.vue'))

const props = withDefaults(defineProps<{
  /** 连接服务端时按空间范围查询整个目录。 */
  api?: PlatformApi
  /** 空间日期与概览、详情保持一致。 */
  timezone?: string
  /** 当前目录所属空间，切换时由外壳重建面板。 */
  workspaceId?: string
  /** 从首页或其他业务页带入当前空间的标题搜索。 */
  initialQuery?: string
  /** 消息指定的版本入口编号，仅用于打开对应资产的版本分区。 */
  versionEntry?: number
  /** 当前空间的成员身份和可用受众。 */
  member?: Member
  /** 受众组输入建议来自已授权的成员列表。 */
  members?: Member[]
  /** 远程详情独立于列表，加载中为空。 */
  detailAsset?: Asset | null
  /** 无权限、已撤回或网络异常时提供返回和重试入口。 */
  detailError?: string
  /** 文件读取权限独立于资产读取权限。 */
  canReadFiles?: boolean
  /** 简洁模式默认收起文件的技术信息。 */
  simple?: boolean
  assets: Asset[]
  selectedAssetId: string
  /** 文件列表故障不阻断详情与版本。 */
  assetFilesError?: string
  assetFiles: AssetFile[]
  assetFilesHasMore: boolean
  busy: boolean
  fileBusy: boolean
  canCreate?: boolean
  canUpload?: boolean
}>(), { canReadFiles: true })

const emit = defineEmits<{
  (event: 'retryDetail'): void
  (event: 'renamed', asset: Asset): void
  (event: 'createAsset', title: string, folderId?: string): void
  (event: 'selectAsset', assetId: string): void
  (event: 'refreshAssetFiles'): void
  (event: 'uploadAssetFile', assetId: string, file: File): void
  (event: 'loadMoreAssetFiles'): void
  (event: 'downloadAssetFile', file: AssetFile): void
}>()

const { marks, markError, changing, favorite, extension, label, query, filter, scope, sort, items, page, size, hasMore, loading, error, retry, clearFilters } = useAssetCatalog(props)
const { covers, thumbs, slides, failure: previewError, attempt: previewAttempt } = useAssetPreviews(props, items, computed(() => loading.value || !!error.value))
/** 内容库只挂一个阅读器，翻页时沿用当前筛选顺序。 */
const viewer = ref<InstanceType<typeof AssetViewer>>()

/** 未生成缩略图时，以文件类型区分文档与空白草稿。 */
function formatTag(id: string) {
  return fileExtension(covers.value.get(id)?.originalName ?? '').toUpperCase().slice(0, 5) || '文件'
}

/** 封面和标题分别用于快速预览和管理内容。 */
function openPreview(id: string) {
  const file = covers.value.get(id)
  if (file) viewer.value?.open(file)
}

/** 翻页定位新结果，返回时优先定位原内容。异步期间用户已转到别处则保留新焦点。 */
const results = ref<HTMLElement>()
const searchInput = ref<HTMLInputElement>()
let focusTarget: string | undefined

/** 仅用户主动翻页时定位结果，输入搜索或切换筛选仍由原控件持有焦点。 */
function changePage(value: number) {
  focusTarget = ''
  page.value = value
}

watch([() => props.selectedAssetId, loading], ([id, pending], [previous]) => {
  if (id) {
    focusTarget = undefined
    return
  }
  if (previous) focusTarget = previous
  if (pending || focusTarget === undefined) return
  const assetId = focusTarget
  focusTarget = undefined
  const active = document.activeElement
  if (active && active !== document.body && active !== results.value?.closest('main') && !results.value?.contains(active)) return
  if (!assetId) {
    results.value?.focus()
    return
  }
  const original = Array.from(results.value?.querySelectorAll<HTMLButtonElement>('[data-asset-id]') ?? [])
    .find(button => button.dataset.assetId === assetId && !button.disabled)
  ;(original ?? searchInput.value)?.focus()
}, { flush: 'post' })

/** 只在身份与工作空间一致且能读取附件时提供正文搜索。 */
const canSearchText = computed(() => props.canReadFiles && props.member?.status === 'ACTIVE' && props.member.workspaceId === props.workspaceId && !!props.api && !!props.workspaceId)
watch([canSearchText, () => props.member?.userId, () => props.workspaceId], () => { searchingText.value = false })
/** 下拉选项与本机筛选校验共用同一份后缀白名单。 */
const extensions = ['pdf','docx','pptx','xlsx','csv','txt','md','png','jpg','jpeg','webp','mp4','mp3','wav']
/** 文件权限变动会影响文件名检索和后缀过滤，重新按当前权限读取目录。 */
watch(() => props.canReadFiles, allowed => {
  if (!allowed) extension.value = ''
  retry.value++
})
/** 相同条件重新套用时也要重新向服务端复核。 */
function applySavedFilter() {
  page.value = 0
  retry.value++
}
const grid = ref(false)
/** 个人文件夹与详情路由分离，返回列表时保留目录和选择。 */
const folder = ref<AssetFolder>()
/** 共享路径和个人目录互斥，快速上传只传当前有效目标。 */
const team = ref<TeamFolder[]>([])
const teamFolder = computed(() => team.value.find(item => 'team:' + item.id === scope.value))
const parent = computed(() => team.value.find(item => item.id === teamFolder.value?.parentId))
const target = computed(() => teamFolder.value ? { ...teamFolder.value, id: scope.value } : folder.value)
const position = computed(() => target.value?.name ?? ({ mine: '我创建的', unfiled: '未归类', recent: '最近访问', favorites: '我的收藏' } as Record<string, string>)[scope.value] ?? '全部内容')
const directoryOpen = ref(false)
const selecting = ref(false)
/** 手机端允许继续选子目录；进入叶子后收起目录，把结果留在视口内。 */
watch(scope, path => {
  const row = teamFolder.value
  directoryOpen.value = directoryOpen.value && path.startsWith('team:') && !!row && team.value.some(child => child.parentId === row.id)
})
/** 通过路径返回上级时清空旧个人目录快照。 */
function go(path: string) {
  folder.value = undefined
  scope.value = path
}
const selected = ref<Asset[]>([])
const saving = ref(false)
const selectedIds = computed(() => new Set(selected.value.map(item => item.id)))

/** 列表和网格采用同一选择规则。 */
function toggleSelection(asset: Asset) {
  if (saving.value) return
  if (selectedIds.value.has(asset.id)) selected.value = selected.value.filter(item => item.id !== asset.id)
  else if (selected.value.length < 100) selected.value.push(asset)
}

/** 撤回内容不能进入详情，仍可管理个人归类。 */
function inactive(asset: Asset) {
  return selecting.value ? saving.value || (selected.value.length >= 100 && !selectedIds.value.has(asset.id)) : asset.status === 'WITHDRAWN'
}

/** 整理状态下点击标题只切换勾选，不跳转内容详情。 */
function activate(asset: Asset) {
  if (selecting.value) toggleSelection(asset)
  else emit('selectAsset', asset.id)
}
const title = ref('')
/** 提供快速上传时，空白草稿按需展开。 */
const creating = ref(false)
const titleInput = ref<HTMLInputElement>()

/** 保留收起前的草稿，展开后直接输入。 */
async function toggleCreate() {
  creating.value = !creating.value
  if (creating.value) {
    await nextTick()
    titleInput.value?.focus()
  }
}
/** 远程模式必须使用已鉴权的独立详情，不允许用首批列表猜测结果。 */
const selectedAsset = computed(() => props.api ? props.detailAsset : props.assets.find(item => item.id === props.selectedAssetId))

/** 仅用标题区分装饰图案，不代表真实文件封面或类型。 */
function coverTone(asset: Asset) {
  return ['iris', 'sky', 'apricot'][Array.from(asset.title).reduce((sum, char) => sum + char.charCodeAt(0), 0) % 3]
}

/** 将文件和目标资产一起交给上层，避免上传到上一条资产。 */
function upload(assetId: string, file: File) {
  emit('uploadAssetFile', assetId, file)
}

/** 校验后提交标题，失败保留原输入供同键重试；成功后的工作空间重载会重建面板。 */
function submitAsset() {
  if (!props.canCreate || props.busy) return
  const value = title.value.trim()
  if (!value) return
  if (target.value) emit('createAsset', value, target.value.id)
  else emit('createAsset', value)
}
</script>

<template>
  <section v-show="!selectedAssetId" class="page-section">
    <div class="page-heading">
      <div>
        <h1>内容库</h1>
        <small class="muted">日期按 {{ timezone ?? 'UTC' }} 显示</small>
        <p class="muted">{{ $slots.upload ? '上传文件，或先创建空白草稿。' : canCreate ? '填写标题即可创建草稿。' : '在这里查找和打开团队共享的内容。' }}</p>
      </div>
      <div v-if="props.canCreate" class="asset-create">
        <button v-if="$slots.upload" class="secondary" type="button" :aria-expanded="creating" @click="toggleCreate">
          <UiIcon name="plus" />{{ creating ? '收起新建' : '空白草稿' }}
        </button>
        <slot name="upload" :folder="target" />
        <div v-show="!$slots.upload || creating" class="inline-form">
          <input ref="titleInput" v-model="title" maxlength="512" placeholder="内容标题" aria-label="内容标题" :disabled="props.busy" @keyup.enter="submitAsset" />
          <button class="primary" type="button" :disabled="props.busy || !title.trim()" @click="submitAsset">创建草稿</button>
        </div>
      </div>
    </div>

    <div v-if="canSearchText && !selecting" class="search-modes" role="group" aria-label="查找方式">
      <button type="button" class="quiet" :aria-pressed="!searchingText" @click="searchingText = false">浏览内容库</button>
      <button type="button" class="quiet" :aria-pressed="searchingText" @click="searchingText = true"><UiIcon name="search" />搜正文</button>
    </div>
    <FileTextSearch v-if="canSearchText && searchingText && api && workspaceId" :workspace-id="workspaceId" :api="api" :active="!selectedAssetId"
      :initial-query="query" :file-busy="fileBusy" @detail="emit('selectAsset', $event)" @download="emit('downloadAssetFile', $event)" />
    <button v-if="api && workspaceId && !selecting && !searchingText" class="secondary mobile-directory" type="button" :aria-expanded="directoryOpen" @click="directoryOpen = !directoryOpen">
      <UiIcon name="assets" />{{ directoryOpen ? '收起目录' : '目录与整理' }}
    </button>
    <div v-show="!searchingText" class="library-layout" :class="{ browsing: api && workspaceId && !selecting, opened: directoryOpen }">
    <AssetOrganizer v-if="api && workspaceId" v-model:team="team" :member="member" :members="members" :key="workspaceId" :workspace-id="workspaceId" :api="api"
      :items="items" :pending="loading || !!error" v-model:scope="scope" v-model:folder="folder"
      v-model:selecting="selecting" v-model:selected="selected" v-model:saving="saving" @refresh="retry++" />
    <div class="contents">
    <nav v-if="member && !selecting" class="path" aria-label="内容位置">
      <button v-if="scope" class="quiet" aria-label="全部内容" @click="go('')">全部内容</button>
      <span v-if="teamFolder">团队共享</span>
      <button v-if="parent" :aria-label="parent.name" class="quiet" @click="go('team:' + parent.id)">{{ parent.name }}</button>
      <strong>{{ position }}</strong>
    </nav>
    <div class="asset-filters">
      <div class="search-field">
        <UiIcon name="search" />
        <input ref="searchInput" v-model="query" type="search" maxlength="512" :aria-label="member ? '搜索内容库' : '搜索内容标题'" :placeholder="member ? (canReadFiles ? '标题、标签、业务字段或文件名' : '标题、标签或业务字段') : '搜索内容标题'" />
      </div>
      <select v-model="filter" aria-label="筛选资产状态">
        <option value="">全部状态</option>
        <option v-for="label in publicationLabels" :key="label">{{ label }}</option>
      </select>
      <select v-if="member && canReadFiles" v-model="extension" aria-label="文件类型">
        <option value="">全部类型</option>
        <option v-for="ext in extensions" :key="ext" :value="ext">{{ ext.toUpperCase() }}</option>
      </select>
      <select v-show="scope !== 'recent'" v-model="sort" aria-label="资产排序">
        <option value="NEWEST">最新创建</option>
        <option value="OLDEST">最早创建</option>
        <option value="TITLE">标题升序</option>
      </select>
      <div class="view-switch" role="group" aria-label="资产视图">
        <button type="button" title="列表视图" aria-label="列表视图" :aria-pressed="!grid" @click="grid = false"><UiIcon name="list" /></button>
        <button type="button" title="网格视图" aria-label="网格视图" :aria-pressed="grid" @click="grid = true"><UiIcon name="overview" /></button>
      </div>
    </div>
    <SavedAssetFilters v-if="member?.status === 'ACTIVE' && workspaceId && member.workspaceId === workspaceId && !selecting" :workspace-id="workspaceId" :user-id="member.userId"
      :can-read-files="canReadFiles" :extensions="extensions" v-model:query="query" v-model:label="label" v-model:filter="filter" v-model:sort="sort"
      v-model:extension="extension" @applied="applySavedFilter" />
    <div v-if="label" class="labels active-label"><button type="button" @click="label = ''">标签 · {{ label }} ×</button></div>
    <AssetViewer v-if="api && workspaceId && canReadFiles && !selectedAssetId && slides.length" ref="viewer"
      :api="api" :workspace-id="workspaceId" :files="slides" :thumbs="thumbs" catalog :busy="fileBusy"
      @detail="emit('selectAsset', $event)" @download="emit('downloadAssetFile', $event)" />
    <p v-if="previewError" role="status">{{ previewError }} <button type="button" class="quiet" @click="previewAttempt++">重试预览</button></p>
    <p v-if="markError" role="alert">{{ markError }} <button class="quiet" @click="retry++">重试</button></p>
    <span class="sr-only" role="status" aria-atomic="true">{{ !loading && !error && items.length ? '第 ' + (page + 1) + ' 页，本页 ' + items.length + ' 项内容' : '' }}</span>
    <div ref="results" class="asset-list" tabindex="-1" role="region" :aria-label="'内容库结果，第 ' + (page + 1) + ' 页'" :aria-busy="loading">
      <div v-if="loading" class="empty-state panel" role="status">正在读取内容…</div>
      <div v-else-if="error" class="empty-state panel" role="alert">
        {{ error }}<button type="button" class="secondary" @click="retry++">重新读取</button>
      </div>
      <div v-else-if="!items.length" class="empty-state panel" role="status">
        <UiIcon :name="query || filter || label || extension ? 'search' : 'assets'" />
        <template v-if="query || filter || label || extension">
          <strong>没有匹配的内容</strong>
          <button class="quiet" type="button" @click="clearFilters">清除筛选</button>
        </template>
        <template v-else-if="scope">
          <strong>{{ target ? '这个文件夹还是空的' : scope === 'favorites' ? '点击内容旁的星标，收藏常用资料' : scope === 'recent' ? '打开过的内容会显示在这里' : scope === 'mine' ? '还没有你创建的内容' : '没有未归类的内容' }}</strong>
          <span v-if="folder || (teamFolder && canCreate)">在「全部内容」中选择「批量整理」，即可把内容移到这里。</span>
        </template>
        <template v-else>
          <strong>暂无内容</strong>
          <span>{{ $slots.upload ? '用快速上传添加文件，或新增一份空白草稿。' : canCreate ? '在上方填写标题，创建第一份草稿。' : '团队登记的内容会显示在这里。' }}</span>
        </template>
      </div>
      <div v-else-if="grid" class="asset-grid">
        <article v-for="asset in items" :key="asset.id" class="card-wrap" :class="{ picked: selectedIds.has(asset.id) }">
          <input v-if="selecting" type="checkbox" :checked="selectedIds.has(asset.id)" :aria-label="'选择 ' + asset.title"
            :disabled="saving || (selected.length >= 100 && !selectedIds.has(asset.id))" @change="toggleSelection(asset)" />
          <button type="button" class="asset-card" :data-asset-id="asset.id"
            :disabled="inactive(asset)" @click="activate(asset)">
            <span class="cover" :class="coverTone(asset)" aria-hidden="true">
              <img v-if="thumbs.has(covers.get(asset.id)?.fileId ?? '')" :src="thumbs.get(covers.get(asset.id)!.fileId)" alt="" />
              <span v-else-if="covers.has(asset.id)" class="document">{{ formatTag(asset.id) }}</span>
              <svg v-else viewBox="0 0 116 88" fill="none">
                <path d="M13 20q0-6 6-6h27l10 9h41q6 0 6 6v44H13Z" fill="currentColor" />
                <rect x="26" y="13" width="62" height="55" rx="4" transform="rotate(-8 57 40)" fill="white" opacity=".74" />
                <rect x="26" y="17" width="64" height="54" rx="4" transform="rotate(4 58 44)" fill="white" />
                <path d="m36 26 30 2m-30 4 16 1" stroke="currentColor" stroke-opacity=".45" stroke-width="2.5" stroke-linecap="round"/>
                <path d="M15 37h86q7 0 6 7l-4 28q-1 5-6 5H19q-5 0-6-5L9 44q-1-7 6-7Z" fill="currentColor"/>
                <path d="M15 37h86q7 0 6 7l-4 28q-1 5-6 5H19q-5 0-6-5L9 44q-1-7 6-7Z" fill="white" opacity=".26"/>
                <path d="M24 49h17" stroke="white" stroke-width="4" stroke-linecap="round"/>
              </svg>
            </span>
            <strong>{{ asset.title }}</strong>
            <span class="card-meta"><AssetPublication :asset="asset" /><time :datetime="asset.createdAt">{{ workspaceTime(asset.createdAt, timezone, true) }}</time></span>
          </button>
          <button v-if="!selecting && covers.has(asset.id)" type="button" class="peek"
            :aria-label="'预览 ' + asset.title" @click="openPreview(asset.id)">
            <span><UiIcon name="eye" />预览</span>
          </button>
          <button v-if="!selecting && marks.has(asset.id)" type="button" class="favorite" :aria-pressed="marks.get(asset.id)?.favorite"
                  :aria-label="(marks.get(asset.id)?.favorite ? '取消收藏 ' : '收藏 ') + asset.title" :disabled="!!changing" @click="favorite(asset.id)"><UiIcon name="star" /></button>
          <div v-if="marks.get(asset.id)?.labels.length" class="labels">
                <button v-for="value in marks.get(asset.id)?.labels" :key="value" type="button" :aria-pressed="label === value" @click="label = label === value ? '' : value">{{ value }}</button>
              </div>
          <AssetActions v-if="!selecting" compact :asset="asset" :api="api" :workspace-id="workspaceId" :writable="canCreate" @renamed="emit('renamed', $event)" />
        </article>
      </div>
      <div v-else class="panel table-panel" tabindex="0" role="region" aria-label="资产列表，可横向滚动">
        <table>
          <thead><tr><th>内容标题</th><th>发布状态</th><th>创建时间</th><th v-if="!selecting">操作</th></tr></thead>
          <tbody>
            <tr v-for="asset in items" :key="asset.id" :class="{ picked: selectedIds.has(asset.id) }">
              <td><div class="asset-entry">
                <input v-if="selecting" type="checkbox" :checked="selectedIds.has(asset.id)" :aria-label="'选择 ' + asset.title"
                  :disabled="saving || (selected.length >= 100 && !selectedIds.has(asset.id))" @change="toggleSelection(asset)" />
                <button v-if="!selecting && covers.has(asset.id)" class="miniature" type="button"
                  :aria-label="'预览 ' + asset.title" :title="'预览 ' + asset.title" @click="openPreview(asset.id)">
                  <img v-if="thumbs.has(covers.get(asset.id)!.fileId)" :src="thumbs.get(covers.get(asset.id)!.fileId)" alt="" />
                  <span v-else>{{ formatTag(asset.id) }}</span>
                  <UiIcon name="eye" />
                </button>
                <button class="asset-name" type="button" :data-asset-id="asset.id" :disabled="inactive(asset)" @click="activate(asset)">
                  <span v-if="selecting || !covers.has(asset.id)" class="glyph" :class="coverTone(asset)"><UiIcon name="assets" /></span>
                  <span>{{ asset.title }}<time :datetime="asset.createdAt">{{ workspaceTime(asset.createdAt, timezone, true) }}</time></span>
                </button>
                <button v-if="!selecting && marks.has(asset.id)" type="button" class="favorite" :aria-pressed="marks.get(asset.id)?.favorite"
                  :aria-label="(marks.get(asset.id)?.favorite ? '取消收藏 ' : '收藏 ') + asset.title" :disabled="!!changing" @click="favorite(asset.id)"><UiIcon name="star" /></button>
              </div>
              <div v-if="marks.get(asset.id)?.labels.length" class="labels">
                <button v-for="value in marks.get(asset.id)?.labels" :key="value" type="button" :aria-pressed="label === value" @click="label = label === value ? '' : value">{{ value }}</button>
              </div></td>
              <td><AssetPublication :asset="asset" /></td>
              <td class="muted">{{ workspaceTime(asset.createdAt, timezone) }}</td>
              <td v-if="!selecting"><div class="row-tools">
                <AssetActions compact :asset="asset" :api="api" :workspace-id="workspaceId" :writable="canCreate" @renamed="emit('renamed', $event)" />
                <button class="quiet" type="button" :disabled="asset.status === 'WITHDRAWN'" @click="activate(asset)">{{ !canReadFiles ? '查看版本' : '管理文件' }}<UiIcon name="arrow" /></button>
              </div></td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
    <UiPager v-if="!loading && !error && items.length && (hasMore || page)" :model-value="page" @update:model-value="changePage" :size="size" :count="items.length" :has-more="hasMore" />
    </div>
    </div>
  </section>

  <section v-if="selectedAssetId" class="page-section">
    <button type="button" class="quiet" @click="emit('selectAsset', '')"><UiIcon name="back" />返回内容库</button>
    <div v-if="detailError" class="panel empty-state" role="alert">
      {{ detailError }}<button class="secondary" type="button" @click="emit('retryDetail')">重试</button>
    </div>
    <AssetDetailPanel v-else-if="selectedAsset && selectedAsset.id === selectedAssetId" :key="selectedAssetId + '/' + (versionEntry || 0)" :start-versions="!!versionEntry"
      :asset="selectedAsset" :timezone="timezone" :simple="simple" :api="api" :workspace-id="workspaceId" :writable="canCreate" @renamed="emit('renamed', $event)" :asset-files-error="assetFilesError" :asset-files="assetFiles" :asset-files-has-more="assetFilesHasMore"
      :can-read-files="canReadFiles" :can-upload="canUpload" :file-busy="fileBusy"
      @refresh-asset-files="emit('refreshAssetFiles')" @upload-asset-file="upload"
      @load-more-asset-files="emit('loadMoreAssetFiles')" @download-asset-file="emit('downloadAssetFile', $event)">
      <slot :asset="selectedAsset" />
    </AssetDetailPanel>
    <p v-else role="status">正在读取内容详情…</p>
  </section>
</template>

<style scoped>
.search-modes { display: flex; flex-wrap: wrap; gap: 10px; margin-block: 14px; }
.search-modes button { padding: 6px 12px; color: var(--muted); }
.search-modes [aria-pressed=true] { background: var(--tint); color: var(--accent); }
.library-layout { display: grid; gap: 18px; margin-top: 24px; }
.library-layout.browsing { grid-template-columns: clamp(178px, 16vw, 218px) minmax(0, 1fr); gap: 24px; }
.browsing .organizer { padding-right: 16px; border-right: 1px solid var(--line); }
.contents { min-width: 0; container-type: inline-size; }
.path { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; margin: 6px 0 16px; font-size: 14px; color: var(--muted); }
.path > * { padding: 0; font-size: inherit; overflow-wrap: anywhere; white-space: normal; }
.path > :not(:last-child)::after { content: ' /'; color: #a6a8b9; margin-left: 8px; }
.path strong { font-size: 16px; color: var(--ink); }
.mobile-directory { display: none; }
.favorite { flex: none; display: inline-flex; align-items: center; justify-content: center; width: 30px; height: 30px; color: #777e93; background: transparent; border: none; border-radius: 8px; padding: 4px; }
.favorite[aria-pressed=true] { color: #ad670d; }
.favorite[aria-pressed=true] :deep(svg) { fill: #ffde91; }
.favorite:hover { background: var(--soft); }
.card-wrap > .favorite { position: absolute; top: 8px; left: 8px; background: white; }
.labels { display: flex; gap: 4px; flex-wrap: wrap; margin-top: 6px; }
.labels button { padding: 3px 7px; font-size: 12px; color: var(--accent); background: var(--tint); border: 0; border-radius: 5px; white-space: normal; overflow-wrap: anywhere; }
.labels button[aria-pressed=true] { box-shadow: inset 0 0 0 1px var(--accent); }
.active-label { margin: 0 0 12px; }
@media(max-width:980px) {
  .mobile-directory { display: inline-flex; margin-top: 12px; }
  .library-layout.browsing { grid-template-columns: minmax(0,1fr); margin-top: 14px; }
  .browsing:not(.opened) .organizer { display: none; }
  .browsing .organizer { padding: 0 0 14px; border: 0; border-bottom: 1px solid var(--line); }
}
@container(max-width: 810px) {
  .contents .asset-list :is(td, th):nth-child(3) { display: none; }
  .contents .asset-name time { display: block; color: var(--muted); font-size: 11px; font-weight: 400; }
  .contents .asset-filters .search-field { flex: 1 1 100%; max-width: none; }
  .contents .asset-filters select { flex: 1; min-width: 0; padding-inline: 6px; }
}
@container(max-width: 490px) {
  .contents .asset-filters { display: grid; grid-template-columns: 1fr 1fr; }
  .contents .search-field { grid-column: 1 / -1; width: 100%; }
  .contents .asset-filters select { width: 100%; }
  .contents .view-switch { justify-self: end; }
  .contents .asset-entry { gap: 2px; }
  .contents .asset-name { min-width: 0; }
  .contents .asset-list td:first-child { width: auto; }
  .contents .card-wrap > .favorite { top: 4px; left: 4px; width: 26px; height: 28px; }
  .contents .asset-card strong { overflow-wrap: anywhere; }
  .contents .asset-list :is(td, th) { padding-inline: 4px; }
}
.asset-entry { display: flex; gap: 10px; align-items: center; }
.asset-list input[type=checkbox] { width: 17px; height: 17px; margin: 0; flex: none; cursor: pointer; }
.card-wrap > input { position: absolute; top: 12px; left: 12px; z-index: 1; }
.card-wrap.picked .asset-card { border-color: var(--accent); }
tr.picked td { background: var(--tint); }
.asset-create, .row-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.asset-create { justify-content: flex-end; max-width: 100%; }
.asset-create .inline-form { flex-basis: 100%; }
.asset-create:has(> .quick-upload) { max-width: min(100%, 380px); }
.row-tools { justify-content: flex-end; gap: 6px; }
.page-heading .inline-form { flex: 1 1 100%; flex-wrap: nowrap; }
.card-wrap { display: flex; flex-direction: column; position: relative; min-width: 0; }
.card-wrap > :deep(.asset-actions) { position: absolute; top: 8px; right: 8px; background: white; border-radius: 8px; gap: 0; }
.card-wrap > :deep(.asset-actions:empty) { display: none; }
.card-wrap .asset-card { flex: 1; width: 100%; }
.page-heading .inline-form button { flex: none; }
.asset-filters, .asset-name, .view-switch, .card-meta { display: flex; gap: 10px; align-items: center; }
.asset-filters { flex-wrap: wrap; margin: 0 0 16px; }
.asset-filters select { width: auto; font-size: 13px; height: 40px; }
.search-field { position: relative; flex: 1; max-width: 390px; min-width: 170px; margin-right: auto; }
.search-field .ui-icon { position: absolute; top: 50%; left: 11px; transform: translateY(-50%); color: var(--muted); }
.search-field input { padding-left: 36px; height: 40px; }
.view-switch { gap: 2px; padding: 3px; border-radius: 9px; background: var(--soft); border: 1px solid var(--line); }
.view-switch button { border: 0; border-radius: 6px; background: transparent; color: var(--muted); width: 34px; height: 32px; }
.view-switch [aria-pressed=true] { background: white; color: var(--accent); box-shadow: 0 1px 4px #27244a24; }
.asset-name { padding: 0; border: 0; background: transparent; text-align: left; color: inherit; font-weight: 550; min-width: 140px; white-space: normal; overflow-wrap: anywhere; }
.asset-name:hover:enabled { color: var(--accent); }
.asset-name time { display: none; }
.asset-list td { padding-block: 11px; }
.asset-list td.muted { font-size: 13px; }
.asset-list :is(td, th):last-child { text-align: right; }
.asset-list td:first-child { width: 38%; }
.glyph, .cover { display: grid; place-items: center; color: var(--tone); background: var(--wash); }
.glyph { width: 34px; height: 34px; border-radius: 8px; flex: none; }
.iris { --tone: #6359cb; --wash: #eeedfc; }
.sky { --tone: #4178b0; --wash: #e9f3fc; }
.apricot { --tone: #b56b38; --wash: #fdf0e4; }
.asset-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 222px), 1fr)); gap: 18px; }
.asset-card { display: flex; flex-direction: column; min-width: 0; text-align: left; color: inherit; padding: 0; border-radius: 12px; border: 1px solid var(--line); background: white; overflow: hidden; }
.asset-card:hover:enabled { border-color: #b2adea; box-shadow: 0 4px 16px #3937780e; }
.asset-card strong { max-width: calc(100% - 30px); overflow-wrap: anywhere; font-size: 15px; margin: 15px 15px 10px; font-weight: 600; }
.card-wrap { --cover-height: 136px; }
.cover { width: 100%; height: var(--cover-height); overflow: hidden; }
.cover, .miniature { grid-template: minmax(0, 1fr) / minmax(0, 1fr); }
.cover img, .miniature img { width: 100%; height: 100%; object-fit: cover; min-height: 0; min-width: 0; }
.document { width: 62px; padding: 15px 0 24px; text-align: center; border-radius: 5px; color: var(--tone); font-weight: 700; font-size: 14px; background: white; box-shadow: 0 3px 12px #30376414; }
.document::after { content: ''; display: block; margin: 9px auto 0; width: 60%; height: 3px; background: var(--wash); box-shadow: 0 7px var(--wash); }
.peek { position: absolute; inset: 1px 1px auto; display: flex; align-items: flex-end; justify-content: flex-end; height: var(--cover-height); border: 0; border-radius: 11px 11px 0 0; background: transparent; padding: 9px; }
.peek span { display: flex; gap: 4px; align-items: center; padding: 4px 8px; font-size: 12px; border-radius: 6px; background: #202339bb; color: white; }
.peek .ui-icon { width: 14px; height: 14px; }
.peek:hover span { background: var(--accent); }
.peek:focus-visible { outline: 3px solid var(--accent); outline-offset: -3px; }
.miniature { position: relative; display: grid; place-items: center; width: 46px; height: 40px; padding: 0; flex: none; border: 0; background: var(--tint); border-radius: 7px; overflow: hidden; font-size: 11px; font-weight: 650; color: var(--accent); }
.miniature .ui-icon { position: absolute; inset: 0; padding: 10px; width: 100%; height: 100%; background: #222436a6; color: white; opacity: 0; }
.miniature:is(:hover, :focus-visible) .ui-icon { opacity: 1; }
@media (hover: none) {
  .miniature:has(img) .ui-icon { opacity: 1; padding: 2px; width: 16px; height: 16px; inset: auto 0 0 auto; border-radius: 4px 0 0; }
}
.cover svg { width: 98px; }
.card-meta { margin-top: auto; padding: 0 15px 15px; width: 100%; justify-content: space-between; font-size: 12px; color: var(--muted); }
@media (max-width: 680px) {
  .asset-create { justify-content: flex-start; }
  .asset-filters { gap: 7px; margin: 18px 0 12px; }
  .asset-filters select { padding-inline: 5px; flex: 1; }
  .asset-filters select:first-of-type { flex: 1.2; }
  .search-field { flex-basis: 100%; max-width: none; }
  .asset-list :is(td, th):nth-child(3) { display: none; }
  .asset-name time { display: block; color: var(--muted); font-size: 11px; font-weight: 400; }
  .asset-list :is(td, th) { padding-inline: 7px; }
  .asset-name { min-width: 72px; font-size: 13px; }
  .glyph, .asset-list .row-tools > .quiet .ui-icon { display: none; }
  .row-tools { flex-direction: column; align-items: flex-end; gap: 0; }
  .card-wrap > :deep(.asset-actions) { top: 3px; right: 3px; }
  .card-wrap .cover:has(svg) { padding-top: 23px; }
  .asset-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
  .card-wrap { --cover-height: 102px; }
  .miniature { width: 36px; height: 36px; font-size: 10px; }
  .asset-entry { gap: 5px; }
  .peek { padding: 5px; }
  .cover svg { width: 76px; }
  .asset-card strong { max-width: calc(100% - 20px); margin: 10px; font-size: 14px; }
  .card-meta { align-items: start; flex-direction: column; gap: 5px; padding: 0 10px 10px; }
}
@media (max-width: 400px) {
  .asset-filters { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .search-field { grid-column: 1 / -1; width: 100%; min-width: 0; }
  .asset-filters select { width: 100%; min-width: 0; }
  .view-switch { justify-self: end; }
  .asset-grid { grid-template-columns: minmax(0, 1fr); }
  .page-heading .inline-form { flex-wrap: wrap; }
}
</style>
