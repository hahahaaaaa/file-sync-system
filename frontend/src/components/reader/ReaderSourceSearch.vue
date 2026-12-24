<template>
  <div class="space-y-4">
    <!-- 恢复提示 -->
    <div
      v-if="restored"
      class="flex flex-col gap-2 rounded-md bg-gray-50 px-4 py-3 text-sm text-gray-600 shadow-border-light sm:flex-row sm:items-center sm:justify-between"
    >
      <div class="min-w-0">
        <span class="font-medium text-gray-900">已恢复上次搜索</span>
        <span v-if="keyword"> 「{{ keyword }}」</span>
        <span> · {{ items.length }} 条结果 · {{ state.minutesAgo() }} 分钟前</span>
        <span v-if="restoredScopeMissing" class="mt-1 block text-xs text-amber-700">原搜索范围已不可用，请重新选择分组或书源后再搜。</span>
      </div>
      <div class="flex shrink-0 flex-wrap items-center gap-2 sm:justify-end">
        <GButton v-if="lastBookUrl" size="small" icon="BookOpen" @click="resumeLastBook">继续查看</GButton>
        <GButton size="small" icon="RotateCcw" @click="doSearch">重新搜索</GButton>
        <GButton size="small" type="text" icon="X" @click="clearAll">清除</GButton>
      </div>
    </div>

    <div class="rounded-md bg-blue-50 px-4 py-3 text-sm text-blue-800">
      默认按 <b>书源分组并发搜索</b>：一次向该分组下所有已启用书源发起请求，下方进度条按书源实时推进；失败的书源单独列出、不影响其它结果。
      搜索结果可加入在线书架或小说库，并直接打开阅读器阅读。
      与「小说采集 → 在线阅读」的 UAA 按需入库是两条独立链路。
    </div>

    <!-- 最近搜索 -->
    <div v-if="history.length" class="flex min-w-0 items-center gap-2">
      <span class="shrink-0 text-xs text-gray-500">最近搜索</span>
      <div class="flex min-w-0 flex-1 flex-nowrap gap-2 overflow-x-auto pb-1">
        <button
          v-for="entry in history"
          :key="`${entry.term}-${entry.mode}-${entry.group}-${entry.sourceId}-${entry.at}`"
          type="button"
          class="reader-history-chip shrink-0"
          :title="entry.label ? `${entry.term} · ${entry.label}` : entry.term"
          @click="searchHistory(entry)"
        >
          {{ entry.term }}
        </button>
      </div>
      <button type="button" class="reader-history-clear shrink-0" @click="state.clearHistory()">清除记录</button>
    </div>

    <!-- 搜索栏 -->
    <div class="g-card grid gap-3 p-4 sm:grid-cols-[minmax(0,150px)_minmax(0,200px)_minmax(0,1fr)_auto] sm:items-end">
      <div>
        <label class="g-label">搜索方式</label>
        <GSelect v-model="searchMode" :options="modeOptions" placeholder="选择搜索方式" />
      </div>
      <div>
        <label class="g-label">{{ searchMode === 'group' ? '书源分组' : '书源' }}</label>
        <GSelect
          v-if="searchMode === 'group'"
          v-model="selectedGroup"
          :options="groupOptions"
          placeholder="全部启用源"
        />
        <GSelect v-else v-model="sourceId" :options="sourceOptions" placeholder="选择已启用书源" />
      </div>
      <div>
        <label class="g-label">书名 / 作者</label>
        <GInput v-model="keyword" clearable placeholder="输入关键字后回车搜索" @keyup.enter="doSearch" />
      </div>
      <GButton
        class="w-full sm:w-auto"
        type="primary"
        icon="Search"
        :disabled="searchMode === 'source' && !sourceId"
        :loading="loading"
        @click="doSearch"
      >搜索</GButton>

      <div class="flex flex-wrap items-center justify-between gap-3 text-xs text-gray-500 sm:col-span-4">
        <GCheckbox v-model="dedupe" label="同名同作者合并（显示命中书源数）" />
        <div class="flex items-center justify-center gap-2">
          <GButton size="small" icon="ChevronLeft" :disabled="page <= 1" :aria-label="'上一页'" @click="changePage(-1)" />
          <span class="min-w-[64px] text-center">第 {{ page }} 页</span>
          <GButton size="small" icon="ChevronRight" :disabled="!hasNext" :aria-label="'下一页'" @click="changePage(1)" />
        </div>
      </div>
    </div>

    <!-- 并发搜索真实进度：每完成一个书源由后端 SSE 推送一次 -->
    <div v-if="loading && searchMode === 'group'" class="g-card px-4 py-3">
      <div class="flex flex-wrap items-center justify-between gap-2 text-xs text-gray-600">
        <span class="font-medium text-gray-900">正在并发搜索书源</span>
        <span class="tabular-nums">
          {{ progress?.completed ?? 0 }} / {{ progress?.total || '…' }} 个
          <span class="ml-2 text-gray-400">{{ progress?.percent ?? 0 }}%</span>
        </span>
      </div>
      <div class="mt-2 h-1.5 w-full overflow-hidden rounded-full bg-gray-100">
        <div
          class="h-full rounded-full bg-gray-900 transition-[width] duration-200 ease-out"
          :style="{ width: `${progress?.percent ?? 0}%` }"
        />
      </div>
      <p class="mt-2 truncate text-xs text-gray-500">
        <template v-if="progress?.current">最近完成：{{ progress.current }} · </template>
        <template v-else>正在建立连接… </template>
        成功 {{ progress?.success ?? 0 }} · 失败 {{ progress?.failed ?? 0 }}
      </p>
    </div>

    <div v-if="error" class="rounded-md bg-amber-50 px-4 py-3 text-sm text-amber-800">{{ error }}</div>

    <!-- 分组搜索摘要 -->
    <div v-if="groupSummary" class="g-card flex flex-wrap items-center gap-x-4 gap-y-1 px-4 py-3 text-xs text-gray-600">
      <span class="font-medium text-gray-900">并发结果</span>
      <span>{{ groupSummary.totalSources }} 个书源参与</span>
      <span class="text-gray-900">{{ groupSummary.successSources }} 个成功</span>
      <span v-if="groupSummary.failedSources" class="text-amber-700">{{ groupSummary.failedSources }} 个失败</span>
      <span>{{ groupSummary.elapsedMs }}ms</span>
      <span v-if="groupSummary.keyword">关键词「{{ groupSummary.keyword }}」</span>
      <details v-if="groupSummary.errors?.length" class="w-full min-w-0">
        <summary class="cursor-pointer py-1 text-amber-700">查看失败书源</summary>
        <ul class="grid gap-1 pl-4">
          <li v-for="(err, index) in groupSummary.errors" :key="index" class="break-all">
            {{ err.bookSourceName || `书源 #${err.bookSourceId}` }}（{{ err.bookSourceGroup || '未分组' }}）：{{ err.errorCode }} {{ err.message }}
          </li>
        </ul>
      </details>
    </div>

    <!-- 搜索结果 -->
    <div class="g-card overflow-hidden">
      <div class="flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 px-4 py-3">
        <div class="flex min-w-0 items-center gap-2">
          <span class="text-sm font-medium text-gray-900">搜索结果</span>
          <span class="text-xs text-gray-500">{{ items.length }} 条</span>
        </div>
        <div class="inline-flex items-center gap-1 rounded-md bg-gray-50 p-1 shadow-border-light" role="group" aria-label="结果展示方式">
          <button type="button" class="reader-view-tab" :class="{ 'reader-view-tab--active': viewMode === 'grid' }" @click="viewMode = 'grid'">
            <LucideIcon name="LayoutGrid" :size="15" /> 图标
          </button>
          <button type="button" class="reader-view-tab" :class="{ 'reader-view-tab--active': viewMode === 'list' }" @click="viewMode = 'list'">
            <LucideIcon name="List" :size="15" /> 列表
          </button>
        </div>
      </div>

      <div class="min-h-[280px] p-3 sm:p-4">
        <div v-if="!items.length && !loading" class="py-10">
          <GEmpty :description="searchMode === 'group' ? '暂无结果，可换关键词或换一个分组' : '暂无结果，可换关键词或换一个书源'" />
        </div>

        <div v-else-if="viewMode === 'grid'" class="grid grid-cols-2 gap-2 sm:grid-cols-3 sm:gap-3 lg:grid-cols-4 xl:grid-cols-5">
          <button
            v-for="(item, index) in items"
            :key="`${item.bookUrl}-${item.bookSourceId}-${index}`"
            type="button"
            class="group flex flex-col overflow-hidden rounded-md bg-white text-left shadow-border transition-shadow hover:shadow-card"
            @click="openDetail(item)"
          >
            <div class="relative aspect-[3/4] w-full overflow-hidden bg-gray-100">
              <img
                v-if="item.coverUrl && !coverFailed[item.bookUrl]"
                :src="imageProxyUrl(item.coverUrl, undefined, item.origin || item.bookUrl)"
                :alt="item.name || '封面'"
                class="h-full w-full object-cover"
                loading="lazy"
                @error="coverFailed[item.bookUrl] = true"
              >
              <div v-else class="flex h-full w-full items-center justify-center text-gray-300">
                <LucideIcon name="BookOpen" :size="36" />
              </div>
            </div>
            <div class="grid gap-1 p-2 sm:p-3">
              <p class="truncate text-sm font-medium text-gray-900">{{ item.name || item.bookUrl }}</p>
              <p class="truncate text-xs text-gray-500">{{ item.author || '未知作者' }}</p>
              <p class="truncate text-[11px] text-gray-400">
                {{ item.bookSourceName || item.originName || item.latestChapterTitle || item.kind || '' }}
                <span v-if="item.sourceHitCount > 1"> · {{ item.sourceHitCount }} 源命中</span>
                <span v-if="inShelf(item)" class="text-blue-600"> · {{ inShelf(item).articleId ? '已入库' : '书架' }}</span>
              </p>
            </div>
          </button>
        </div>

        <div v-else class="grid gap-1">
          <button
            v-for="(item, index) in items"
            :key="`${item.bookUrl}-${item.bookSourceId}-${index}`"
            type="button"
            class="flex w-full gap-3 rounded px-2 py-3 text-left shadow-[0_1px_0_0_rgba(0,0,0,0.06)] transition-colors hover:bg-gray-50 sm:px-3"
            @click="openDetail(item)"
          >
            <div class="h-14 w-10 shrink-0 overflow-hidden rounded bg-gray-100">
              <img
                v-if="item.coverUrl && !coverFailed[item.bookUrl]"
                :src="imageProxyUrl(item.coverUrl, undefined, item.origin || item.bookUrl)"
                :alt="item.name || '封面'"
                class="h-full w-full object-cover"
                loading="lazy"
                @error="coverFailed[item.bookUrl] = true"
              >
              <div v-else class="flex h-full w-full items-center justify-center text-gray-300">
                <LucideIcon name="BookOpen" :size="18" />
              </div>
            </div>
            <div class="min-w-0 flex-1">
              <p class="truncate text-sm font-medium text-gray-900">{{ item.name || item.bookUrl }}</p>
              <p class="truncate text-xs text-gray-500">
                {{ item.author || '未知作者' }}<span v-if="item.kind"> · {{ item.kind }}</span>
                <span v-if="item.latestChapterTitle"> · {{ item.latestChapterTitle }}</span>
              </p>
              <p class="truncate text-[11px] text-gray-400">
                {{ item.bookSourceName || item.originName || item.origin }}
                <span v-if="item.bookSourceGroup"> · {{ item.bookSourceGroup }}</span>
                <span v-if="item.sourceHitCount > 1"> · {{ item.sourceHitCount }} 源命中</span>
                <span v-if="inShelf(item)" class="text-blue-600"> · {{ inShelf(item).articleId ? '已入库' : '书架' }}</span>
              </p>
            </div>
            <LucideIcon name="ChevronRight" :size="16" class="mt-1 shrink-0 text-gray-400" />
          </button>
        </div>
      </div>
    </div>

    <!-- 详情弹窗 -->
    <GDialog v-model="detailVisible" :title="current?.name || '书籍详情'" :width="dialogWidth">
      <div class="grid gap-4 sm:grid-cols-[180px_minmax(0,1fr)]">
        <div class="grid content-start gap-3 sm:grid-cols-1">
          <div class="aspect-[3/4] w-24 overflow-hidden rounded-md bg-gray-100 sm:w-full">
            <img
              v-if="current?.coverUrl && !coverFailed[current.bookUrl]"
              :src="imageProxyUrl(current.coverUrl, undefined, current.origin || current.bookUrl)"
              :alt="current?.name || '封面'"
              class="h-full w-full object-cover"
            >
            <div v-else class="flex h-full w-full items-center justify-center text-gray-300">
              <LucideIcon name="BookOpen" :size="40" />
            </div>
          </div>
          <div class="grid gap-1 text-xs text-gray-600">
            <p class="text-sm font-semibold text-gray-900">{{ info?.name || current?.name }}</p>
            <p>{{ info?.author || current?.author || '未知作者' }}</p>
            <p v-if="info?.kind">{{ info.kind }}</p>
            <p v-if="info?.wordCount">{{ info.wordCount }} 字</p>
            <p v-if="info?.totalChapterNum">{{ info.totalChapterNum }} 章</p>
            <p v-if="info?.intro" class="mt-1 leading-6">{{ info.intro }}</p>
            <p v-if="current?.bookSourceName" class="mt-1 text-[11px] text-gray-500">来源书源：{{ current.bookSourceName }}</p>
            <p class="mt-1 break-all text-[11px] text-gray-400">origin：{{ info?.origin || current?.origin }}</p>
          </div>
        </div>

        <div class="grid min-w-0 gap-3">
          <!-- 多源命中：首个源解不出目录时直接切换到其它书源重新解析 -->
          <div v-if="altSourceOptions.length > 1" class="flex flex-wrap items-center gap-2 rounded-md bg-gray-50 px-3 py-2">
            <span class="shrink-0 text-xs font-medium text-gray-700">解析书源</span>
            <div class="w-[210px]">
              <GSelect v-model="activeSourceId" :options="altSourceOptions" placeholder="选择书源" @change="switchSource" />
            </div>
            <span class="text-xs text-gray-500">{{ altSourceOptions.length }} 个源命中 · 切换后重新解析详情、目录与正文</span>
          </div>
          <div v-if="detailError" class="rounded-md bg-amber-50 px-3 py-2 text-xs text-amber-800">{{ detailError }}</div>
          <div>
            <p class="mb-2 text-xs font-semibold text-gray-700">目录（{{ chapters.length }} 章，显示前 50）</p>
            <div class="grid max-h-44 gap-1 overflow-y-auto rounded bg-gray-50 p-2 max-sm:max-h-56">
              <button
                v-for="chapter in chapters.slice(0, 50)"
                :key="chapter.url + chapter.index"
                type="button"
                class="reader-chapter-btn truncate rounded px-2 text-left text-xs text-gray-600 hover:bg-white"
                @click="readChapter(chapter)"
              >
                {{ chapter.index != null ? `${chapter.index + 1}. ` : '' }}{{ chapter.title || '未命名章节' }}
              </button>
              <p v-if="!chapters.length" class="p-2 text-xs text-gray-400">暂无目录</p>
            </div>
          </div>

          <div v-if="chapterContent">
            <p class="mb-2 text-xs font-semibold text-gray-700">
              正文预览<span v-if="chapterContent.fallback === 'browser'" class="ml-2 text-blue-600">（经浏览器渲染回退）</span>
            </p>
            <div v-if="chapterContent.resourceUrl" class="rounded bg-gray-50 p-3 text-xs">
              音频资源：<a class="text-link break-all" :href="chapterContent.resourceUrl" target="_blank" rel="noopener noreferrer">{{ chapterContent.resourceUrl }}</a>
            </div>
            <div v-else class="reader-search-content max-h-64 overflow-y-auto" v-html="safeContent" />
          </div>

          <!-- 加入书架即落库（建 article + 封面），落库后直接出现「打开阅读器」 -->
          <div class="flex flex-wrap items-center gap-2 border-t border-gray-100 pt-3">
            <GButton
              size="small"
              icon="Library"
              :loading="shelfBusy === 'shelf'"
              @click="addToShelf"
            >{{ currentShelf ? '已在书架' : '加入书架' }}</GButton>
            <GButton
              v-if="currentShelf?.articleId"
              size="small"
              type="primary"
              icon="BookOpen"
              @click="openReader(currentShelf.articleId)"
            >打开阅读器</GButton>
            <GButton size="small" icon="Download" :loading="shelfBusy === 'cache'"
              :disabled="!!shelfBusy" @click="cacheCurrentBook">整本缓存</GButton>
            <span v-if="currentShelf?.articleId" class="text-xs text-gray-500">可在阅读器目录查看缓存进度</span>
          </div>
          <p v-if="shelfError" class="text-xs text-amber-700">{{ shelfError }}</p>
        </div>
      </div>
      <template #footer>
        <div class="flex w-full flex-wrap items-center justify-end gap-2 max-sm:justify-stretch">
          <GButton class="max-sm:flex-1" @click="detailVisible = false">关闭</GButton>
          <GButton class="max-sm:flex-1" icon="ListOrdered" :loading="loadingToc" @click="fetchToc()">刷新目录</GButton>
          <GButton class="max-sm:flex-1" type="primary" icon="BookOpen" :loading="loadingContent" @click="readFirstChapter">读首章</GButton>
        </div>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import LucideIcon from '@/components/LucideIcon'
import { useIsMobile } from '@/composables/useIsMobile'
import { GButton, GCheckbox, GDialog, GEmpty, GInput, GSelect } from '@/components/ui'
import { toast } from '@/utils/toast'
import { startBookCache } from '@/utils/bookCache'
import { imageProxyUrl, readerOnlineApi, readerShelfApi, readerSourcesApi } from '@/api/readerExtra'
import { useReaderSearchStateStore } from '@/stores/readerSearchState'

const router = useRouter()
const state = useReaderSearchStateStore()
const {
  sourceId, searchMode, selectedGroup, dedupe, groupSummary,
  keyword, page, items, hasNext, viewMode,
  lastBookUrl, detail, restored, history
} = storeToRefs(state)

const sourceOptions = ref([])
const groupOptions = ref([])
const coverFailed = reactive({})
const detailVisible = ref(false)
const current = ref(null)
const info = ref(null)
const chapters = ref([])
const chapterContent = ref(null)
const loading = ref(false)
const loadingToc = ref(false)
const loadingContent = ref(false)
const error = ref('')
const detailError = ref('')
const restoredScopeMissing = ref(false)

/** 分组并发搜索的 SSE 实时进度；null 表示当前没有进行中的流式搜索。 */
const progress = ref(null)
let activeStream = null
const shelf = ref([])
const shelfBusy = ref('')
const shelfError = ref('')

const shelfKey = (item) => item ? `${item.bookSourceId || sourceId.value}|${item.bookUrl}` : ''
const shelfMap = computed(() => new Map(shelf.value.filter(row => row.bookUrl)
  .map(row => [`${row.bookSourceId}|${row.bookUrl}`, row])))
const inShelf = (item) => shelfMap.value.get(shelfKey(item)) || null
const currentShelf = computed(() => inShelf(current.value))

const fetchShelf = async () => {
  try {
    const res = await readerShelfApi.list()
    if (res.success) shelf.value = res.data || []
  } catch {
    // 书架接口失败不阻断搜索与详情预览
  }
}

/* ---- 流式增量结果：完全匹配置顶 + 同名同作者合并（与后端聚合口径一致） ---- */
const normalizeText = (value) => String(value ?? '').replace(/\s+/g, '').toLowerCase()
const bookKey = (item) => {
  const name = normalizeText(item?.name)
  const author = normalizeText(item?.author)
  return name ? `${name}\u001f${author}` : null
}
const rankOf = (name, key) => {
  const n = normalizeText(name)
  if (!n) return 4
  if (n === key) return 0
  if (n.startsWith(key)) return 1
  if (n.includes(key)) return 2
  return 3
}
/** 稳定排序：完全匹配书名排第一，其次前缀、包含，其余保持书源返回顺序。 */
const sortRelevance = (list, term) => {
  const key = normalizeText(term)
  if (!key) return list
  return [...list].sort((a, b) => rankOf(a?.name, key) - rankOf(b?.name, key))
}

const appendItems = (batch) => {
  const incoming = batch?.items || []
  if (!incoming.length) return
  if (!dedupe.value) {
    items.value = sortRelevance([...items.value, ...incoming], keyword.value)
    return
  }
  const merged = [...items.value]
  const positions = new Map(merged.map((item, i) => [bookKey(item), i]).filter(([key]) => key))
  for (const item of incoming) {
    const key = bookKey(item)
    const position = key ? positions.get(key) : undefined
    if (position !== undefined) {
      const existing = merged[position]
      existing.sourceHitCount = (existing.sourceHitCount || 1) + 1
      existing.altSources = [...(existing.altSources || []), ...(item.altSources || [])]
    } else {
      if (key) positions.set(key, merged.length)
      merged.push({ ...item })
    }
  }
  items.value = sortRelevance(merged, keyword.value)
}

const modeOptions = [
  { label: '按分组并发', value: 'group' },
  { label: '单个书源', value: 'source' }
]

const isMobile = useIsMobile()
const dialogWidth = computed(() => isMobile.value ? 'calc(100vw - 32px)' : '760px')

const safeContent = computed(() => sanitize(chapterContent.value?.content || ''))

const sanitize = (html) => {
  if (!html) return '<p class="text-sm text-gray-400">暂无正文</p>'
  if (typeof DOMParser === 'undefined') return ''
  const doc = new DOMParser().parseFromString(String(html), 'text/html')
  doc.querySelectorAll('script,style,iframe,object,embed').forEach(node => node.remove())
  doc.querySelectorAll('*').forEach(node => {
    Array.from(node.attributes || []).forEach(attr => {
      if (/^on/i.test(attr.name) || (/^(href|src)$/i.test(attr.name) && /^javascript:/i.test(attr.value))) {
        node.removeAttribute(attr.name)
      }
    })
  })
  return doc.body.innerHTML
}

const fetchSources = async () => {
  try {
    const res = await readerSourcesApi.list({ enabled: true, size: 100 })
    if (res.success) {
      sourceOptions.value = (res.data?.items || []).map(row => ({
        label: `${row.name || row.bookSourceUrl}${row.bookSourceType && row.bookSourceType !== 'text' ? `（${row.bookSourceType}）` : ''}`,
        value: row.id
      }))
      const active = sourceOptions.value.find(option => option.value === sourceId.value)
      state.setSourceName(active?.label || '')
      if (searchMode.value === 'source' && sourceId.value && !active) restoredScopeMissing.value = true
    } else {
      toast.error(res.message || '书源列表加载失败')
    }
  } catch (e) {
    toast.error(e?.message || '书源列表加载失败')
  }
}

const fetchGroups = async () => {
  try {
    const res = await readerSourcesApi.groups()
    if (!res.success) return
    const groups = res.data || []
    const enabled = groups.reduce((sum, item) => sum + Number(item.enabledForReader || 0), 0)
    groupOptions.value = [
      { label: `全部启用源（${enabled}）`, value: '' },
      ...groups.map(item => ({
        label: `${item.label || item.name}（${item.enabledForReader} 个可用）`,
        value: item.name
      }))
    ]
    if (selectedGroup.value && !groups.some(item => item.name === selectedGroup.value)) {
      restoredScopeMissing.value = true
    }
  } catch {
    // 分组接口失败时保留「全部启用源」选项，不阻断搜索
    groupOptions.value = [{ label: '全部启用源', value: '' }]
  }
}

const currentScopeLabel = computed(() => {
  if (searchMode.value === 'source') {
    return sourceOptions.value.find(option => option.value === sourceId.value)?.label || ''
  }
  return groupOptions.value.find(option => option.value === selectedGroup.value)?.label || '全部启用源'
})

/**
 * 分组并发搜索的 SSE 版本：后端每完成一个书源推 progress，全部结束后推 result。
 * 连接不可用 / 中断 / 超时时抛 sseFallback 错误，由调用方回退到普通同步接口。
 */
const streamGroupSearch = (params) => new Promise((resolve, reject) => {
  let es
  try {
    if (typeof EventSource === 'undefined') throw new Error('EventSource unavailable')
    es = new EventSource(readerOnlineApi.searchByGroupStreamUrl(params))
  } catch (e) {
    const err = new Error('实时进度不可用')
    err.sseFallback = true
    reject(err)
    return
  }
  activeStream = es
  let settled = false
  let timer = null
  const cleanup = () => {
    clearTimeout(timer)
    try { es.close() } catch {}
    if (activeStream === es) activeStream = null
  }
  const rejectWithFallback = (message) => {
    if (settled) return
    settled = true
    cleanup()
    const err = new Error(message)
    err.sseFallback = true
    reject(err)
  }
  es.addEventListener('progress', (event) => {
    try { progress.value = JSON.parse(event.data) } catch {}
  })
  // 后端每完成一个书源就推一批结果，页面边收边显示，不等整批跑完
  es.addEventListener('items', (event) => {
    if (settled) return
    try { appendItems(JSON.parse(event.data)) } catch {}
  })
  es.addEventListener('result', (event) => {
    if (settled) return
    settled = true
    cleanup()
    try {
      resolve(JSON.parse(event.data))
    } catch (e) {
      const err = new Error('搜索结果解析失败')
      err.sseFallback = true
      reject(err)
    }
  })
  es.addEventListener('failed', (event) => {
    if (settled) return
    settled = true
    cleanup()
    let message = '搜索失败'
    try { message = JSON.parse(event.data)?.message || message } catch {}
    reject(new Error(message))
  })
  es.onerror = () => rejectWithFallback('实时进度连接中断，已切换为普通搜索')
  timer = setTimeout(() => rejectWithFallback('搜索超时，已切换为普通搜索'), 320000)
})

const doSearch = async () => {
  if (searchMode.value === 'source' && !sourceId.value) {
    error.value = '请先选择一个已启用的书源'
    return
  }
  if (!keyword.value.trim()) {
    error.value = '请输入搜索关键字'
    return
  }
  loading.value = true
  error.value = ''
  progress.value = null
  // 流式增量从空结果开始，随后每个书源返回一批就追加一批
  items.value = []
  groupSummary.value = null
  try {
    let result = null
    let list = []
    if (searchMode.value === 'group') {
      const params = {
        keyword: keyword.value.trim(),
        page: page.value,
        group: selectedGroup.value || 'all',
        dedupe: Boolean(dedupe.value),
        timeoutMs: 120000
      }
      try {
        result = await streamGroupSearch(params)
      } catch (e) {
        if (!e?.sseFallback) throw e
        const res = await readerOnlineApi.searchByGroup(params)
        if (!res.success) throw new Error(res.message || '搜索失败')
        result = res.data
      }
      list = result?.items || []
    } else {
      const res = await readerOnlineApi.search({
        keyword: keyword.value.trim(),
        page: page.value,
        bookSourceId: Number(sourceId.value)
      })
      if (!res.success) throw new Error(res.message || '搜索失败')
      list = res.data || []
    }
    items.value = list
    groupSummary.value = result ? {
      keyword: result.keyword,
      totalSources: result.totalSources,
      successSources: result.successSources,
      failedSources: result.failedSources,
      elapsedMs: result.elapsedMs,
      errors: result.errors || []
    } : null
    hasNext.value = items.value.length >= 20
    if (!items.value.length) {
      error.value = result && result.failedSources
        ? '所有书源都未返回结果，可展开「失败书源」查看原因，或换一个分组'
        : '没有匹配的搜索结果，可换关键词或换一个搜索范围'
    }
    resetDetail()
    restoredScopeMissing.value = false
    state.dismiss()
    state.pushHistory(currentScopeLabel.value)
    state.persist()
  } catch (e) {
    error.value = e?.message || '搜索失败'
    toast.error(error.value)
  } finally {
    loading.value = false
    progress.value = null
  }
}

const changePage = (delta) => {
  const next = page.value + delta
  if (next < 1) return
  page.value = next
  doSearch()
}

const resetDetail = () => {
  detailVisible.value = false
  current.value = null
  info.value = null
  chapters.value = []
  chapterContent.value = null
  detailError.value = ''
  state.forgetDetail()
}

/* ---- 多源命中：详情页可切换解析书源 ---- */
const altSourceOptions = computed(() => {
  const seen = new Set()
  return (current.value?.altSources || []).filter(source => {
    const id = String(source.bookSourceId ?? '')
    if (!id || seen.has(id)) return false
    seen.add(id)
    return true
  }).map(source => ({
    label: source.bookSourceName || `书源 #${source.bookSourceId}`,
    value: Number(source.bookSourceId)
  }))
})
const activeSourceId = ref(null)
const detailSourceId = () => Number(current.value?.bookSourceId || sourceId.value || 0) || undefined

const switchSource = async (value) => {
  const alt = (current.value?.altSources || [])
    .find(source => Number(source.bookSourceId) === Number(value))
  if (!alt) return
  current.value = {
    ...current.value,
    bookSourceId: alt.bookSourceId,
    bookSourceName: alt.bookSourceName,
    bookUrl: alt.bookUrl || current.value.bookUrl,
    origin: alt.origin || current.value.origin,
    name: alt.name || current.value.name,
    author: alt.author || current.value.author,
    coverUrl: alt.coverUrl || current.value.coverUrl
  }
  activeSourceId.value = Number(alt.bookSourceId)
  info.value = null
  chapters.value = []
  chapterContent.value = null
  detailError.value = ''
  state.forgetDetail()
  await loadDetail()
}

/** 四阶段都带 bookSourceId + 原始 bookUrl，与 reader-server 的 Book 上下文一致。 */
const loadDetail = async () => {
  const item = current.value
  if (!item) return
  const res = await readerOnlineApi.bookInfo({
    bookUrl: item.bookUrl,
    origin: item.origin,
    bookSourceId: detailSourceId()
  })
  if (res.success) {
    info.value = res.data
    await fetchToc(res.data?.tocUrl || item.bookUrl)
  } else {
    detailError.value = `详情获取失败：${res.message}`
    state.rememberDetail(item.bookUrl, null, [])
  }
}

const openDetail = async (item) => {
  current.value = { ...item }
  activeSourceId.value = Number(item.bookSourceId || sourceId.value || 0) || null
  info.value = null
  chapters.value = []
  chapterContent.value = null
  detailError.value = ''
  shelfError.value = ''
  detailVisible.value = true
  const cached = detail.value?.bookUrl === item.bookUrl ? detail.value : null
  if (cached) {
    info.value = cached.info || null
    chapters.value = cached.chapters || []
    state.rememberDetail(item.bookUrl, info.value, chapters.value)
    return
  }
  await loadDetail()
}

const fetchToc = async (tocUrl) => {
  const item = current.value
  if (!item) return
  loadingToc.value = true
  try {
    const res = await readerOnlineApi.chapterList({
      bookUrl: item.bookUrl,
      tocUrl: tocUrl || info.value?.tocUrl || undefined,
      bookSourceId: detailSourceId()
    })
    if (res.success) chapters.value = res.data || []
    else detailError.value = `目录获取失败：${res.message}`
    state.rememberDetail(item.bookUrl, info.value, chapters.value)
  } finally {
    loadingToc.value = false
  }
}

/** legado 的 url,{...} 请求头参数：相对章节地址补全后要把参数继承回来。 */
const stripUrlOptions = (url) => {
  const text = String(url || '')
  const index = text.indexOf(',{')
  return (index >= 0 ? text.slice(0, index) : text).replace(/,+$/, '').trim()
}
const urlOptions = (url) => {
  const text = String(url || '')
  const index = text.indexOf(',{')
  return index >= 0 ? text.slice(index + 1).trim() : ''
}
const resolveChapterUrl = (chapter) => {
  const raw = String(chapter?.url || '').trim()
  if (!raw || /^https?:\/\//i.test(raw)) return raw
  const base = stripUrlOptions(chapter?.baseUrl || chapter?.bookUrl
    || current.value?.bookUrl || current.value?.origin)
  let absolute = raw
  if (base) {
    try { absolute = new URL(raw.replace(/,+$/, ''), base).href } catch {}
  }
  const options = urlOptions(current.value?.bookUrl)
  return options ? `${stripUrlOptions(absolute)},${options}` : stripUrlOptions(absolute)
}

/** 分组模式下全局 sourceId 为空，正文必须按结果自带的 bookSourceId 定位。 */
const readChapter = async (chapter) => {
  if (!chapter?.url) return
  const sourceIdForChapter = current.value?.bookSourceId || sourceId.value
  if (!sourceIdForChapter) {
    detailError.value = '这条结果没有来源书源标识，请重新搜索后再试'
    return
  }
  loadingContent.value = true
  detailError.value = ''
  try {
    const res = await readerOnlineApi.chapterContent({
      chapterUrl: resolveChapterUrl(chapter),
      bookSourceId: Number(sourceIdForChapter),
      bookUrl: current.value?.bookUrl,
      tocUrl: info.value?.tocUrl,
      chapterTitle: chapter.title || ''
    })
    if (res.success) chapterContent.value = res.data
    else detailError.value = `正文获取失败：${res.message}`
  } finally {
    loadingContent.value = false
  }
}

const readFirstChapter = () => {
  if (!chapters.value.length) {
    fetchToc().then(() => {
      if (chapters.value.length) readChapter(chapters.value[0])
    })
    return
  }
  readChapter(chapters.value[0])
}

/** 搜索结果加书架即落库：带上结果自带的来源书源 id 与 origin，后端统一建 article + 封面。 */
const shelfPayload = (item) => ({
  bookUrl: item.bookUrl,
  bookSourceId: Number(item.bookSourceId || sourceId.value),
  origin: item.origin || '',
  name: item.name || '',
  author: item.author || '',
  coverUrl: item.coverUrl || '',
  intro: info.value?.intro || item.intro || '',
  // 后端统一落库，字段保留兼容旧接口
  addToLibrary: true
})

const openReader = (articleId) => {
  if (!articleId) return
  try { sessionStorage.removeItem('cloud.novel-crawler.return-state') } catch {}
  router.push({ name: 'NovelReader', params: { id: articleId } })
}

const cacheCurrentBook = async () => {
  if (!current.value || shelfBusy.value) return
  const item = current.value
  const payload = shelfPayload(item)
  const articleId = currentShelf.value?.articleId
  shelfBusy.value = 'cache'
  shelfError.value = ''
  try {
    await startBookCache({
      title: item.name, articleId,
      prepare: articleId ? undefined : async () => {
        const res = await readerShelfApi.add(payload)
        if (!res.success) throw new Error(res.message || '加入书架失败')
        await fetchShelf()
        return res.data?.articleId || inShelf(item)?.articleId
      }
    })
  } catch (error) {
    shelfError.value = error.message || '缓存失败'
  } finally {
    shelfBusy.value = ''
  }
}

const addToShelf = async () => {
  const item = current.value
  if (!item) return
  if (currentShelf.value) {
    toast.success(currentShelf.value.articleId ? '这本书已在书架并已入库' : '这本书已在在线书架')
    return
  }
  if (!item.bookSourceId && !sourceId.value) {
    shelfError.value = '这条结果没有来源书源标识，请重新搜索后再试'
    return
  }
  shelfBusy.value = 'shelf'
  shelfError.value = ''
  try {
    // 后端统一：加书架即建 article + 目录 + 落库封面，加完就能直接阅读。
    const res = await readerShelfApi.add(shelfPayload(item))
    if (!res.success) throw new Error(res.message || '加入书架失败')
    toast.success('已加入书架并完成落库')
    await fetchShelf()
  } catch (e) {
    shelfError.value = e?.message || '加入书架失败'
  } finally {
    shelfBusy.value = ''
  }
}

const resumeLastBook = () => {
  const book = items.value.find(item => item.bookUrl === lastBookUrl.value)
  if (book) openDetail(book)
  else toast.error('上次查看的书已不在当前结果里，请重新搜索')
}

const searchHistory = (entry) => {
  keyword.value = entry.term
  searchMode.value = entry.mode === 'source' ? 'source' : 'group'
  selectedGroup.value = entry.group || ''
  sourceId.value = entry.sourceId ?? null
  page.value = 1
  doSearch()
}

const clearAll = () => {
  state.clear()
  resetLocalState()
}

const resetLocalState = () => {
  error.value = ''
  detailError.value = ''
  chapterContent.value = null
  detailVisible.value = false
  current.value = null
  info.value = null
  chapters.value = []
  restoredScopeMissing.value = false
  Object.keys(coverFailed).forEach(key => delete coverFailed[key])
}

const onVisibilityChange = () => {
  if (!document.hidden && state.clearIfExpired()) resetLocalState()
}

const hydratedReady = ref(false)
watch([sourceId, searchMode, selectedGroup, dedupe, groupSummary, keyword, page, viewMode, items, hasNext, lastBookUrl, detail], () => {
  if (hydratedReady.value) state.persist()
}, { deep: true })

onMounted(async () => {
  state.restore()
  await Promise.all([fetchSources(), fetchGroups(), fetchShelf()])
  document.addEventListener('visibilitychange', onVisibilityChange)
  await nextTick()
  hydratedReady.value = true
})

onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', onVisibilityChange)
  if (activeStream) {
    try { activeStream.close() } catch {}
    activeStream = null
  }
  state.flush()
})
</script>

<style scoped>
.reader-view-tab {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  height: 28px;
  padding: 0 10px;
  border-radius: 6px;
  color: #737373;
  font-size: 12px;
  transition: background-color 0.15s, color 0.15s;
}

.reader-view-tab--active {
  background: #fff;
  color: #171717;
  font-weight: 600;
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.08);
}

.reader-chapter-btn {
  padding-top: 4px;
  padding-bottom: 4px;
}

.reader-history-chip {
  max-width: 160px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  border-radius: 6px;
  background: #fff;
  padding: 4px 10px;
  font-size: 12px;
  color: #4d4d4d;
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.08);
}

.reader-history-chip:hover {
  color: #0072f5;
}

.reader-history-clear {
  font-size: 12px;
  color: #808080;
  padding: 4px 2px;
}

.reader-history-clear:hover {
  color: #171717;
}

.reader-search-content {
  font-size: 14px;
  line-height: 1.8;
  color: #404040;
  word-break: break-word;
}

.reader-search-content :deep(img) {
  max-width: 100%;
  height: auto;
}

.reader-search-content :deep(a) {
  color: #0072f5;
}

@media (max-width: 768px) {
  .reader-view-tab,
  .reader-chapter-btn,
  .reader-history-chip,
  .reader-history-clear {
    min-height: 44px;
  }

  .reader-chapter-btn,
  .reader-history-chip {
    display: flex;
    align-items: center;
  }
}

@media (prefers-reduced-motion: reduce) {
  .reader-view-tab {
    transition: none;
  }
}
</style>
