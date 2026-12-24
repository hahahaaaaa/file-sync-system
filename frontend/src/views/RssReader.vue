<template>
  <div class="space-y-6">
    <div class="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
      <div v-if="!embedded" class="flex items-center gap-4">
        <div class="flex h-12 w-12 shrink-0 items-center justify-center rounded-md bg-gray-900 text-white">
          <LucideIcon name="Rss" :size="24" />
        </div>
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">RSS 阅读</h1>
          <p class="mt-1 text-sm text-gray-500">订阅源管理、文章列表与正文阅读（支持标准 RSS/Atom 与自定义规则）</p>
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <GButton type="primary" icon="Plus" @click="openCreate">新增订阅</GButton>
        <GButton icon="RefreshCw" :loading="loadingSources" :aria-label="'刷新订阅源'" @click="fetchSources" />
      </div>
    </div>

    <!-- 手机上三栏改为分段视图：一次只做一件事，切源 / 选文章都有明确落点 -->
    <div v-if="isMobile" class="flex gap-1 rounded-md bg-gray-50 p-1 shadow-border-light" role="tablist" aria-label="RSS 视图切换">
      <button
        v-for="pane in panes"
        :key="pane.name"
        type="button"
        role="tab"
        :aria-selected="mobilePane === pane.name"
        class="reader-rss-pane"
        :class="{ 'reader-rss-pane--active': mobilePane === pane.name }"
        @click="mobilePane = pane.name"
      >
        {{ pane.label }}
      </button>
    </div>

    <div class="grid max-md:min-w-0 grid-cols-1 gap-4 lg:grid-cols-[260px_minmax(0,1fr)_minmax(0,1.1fr)]">
      <!-- 订阅源 -->
      <div v-if="!isMobile || mobilePane === 'sources'" class="g-card overflow-hidden">
        <div class="border-b border-gray-100 px-4 py-3 text-sm font-medium text-gray-900">订阅源（{{ sources.length }}）</div>
        <div class="max-h-[620px] overflow-y-auto max-md:max-h-[65dvh]">
          <div v-if="!sources.length" class="p-4"><GEmpty description="暂无订阅源" /></div>
          <div
            v-for="source in sources"
            :key="source.id"
            class="flex cursor-pointer items-center gap-2 px-3 py-3 shadow-[0_1px_0_0_rgba(0,0,0,0.06)] transition-colors hover:bg-gray-50"
            :class="selectedSourceId === source.id ? 'bg-gray-50' : ''"
            @click="selectSource(source)"
          >
            <div class="min-w-0 flex-1">
              <p class="truncate text-sm font-medium text-gray-900">{{ source.name || source.sourceUrl }}</p>
              <p class="truncate text-xs text-gray-500">{{ source.articleCount || 0 }} 篇 · {{ source.enabled ? '启用' : '停用' }}</p>
              <p v-if="source.lastError" class="truncate text-xs text-danger-text">{{ source.lastError }}</p>
            </div>
            <button type="button" class="reader-rss-action shrink-0" aria-label="刷新订阅源" title="刷新" @click.stop="refreshSource(source)">
              <LucideIcon name="RefreshCw" :size="14" />
            </button>
            <button type="button" class="reader-rss-action shrink-0" aria-label="删除订阅源" title="删除" @click.stop="removeSource(source)">
              <LucideIcon name="Trash2" :size="14" />
            </button>
          </div>
        </div>
      </div>

      <!-- 文章列表 -->
      <div v-if="!isMobile || mobilePane === 'articles'" class="g-card flex min-h-[420px] flex-col overflow-hidden">
        <div class="flex items-center gap-2 border-b border-gray-100 p-3">
          <div class="min-w-0 flex-1"><GInput v-model="keyword" clearable placeholder="搜索文章标题" @keyup.enter="applyFilter" /></div>
          <GButton class="shrink-0" icon="Search" :aria-label="'搜索文章'" @click="applyFilter" />
        </div>
        <div class="flex-1 overflow-y-auto">
          <div v-if="!articles.length && !loadingArticles" class="p-6"><GEmpty description="暂无文章，先刷新一个订阅源" /></div>
          <button
            v-for="article in articles"
            :key="article.id"
            type="button"
            class="block w-full px-4 py-3 text-left shadow-[0_1px_0_0_rgba(0,0,0,0.06)] transition-colors hover:bg-gray-50"
            :class="current?.id === article.id ? 'bg-gray-50' : ''"
            @click="openArticle(article)"
          >
            <p class="truncate text-sm font-medium text-gray-900">{{ article.title || article.articleUrl }}</p>
            <p class="mt-1 line-clamp-2 text-xs text-gray-500">{{ article.summary || '暂无摘要' }}</p>
            <p class="mt-1 truncate text-[11px] text-gray-400">{{ article.sourceName || '' }} · {{ article.publishedAt || article.createdAt || '' }}</p>
          </button>
        </div>
        <div class="flex justify-end border-t border-gray-100 px-3 py-2">
          <GPagination v-model="page" v-model:page-size="pageSize" :total="total" :layout="paginationLayout" />
        </div>
      </div>

      <!-- 阅读区 -->
      <div v-if="!isMobile || mobilePane === 'reader'" class="g-card flex min-h-[420px] flex-col overflow-hidden">
        <div class="flex items-center gap-2 border-b border-gray-100 px-4 py-3 max-md:px-3">
          <GButton v-if="isMobile" size="small" icon="ArrowLeft" @click="mobilePane = 'articles'">返回列表</GButton>
          <span class="min-w-0 flex-1 truncate text-sm font-medium text-gray-900">{{ current?.title || '阅读区' }}</span>
          <GButton v-if="current" class="shrink-0" size="small" icon="Download" :loading="fetchingContent" @click="fetchContent">抓取正文</GButton>
        </div>
        <div class="flex-1 overflow-y-auto px-5 py-4 max-md:px-4">
          <div v-if="!current" class="flex h-full items-center justify-center text-sm text-gray-400">选择一篇文章开始阅读</div>
          <template v-else>
            <p class="mb-3 text-xs text-gray-500">
              {{ current.sourceName || '' }} · {{ current.publishedAt || current.createdAt || '' }}
              <a v-if="current.articleUrl" class="ml-2 text-link" :href="current.articleUrl" target="_blank" rel="noopener noreferrer">原文链接</a>
            </p>
            <div class="reader-rss-content" v-html="safeContent" />
          </template>
        </div>
      </div>
    </div>

    <GDialog v-model="dialogVisible" title="新增 / 编辑订阅源" :width="dialogWidth">
      <div class="grid gap-4">
        <div>
          <label class="g-label">订阅源 URL</label>
          <GInput v-model="form.sourceUrl" clearable placeholder="https://example.com/rss.xml" />
        </div>
        <div>
          <label class="g-label">名称</label>
          <GInput v-model="form.name" clearable placeholder="留空则使用 URL" />
        </div>
        <div>
          <label class="g-label">自定义规则 JSON（可选）</label>
          <textarea
            v-model="form.sourceJson"
            class="h-24 w-full rounded border border-gray-200 p-2 font-mono text-xs outline-none focus:border-link"
            placeholder='{"sourceUrl":"...","ruleArticles":"...","ruleTitle":"..."}'
          />
          <p class="mt-1 text-xs text-gray-500">配置 ruleArticles 等 legado 规则时走内核 RssParserByRule，否则按标准 RSS/Atom 解析。</p>
        </div>
        <div class="flex items-center gap-2">
          <GSwitch v-model="form.enabled" />
          <span class="text-sm text-gray-600">启用订阅</span>
        </div>
      </div>
      <template #footer>
        <GButton @click="dialogVisible = false">取消</GButton>
        <GButton type="primary" icon="Save" :loading="saving" @click="saveSource">保存</GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
defineProps({ embedded: { type: Boolean, default: false } })
import { computed, onMounted, reactive, ref, watch } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { useBackGuard } from '@/composables/useBackGuard'
import { useIsMobile } from '@/composables/useIsMobile'
import { GButton, GDialog, GEmpty, GInput, GPagination, GSwitch } from '@/components/ui'
import { toast } from '@/utils/toast'
import { readerRssApi } from '@/api/readerExtra'

const isMobile = useIsMobile()
const dialogWidth = computed(() => isMobile.value ? 'calc(100vw - 32px)' : '560px')
const paginationLayout = computed(() => isMobile.value ? 'prev, pager, next' : 'total, prev, pager, next')
const panes = [
  { name: 'sources', label: '订阅源' },
  { name: 'articles', label: '文章' },
  { name: 'reader', label: '阅读' }
]
const mobilePane = ref('articles')
// 手机三段式：阅读段持有返回守卫，返回键先回到文章段，不产生段间横滚。
const readerPaneVisible = computed({
  get: () => mobilePane.value === 'reader',
  set: value => { if (!value && mobilePane.value === 'reader') mobilePane.value = 'articles' }
})
useBackGuard(readerPaneVisible, { id: 'rss-mobile-reader' })

const sources = ref([])
const articles = ref([])
const selectedSourceId = ref(null)
const keyword = ref('')
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const current = ref(null)
const loadingSources = ref(false)
const loadingArticles = ref(false)
const fetchingContent = ref(false)
const saving = ref(false)
const dialogVisible = ref(false)
const form = reactive({ id: null, sourceUrl: '', name: '', sourceJson: '', enabled: true })

const safeContent = computed(() => sanitize(current.value?.content || current.value?.summary || '<p>暂无正文，点击「抓取正文」获取</p>'))

const sanitize = (html) => {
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
  loadingSources.value = true
  try {
    const res = await readerRssApi.sources()
    if (res.success) sources.value = res.data || []
    else toast.error(res.message || '订阅源加载失败')
  } finally {
    loadingSources.value = false
  }
}

const fetchArticles = async () => {
  loadingArticles.value = true
  try {
    const res = await readerRssApi.articles({
      sourceId: selectedSourceId.value || undefined,
      keyword: keyword.value || undefined,
      page: page.value,
      size: pageSize.value
    })
    if (res.success) {
      articles.value = res.data?.items || []
      total.value = Number(res.data?.total || 0)
    } else {
      toast.error(res.message || '文章列表加载失败')
    }
  } finally {
    loadingArticles.value = false
  }
}

const selectSource = (source) => {
  selectedSourceId.value = source.id
  page.value = 1
  fetchArticles()
  if (isMobile.value) mobilePane.value = 'articles'
}

const applyFilter = () => {
  page.value = 1
  fetchArticles()
}

const openArticle = async (article) => {
  current.value = article
  if (isMobile.value) mobilePane.value = 'reader'
  const res = await readerRssApi.article(article.id)
  if (res.success) current.value = res.data
}

const fetchContent = async () => {
  if (!current.value) return
  fetchingContent.value = true
  try {
    const res = await readerRssApi.fetchContent(current.value.id)
    if (res.success) {
      current.value = { ...current.value, content: res.data }
      toast.success('正文已更新')
    } else {
      toast.error(res.message || '正文抓取失败')
    }
  } finally {
    fetchingContent.value = false
  }
}

const refreshSource = async (source) => {
  const res = await readerRssApi.refresh(source.id)
  if (res.success) {
    toast.success(`已抓取 ${res.data?.fetched || 0} 篇，新增 ${res.data?.inserted || 0} 篇`)
    await Promise.all([fetchSources(), fetchArticles()])
  } else {
    toast.error(res.message || '刷新失败')
  }
}

const removeSource = async (source) => {
  const res = await readerRssApi.deleteSource(source.id)
  if (res.success) {
    if (selectedSourceId.value === source.id) selectedSourceId.value = null
    toast.success('订阅源已删除')
    await Promise.all([fetchSources(), fetchArticles()])
  } else {
    toast.error(res.message || '删除失败')
  }
}

const openCreate = () => {
  Object.assign(form, { id: null, sourceUrl: '', name: '', sourceJson: '', enabled: true })
  dialogVisible.value = true
}

const saveSource = async () => {
  if (!form.sourceUrl.trim()) {
    toast.error('请填写订阅源 URL')
    return
  }
  saving.value = true
  try {
    const res = await readerRssApi.saveSource({ ...form, sourceJson: form.sourceJson.trim() || null })
    if (res.success) {
      dialogVisible.value = false
      toast.success('订阅源已保存')
      await fetchSources()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    saving.value = false
  }
}

watch([page, pageSize], fetchArticles)
onMounted(async () => {
  await Promise.all([fetchSources(), fetchArticles()])
})
</script>

<style scoped>
.reader-rss-pane {
  flex: 1;
  min-height: 44px;
  border-radius: 6px;
  font-size: 14px;
  color: #4d4d4d;
}

.reader-rss-pane--active {
  background: #fff;
  color: #171717;
  font-weight: 600;
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.08);
}

.reader-rss-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 6px;
  color: #808080;
}

.reader-rss-action:hover {
  color: #0072f5;
}

.reader-rss-content {
  font-size: 14px;
  line-height: 1.8;
  color: #404040;
  word-break: break-word;
}

.reader-rss-content :deep(img) {
  max-width: 100%;
  height: auto;
}

.reader-rss-content :deep(a) {
  color: #0072f5;
}

@media (max-width: 768px) {
  .reader-rss-action {
    width: 44px;
    height: 44px;
  }
}
</style>
