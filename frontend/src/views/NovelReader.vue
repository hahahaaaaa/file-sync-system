<template>
  <div class="novel-reader-page" :class="`theme-${readerSettings.theme}`">
    <header class="reader-topbar">
      <button class="icon-button" @click="goBack" aria-label="返回">
        <LucideIcon name="ArrowLeft" size="20" />
      </button>
      <div class="topbar-title">
        <strong>{{ currentChapterTitle || novel?.title || '小说阅读' }}</strong>
        <span>{{ progressLabel }}</span>
      </div>
      <button class="icon-button favorite-action" :class="{ active: novel?.favorite }" @click="toggleFavorite" aria-label="收藏">
        <LucideIcon name="Heart" size="20" />
      </button>
      <button class="icon-button" @click="chapterDrawerVisible = true" aria-label="目录">
        <LucideIcon name="Menu" size="20" />
      </button>
    </header>

    <main ref="readerScrollRef" class="reader-scroll" @scroll.passive="handleReaderScroll">
      <div v-if="loading.initial" class="reader-loading">
        <LucideIcon name="LoaderCircle" size="22" class="spin" />
        <span>加载中</span>
      </div>
      <template v-else>
        <section class="book-heading">
          <div class="book-title">{{ novel?.title || '未命名小说' }}</div>
          <div class="book-meta">
            <span>{{ novel?.author || '未知作者' }}</span>
            <span v-if="novel?.category">{{ novel.category }}</span>
            <span v-if="chapters.length">{{ chapters.length }} 章</span>
          </div>
        </section>

        <article
          v-for="chapter in loadedChapters"
          :id="chapterAnchorId(chapter.id)"
          :key="chapter.id"
          class="reader-chapter"
          :data-chapter-id="chapter.id"
        >
          <h1 class="chapter-title">{{ chapter.title || `第 ${chapter.chapterNo} 章` }}</h1>
          <div class="chapter-content" :style="readerContentStyle">
            <p
              v-for="(paragraph, index) in chapter.paragraphs"
              :id="paragraphAnchorId(chapter.id, index)"
              :key="`${chapter.id}-${index}`"
              class="reader-paragraph"
              :data-chapter-id="chapter.id"
              :data-paragraph-index="index"
            >
              {{ paragraph }}
            </p>
            <p v-if="chapter.paragraphs.length === 0" class="reader-empty-text">暂无正文</p>
          </div>
        </article>

        <div class="chapter-stream-status">
          <button v-if="hasNextChapter && !loading.nextChapter" class="load-next-button" @click="loadNextChapter">
            加载下一章
          </button>
          <span v-else-if="loading.nextChapter">正在加载下一章</span>
          <span v-else>已读完</span>
        </div>
      </template>
    </main>

    <nav class="reader-bottombar">
      <button @click="chapterDrawerVisible = true">
        <LucideIcon name="ListOrdered" size="20" />
        <span>目录</span>
      </button>
      <button :disabled="!previousChapter" @click="jumpToChapter(previousChapter)">
        <LucideIcon name="ChevronLeft" size="20" />
        <span>上一章</span>
      </button>
      <button :disabled="!nextChapter" @click="jumpToChapter(nextChapter)">
        <LucideIcon name="ChevronRight" size="20" />
        <span>下一章</span>
      </button>
      <button @click="settingsDrawerVisible = true">
        <LucideIcon name="SlidersHorizontal" size="20" />
        <span>设置</span>
      </button>
    </nav>

    <el-drawer v-model="chapterDrawerVisible" title="目录" direction="btt" size="76%" class="reader-mobile-drawer">
      <div class="drawer-toolbar">
        <el-input v-model="chapterSearch" clearable placeholder="搜索章节标题或序号">
          <template #prefix><LucideIcon name="Search" size="16" /></template>
        </el-input>
        <el-button @click="scrollToCurrentChapter">定位当前</el-button>
      </div>
      <div class="chapter-drawer-list">
        <button
          v-for="chapter in filteredChapters"
          :key="chapter.id"
          class="drawer-chapter-item"
          :class="{ active: chapter.id === currentChapterId }"
          @click="selectChapter(chapter)"
        >
          <span>{{ chapter.chapterNo ? `${chapter.chapterNo}. ` : '' }}{{ chapter.title || '未命名章节' }}</span>
        </button>
      </div>
    </el-drawer>

    <el-drawer v-model="settingsDrawerVisible" title="阅读设置" direction="btt" size="54%" class="reader-mobile-drawer">
      <div class="settings-panel">
        <label>
          <span>替换规则</span>
          <el-switch v-model="readerSettings.applyContentRules" @change="reloadLoadedChapters" />
        </label>
        <label>
          <span>字号</span>
          <el-slider v-model="readerSettings.fontSize" :min="15" :max="22" />
        </label>
        <label>
          <span>行高</span>
          <el-slider v-model="readerSettings.lineHeight" :min="1.6" :max="2.2" :step="0.1" />
        </label>
        <label>
          <span>段间距</span>
          <el-slider v-model="readerSettings.paragraphSpacing" :min="10" :max="28" />
        </label>
        <label>
          <span>主题</span>
          <el-radio-group v-model="readerSettings.theme">
            <el-radio-button label="light">白色</el-radio-button>
            <el-radio-button label="eye">护眼</el-radio-button>
            <el-radio-button label="night">夜间</el-radio-button>
          </el-radio-group>
        </label>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import { novelReaderApi, novelsApi } from '@/api/crawler'

const route = useRoute()
const router = useRouter()
const articleId = computed(() => Number(route.params.id))
const novel = ref(null)
const chapters = ref([])
const loadedChapters = ref([])
const currentChapterId = ref(null)
const currentParagraphIndex = ref(0)
const chapterSearch = ref('')
const chapterDrawerVisible = ref(false)
const settingsDrawerVisible = ref(false)
const readerScrollRef = ref(null)
const loading = reactive({ initial: false, nextChapter: false, saving: false, favorite: false })
const readerSettings = reactive(loadReaderSettings())
let saveTimer = null
let scrollTimer = null
let observer = null
let restoredProgress = null

const currentChapterIndex = computed(() => chapters.value.findIndex(chapter => chapter.id === currentChapterId.value))
const currentChapter = computed(() => chapters.value[currentChapterIndex.value] || null)
const currentChapterTitle = computed(() => currentChapter.value?.title || '')
const previousChapter = computed(() => currentChapterIndex.value > 0 ? chapters.value[currentChapterIndex.value - 1] : null)
const nextChapter = computed(() => currentChapterIndex.value >= 0 ? chapters.value[currentChapterIndex.value + 1] : null)
const hasNextChapter = computed(() => {
  if (loadedChapters.value.length === 0) return false
  const last = loadedChapters.value[loadedChapters.value.length - 1]
  return chapters.value.some(chapter => chapter.id === last.id)
    && chapters.value.findIndex(chapter => chapter.id === last.id) < chapters.value.length - 1
})
const progressPercent = computed(() => {
  if (!chapters.value.length || currentChapterIndex.value < 0) return 0
  const chapterProgress = chapters.value.length <= 1 ? 1 : currentChapterIndex.value / chapters.value.length
  return Math.min(100, Math.max(0, chapterProgress * 100))
})
const progressLabel = computed(() => {
  if (!chapters.value.length) return '暂无章节'
  const no = currentChapter.value?.chapterNo || currentChapterIndex.value + 1
  return `${Math.round(progressPercent.value)}% · 第 ${no}/${chapters.value.length} 章`
})
const readerContentStyle = computed(() => ({
  fontSize: `${readerSettings.fontSize}px`,
  lineHeight: readerSettings.lineHeight,
  '--paragraph-spacing': `${readerSettings.paragraphSpacing}px`
}))
const filteredChapters = computed(() => {
  const keyword = chapterSearch.value.trim().toLowerCase()
  if (!keyword) return chapters.value
  return chapters.value.filter(chapter => {
    return String(chapter.chapterNo || '').includes(keyword)
      || String(chapter.title || '').toLowerCase().includes(keyword)
  })
})

onMounted(async () => {
  await initReader()
  window.addEventListener('pagehide', flushProgress)
  document.addEventListener('visibilitychange', handleVisibilityChange)
})

onBeforeUnmount(() => {
  flushProgress()
  window.removeEventListener('pagehide', flushProgress)
  document.removeEventListener('visibilitychange', handleVisibilityChange)
  if (observer) observer.disconnect()
  if (saveTimer) window.clearTimeout(saveTimer)
  if (scrollTimer) window.clearTimeout(scrollTimer)
})

watch(readerSettings, value => {
  localStorage.setItem('novel-reader-settings', JSON.stringify(value))
}, { deep: true })

const initReader = async () => {
  loading.initial = true
  try {
    const [detailRes, chaptersRes, progressRes] = await Promise.all([
      novelsApi.detail(articleId.value),
      novelsApi.chapters(articleId.value),
      novelReaderApi.getProgress(articleId.value).catch(() => ({ success: false }))
    ])
    if (!detailRes.success) throw new Error(detailRes.message || '获取小说详情失败')
    if (!chaptersRes.success) throw new Error(chaptersRes.message || '获取章节目录失败')
    novel.value = detailRes.data
    chapters.value = chaptersRes.data || []
    restoredProgress = progressRes.success ? progressRes.data : null
    const targetChapter = resolveInitialChapter()
    if (targetChapter) {
      await loadChapter(targetChapter, { replace: true })
      currentChapterId.value = targetChapter.id
      await nextTick()
      setupObserver()
      restoreScrollPosition(targetChapter.id, restoredProgress?.paragraphIndex || 0)
      preloadAdjacentChapters()
    }
  } catch (error) {
    ElMessage.error(error.message || '阅读页加载失败')
  } finally {
    loading.initial = false
  }
}

const resolveInitialChapter = () => {
  if (!chapters.value.length) return null
  const queryChapterId = Number(route.query.chapterId)
  if (queryChapterId) {
    return chapters.value.find(chapter => chapter.id === queryChapterId) || chapters.value[0]
  }
  if (restoredProgress?.chapterId) {
    return chapters.value.find(chapter => chapter.id === restoredProgress.chapterId)
      || chapters.value.find(chapter => chapter.chapterNo === restoredProgress.chapterNo)
      || chapters.value[0]
  }
  return chapters.value[0]
}

const loadChapter = async (chapter, options = {}) => {
  if (!chapter || loadedChapters.value.some(item => item.id === chapter.id)) return
  const res = await novelsApi.chapter(articleId.value, chapter.id, {
    applyContentRules: readerSettings.applyContentRules
  })
  if (!res.success) throw new Error(res.message || '获取章节正文失败')
  const content = res.data || {}
  const hydrated = {
    ...chapter,
    ...content,
    paragraphs: splitParagraphs(content.contentText || content.contentMarkdown || '')
  }
  if (options.replace) {
    loadedChapters.value = [hydrated]
  } else if (options.prepend) {
    loadedChapters.value = [hydrated, ...loadedChapters.value]
  } else {
    loadedChapters.value = [...loadedChapters.value, hydrated]
  }
}

const reloadLoadedChapters = async () => {
  if (!currentChapter.value) return
  loadedChapters.value = []
  await loadChapter(currentChapter.value, { replace: true })
}

const toggleFavorite = async () => {
  if (!novel.value || loading.favorite) return
  loading.favorite = true
  try {
    const res = novel.value.favorite
      ? await novelsApi.unfavorite(articleId.value)
      : await novelsApi.favorite(articleId.value)
    if (res.success) {
      novel.value = {
        ...novel.value,
        favorite: Boolean(res.data?.favorite),
        favoritedAt: res.data?.favoritedAt || null
      }
      ElMessage.success(novel.value.favorite ? '已收藏' : '已取消收藏')
    } else {
      ElMessage.error(res.message || '更新收藏失败')
    }
  } finally {
    loading.favorite = false
  }
}

const loadNextChapter = async () => {
  if (!hasNextChapter.value || loading.nextChapter) return
  const last = loadedChapters.value[loadedChapters.value.length - 1]
  const index = chapters.value.findIndex(chapter => chapter.id === last.id)
  const next = chapters.value[index + 1]
  if (!next) return
  loading.nextChapter = true
  try {
    await loadChapter(next)
    await nextTick()
    setupObserver()
  } catch (error) {
    ElMessage.error(error.message || '加载下一章失败')
  } finally {
    loading.nextChapter = false
  }
}

const preloadAdjacentChapters = () => {
  if (nextChapter.value) {
    loadChapter(nextChapter.value).then(() => nextTick(setupObserver)).catch(() => {})
  }
}

const jumpToChapter = async (chapter) => {
  if (!chapter) return
  if (!loadedChapters.value.some(item => item.id === chapter.id)) {
    await loadChapter(chapter, { replace: true })
    await nextTick()
    setupObserver()
  }
  currentChapterId.value = chapter.id
  currentParagraphIndex.value = 0
  updateRouteChapter(chapter.id)
  await nextTick()
  document.getElementById(chapterAnchorId(chapter.id))?.scrollIntoView({ block: 'start' })
  scheduleSaveProgress(0)
  preloadAdjacentChapters()
}

const selectChapter = async (chapter) => {
  chapterDrawerVisible.value = false
  await jumpToChapter(chapter)
}

const handleReaderScroll = () => {
  if (scrollTimer) window.clearTimeout(scrollTimer)
  scrollTimer = window.setTimeout(() => {
    maybeLoadNextFromScroll()
    scheduleSaveProgress()
  }, 120)
}

const maybeLoadNextFromScroll = () => {
  const el = readerScrollRef.value
  if (!el || loading.nextChapter) return
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 720) {
    loadNextChapter()
  }
}

const setupObserver = () => {
  if (observer) observer.disconnect()
  const root = readerScrollRef.value
  if (!root) return
  observer = new IntersectionObserver(entries => {
    const visible = entries
      .filter(entry => entry.isIntersecting)
      .sort((a, b) => b.intersectionRatio - a.intersectionRatio)[0]
    if (!visible) return
    const chapterId = Number(visible.target.dataset.chapterId)
    const paragraphIndex = Number(visible.target.dataset.paragraphIndex || 0)
    if (chapterId && chapterId !== currentChapterId.value) {
      currentChapterId.value = chapterId
      updateRouteChapter(chapterId)
      scheduleSaveProgress(0)
    }
    currentParagraphIndex.value = Number.isFinite(paragraphIndex) ? paragraphIndex : 0
  }, { root, threshold: [0.25, 0.5, 0.75] })
  root.querySelectorAll('.reader-paragraph').forEach(node => observer.observe(node))
}

const restoreScrollPosition = (chapterId, paragraphIndex) => {
  const target = document.getElementById(paragraphAnchorId(chapterId, paragraphIndex))
    || document.getElementById(chapterAnchorId(chapterId))
  target?.scrollIntoView({ block: 'start' })
}

const scrollToCurrentChapter = async () => {
  chapterDrawerVisible.value = false
  await nextTick()
  document.getElementById(chapterAnchorId(currentChapterId.value))?.scrollIntoView({ block: 'start' })
}

const scheduleSaveProgress = (delay = 8000) => {
  if (saveTimer) window.clearTimeout(saveTimer)
  saveTimer = window.setTimeout(saveProgress, delay)
}

const flushProgress = () => {
  if (saveTimer) {
    window.clearTimeout(saveTimer)
    saveTimer = null
  }
  saveProgress()
}

const saveProgress = async () => {
  if (!currentChapterId.value || loading.saving) return
  const chapter = chapters.value.find(item => item.id === currentChapterId.value)
  if (!chapter) return
  loading.saving = true
  try {
    await novelReaderApi.saveProgress(articleId.value, {
      chapterId: chapter.id,
      chapterNo: chapter.chapterNo,
      progressPercent: progressPercent.value,
      paragraphIndex: currentParagraphIndex.value,
      paragraphOffset: 0,
      contentHash: chapter.contentHash,
      clientUpdatedAt: new Date().toISOString()
    })
  } catch {
    cachePendingProgress(chapter)
  } finally {
    loading.saving = false
  }
}

const cachePendingProgress = (chapter) => {
  localStorage.setItem(`novel-reader-pending:${articleId.value}`, JSON.stringify({
    chapterId: chapter.id,
    chapterNo: chapter.chapterNo,
    progressPercent: progressPercent.value,
    paragraphIndex: currentParagraphIndex.value,
    paragraphOffset: 0,
    contentHash: chapter.contentHash,
    clientUpdatedAt: new Date().toISOString()
  }))
}

const handleVisibilityChange = () => {
  if (document.visibilityState === 'hidden') {
    flushProgress()
  }
}

const updateRouteChapter = (chapterId) => {
  router.replace({ name: 'NovelReader', params: { id: articleId.value }, query: { chapterId } })
}

const splitParagraphs = (text) => {
  return String(text || '')
    .replace(/\r\n/g, '\n')
    .split(/\n{1,}/)
    .map(item => item.trim())
    .filter(Boolean)
}

const chapterAnchorId = (chapterId) => `chapter-${chapterId}`
const paragraphAnchorId = (chapterId, index) => `chapter-${chapterId}-p-${index}`

function loadReaderSettings() {
  try {
    return {
      fontSize: 17,
      lineHeight: 1.9,
    paragraphSpacing: 18,
    theme: 'light',
    applyContentRules: false,
      ...JSON.parse(localStorage.getItem('novel-reader-settings') || '{}')
    }
  } catch {
    return { fontSize: 17, lineHeight: 1.9, paragraphSpacing: 18, theme: 'light' }
  }
}

const goBack = () => {
  flushProgress()
  router.push('/novel-crawler')
}
</script>

<style lang="scss" scoped>
.novel-reader-page {
  height: calc(100dvh - 120px);
  min-height: 640px;
  display: grid;
  grid-template-rows: auto minmax(0, 1fr) auto;
  overflow: hidden;
  background: #ffffff;
  color: var(--gray-900);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-card);

  &.theme-eye {
    background: #f6f2e8;
  }

  &.theme-night {
    background: #171717;
    color: #f5f5f5;

    .reader-topbar,
    .reader-bottombar {
      background: #171717;
      border-color: #333333;
    }

    .icon-button,
    .reader-bottombar button {
      color: #f5f5f5;
    }

    .book-meta,
    .topbar-title span,
    .chapter-stream-status {
      color: #a3a3a3;
    }
  }
}

.reader-topbar,
.reader-bottombar {
  position: sticky;
  z-index: 3;
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(14px);
}

.reader-topbar {
  top: 0;
  min-height: 58px;
  display: grid;
  grid-template-columns: 44px minmax(0, 1fr) 44px 44px;
  align-items: center;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-4);
  border-bottom: 1px solid var(--gray-100);
}

.topbar-title {
  min-width: 0;

  strong,
  span {
    display: block;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  strong {
    font-size: 0.9375rem;
    font-weight: 600;
  }

  span {
    margin-top: 2px;
    color: var(--gray-500);
    font-size: 0.75rem;
  }
}

.icon-button,
.reader-bottombar button {
  border: 0;
  background: transparent;
  color: var(--gray-900);
  cursor: pointer;
}

.icon-button {
  width: 44px;
  height: 44px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);

  &:hover {
    background: var(--gray-50);
  }
}

.favorite-action.active {
  background: var(--gray-50);
}

.reader-scroll {
  overflow: auto;
  scroll-behavior: smooth;
  padding: 0 max(24px, calc((100% - 760px) / 2)) 96px;
}

.reader-loading {
  min-height: 360px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  color: var(--gray-500);
}

.spin {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.book-heading {
  padding: var(--space-8) 0 var(--space-6);
}

.book-title {
  font-size: 1.5rem;
  font-weight: 600;
  line-height: 1.3;
}

.book-meta {
  display: flex;
  gap: var(--space-2);
  flex-wrap: wrap;
  margin-top: var(--space-2);
  color: var(--gray-500);
  font-size: 0.8125rem;
}

.reader-chapter {
  padding-bottom: var(--space-8);
}

.chapter-title {
  margin: 0 0 var(--space-6);
  font-size: 1.625rem;
  line-height: 1.35;
  font-weight: 600;
}

.chapter-content {
  white-space: pre-wrap;
}

.reader-paragraph {
  margin: 0 0 var(--paragraph-spacing);
  word-break: break-word;
}

.reader-empty-text,
.chapter-stream-status {
  color: var(--gray-500);
}

.chapter-stream-status {
  min-height: 72px;
  display: flex;
  justify-content: center;
  align-items: center;
  padding-bottom: var(--space-8);
  font-size: 0.875rem;
}

.load-next-button {
  min-height: 36px;
  padding: 0 var(--space-4);
  border: 1px solid var(--gray-100);
  border-radius: var(--radius-sm);
  background: var(--pure-white);
  color: var(--gray-900);
  cursor: pointer;
}

.reader-bottombar {
  bottom: 0;
  min-height: 68px;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  padding: var(--space-2) var(--space-3) calc(var(--space-2) + env(safe-area-inset-bottom));
  border-top: 1px solid var(--gray-100);

  button {
    min-height: 50px;
    display: inline-flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 2px;
    border-radius: var(--radius-sm);
    font-size: 0.75rem;

    &:hover {
      background: var(--gray-50);
    }

    &:disabled {
      cursor: not-allowed;
      color: var(--gray-400);
    }
  }
}

.drawer-toolbar {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: var(--space-2);
  margin-bottom: var(--space-3);
}

.chapter-drawer-list {
  display: grid;
  gap: var(--space-1);
  max-height: calc(76dvh - 128px);
  overflow: auto;
}

.drawer-chapter-item {
  min-height: 38px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--gray-700);
  text-align: left;
  padding: 0 var(--space-3);
  cursor: pointer;

  span {
    display: block;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &:hover,
  &.active {
    background: var(--gray-50);
    color: var(--gray-900);
  }
}

.settings-panel {
  display: grid;
  gap: var(--space-4);

  label {
    display: grid;
    gap: var(--space-2);

    > span {
      color: var(--gray-700);
      font-size: 0.875rem;
      font-weight: 500;
    }
  }
}

@media (max-width: 768px) {
  .novel-reader-page {
    height: calc(100dvh - 80px);
    min-height: 0;
    margin: calc(var(--space-4) * -1);
    border-radius: 0;
    box-shadow: none;
  }

  .reader-scroll {
    padding: 0 24px 96px;
  }

  .book-heading {
    padding-top: var(--space-5);
  }

  .chapter-title {
    font-size: 1.5rem;
  }
}
</style>
