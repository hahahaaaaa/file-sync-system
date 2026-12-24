import { defineStore } from 'pinia'
import { ref } from 'vue'

/**
 * 书源小说搜索的临时状态。
 *
 * L1 pinia 单例 —— 同一 SPA 内切页签、跳路由不丢，三个入口天然共享；
 * L2 sessionStorage —— 刷新、重开标签页仍可恢复，带 TTL 自动失效。
 *
 * v2 起搜索范围从「单个书源」改为「按书源分组并发」：
 *   searchMode = 'group'（默认，selectedGroup 为空表示全部启用源）| 'source'（兼容旧单源）
 * 读取 v1 缓存时自动转成单源模式，避免升级后用户看到空结果。
 */
const STATE_KEY = 'cloud.reader-source-search.state'
const HISTORY_KEY = 'cloud.reader-source-search.history'
export const STATE_TTL = 30 * 60 * 1000
const HISTORY_TTL = 24 * 60 * 60 * 1000
const HISTORY_LIMIT = 8
const DETAIL_CHAPTER_LIMIT = 50

const storage = () => (typeof window === 'undefined' ? null : window.sessionStorage)

function readJson(key) {
  try {
    const raw = storage()?.getItem(key)
    return raw ? JSON.parse(raw) : null
  } catch {
    return null
  }
}

function writeJson(key, value) {
  try {
    storage()?.setItem(key, JSON.stringify(value))
  } catch {
    // 隐私模式 / 配额不足时静默降级为 L1 内存态
  }
}

function removeKey(key) {
  try {
    storage()?.removeItem(key)
  } catch {
    // 同上
  }
}

const alive = (savedAt, ttl) => Number.isFinite(savedAt) && savedAt > 0 && Date.now() - savedAt <= ttl

/** 兼容旧版 history entry（sourceId/sourceName）与新版（mode/group/label）。 */
function normalizeHistoryEntry(entry) {
  if (!entry || !entry.term) return null
  return {
    term: String(entry.term),
    mode: entry.mode === 'source' ? 'source' : 'group',
    group: entry.group || '',
    sourceId: entry.sourceId ?? null,
    label: entry.label || entry.sourceName || '',
    at: Number(entry.at) || Date.now()
  }
}

export const useReaderSearchStateStore = defineStore('readerSearchState', () => {
  const sourceId = ref(null)
  /** 'group' | 'source' */
  const searchMode = ref('group')
  /** 空串 / 'all' = 全部启用源；__UNGROUPED__ = 未分组 */
  const selectedGroup = ref('')
  const dedupe = ref(false)
  /** 上次分组搜索的统计摘要，恢复后仍能看到「命中/失败多少源」 */
  const groupSummary = ref(null)
  const keyword = ref('')
  const page = ref(1)
  const items = ref([])
  const hasNext = ref(false)
  const viewMode = ref('grid')
  const lastBookUrl = ref('')
  const detail = ref(null)
  const savedAt = ref(0)
  const restored = ref(false)
  const history = ref([])

  let hydrated = false
  let saveTimer = null

  function restore() {
    if (hydrated) return restored.value
    hydrated = true

    const savedHistory = readJson(HISTORY_KEY)
    history.value = savedHistory && alive(savedHistory.savedAt, HISTORY_TTL) && Array.isArray(savedHistory.entries)
      ? savedHistory.entries.map(normalizeHistoryEntry).filter(Boolean).slice(0, HISTORY_LIMIT)
      : []
    if (!history.value.length) removeKey(HISTORY_KEY)

    const saved = readJson(STATE_KEY)
    if (!saved || !alive(saved.savedAt, STATE_TTL) || ![1, 2].includes(saved.version)) {
      removeKey(STATE_KEY)
      return false
    }
    sourceId.value = saved.sourceId ?? null
    searchMode.value = saved.version >= 2 && saved.searchMode === 'source' ? 'source' : 'group'
    selectedGroup.value = saved.selectedGroup || ''
    dedupe.value = Boolean(saved.dedupe)
    groupSummary.value = saved.groupSummary && typeof saved.groupSummary === 'object' ? saved.groupSummary : null
    keyword.value = saved.keyword || ''
    page.value = Number(saved.page) > 0 ? Number(saved.page) : 1
    items.value = Array.isArray(saved.items) ? saved.items : []
    hasNext.value = Boolean(saved.hasNext)
    viewMode.value = saved.viewMode === 'list' ? 'list' : 'grid'
    lastBookUrl.value = saved.lastBookUrl || ''
    detail.value = saved.detail && typeof saved.detail === 'object' ? saved.detail : null
    savedAt.value = saved.savedAt
    restored.value = items.value.length > 0 || Boolean(keyword.value.trim())
    return restored.value
  }

  function writeState() {
    if (!keyword.value.trim() && !items.value.length) {
      removeKey(STATE_KEY)
      return
    }
    savedAt.value = Date.now()
    writeJson(STATE_KEY, {
      version: 2,
      savedAt: savedAt.value,
      sourceId: sourceId.value,
      searchMode: searchMode.value,
      selectedGroup: selectedGroup.value,
      dedupe: dedupe.value,
      groupSummary: groupSummary.value,
      keyword: keyword.value,
      page: page.value,
      items: items.value,
      hasNext: hasNext.value,
      viewMode: viewMode.value,
      lastBookUrl: lastBookUrl.value,
      detail: detail.value
    })
  }

  /** 状态变更即写，节流 200ms 避免输入时频繁序列化。 */
  function persist() {
    if (saveTimer) clearTimeout(saveTimer)
    saveTimer = setTimeout(() => {
      saveTimer = null
      writeState()
    }, 200)
  }

  /** 组件被 v-if 卸载时立刻落盘，避免节流窗口内刷新丢状态。 */
  function flush() {
    if (saveTimer) clearTimeout(saveTimer)
    saveTimer = null
    writeState()
  }

  function clearIfExpired() {
    if (savedAt.value && !alive(savedAt.value, STATE_TTL)) {
      clear()
      return true
    }
    return false
  }

  function clear() {
    if (saveTimer) clearTimeout(saveTimer)
    saveTimer = null
    sourceId.value = null
    searchMode.value = 'group'
    selectedGroup.value = ''
    dedupe.value = false
    groupSummary.value = null
    keyword.value = ''
    page.value = 1
    items.value = []
    hasNext.value = false
    lastBookUrl.value = ''
    detail.value = null
    savedAt.value = 0
    restored.value = false
    removeKey(STATE_KEY)
  }

  function dismiss() {
    restored.value = false
  }

  function rememberDetail(bookUrl, infoData, chapterList) {
    lastBookUrl.value = bookUrl || ''
    detail.value = {
      bookUrl: bookUrl || '',
      info: infoData || null,
      chapters: Array.isArray(chapterList) ? chapterList.slice(0, DETAIL_CHAPTER_LIMIT) : []
    }
    persist()
  }

  function forgetDetail() {
    lastBookUrl.value = ''
    detail.value = null
    persist()
  }

  /** 最近搜索记录现在带搜索范围，点一下能按原来的分组/书源重搜。 */
  function pushHistory(label) {
    const term = keyword.value.trim()
    if (!term) return
    const entry = {
      term,
      mode: searchMode.value,
      group: searchMode.value === 'group' ? selectedGroup.value : '',
      sourceId: searchMode.value === 'source' ? sourceId.value : null,
      label: label || '',
      at: Date.now()
    }
    const same = history.value.filter(item => !(
      item.term === entry.term && item.mode === entry.mode &&
      item.group === entry.group && item.sourceId === entry.sourceId
    ))
    history.value = [entry, ...same].slice(0, HISTORY_LIMIT)
    writeJson(HISTORY_KEY, { savedAt: Date.now(), entries: history.value })
  }

  function clearHistory() {
    history.value = []
    writeJson(HISTORY_KEY, { savedAt: Date.now(), entries: [] })
  }

  const currentSourceName = ref('')
  function setSourceName(name) {
    currentSourceName.value = name || ''
  }

  function minutesAgo() {
    if (!savedAt.value) return 0
    return Math.max(1, Math.round((Date.now() - savedAt.value) / 60000))
  }

  return {
    sourceId, searchMode, selectedGroup, dedupe, groupSummary,
    keyword, page, items, hasNext, viewMode,
    lastBookUrl, detail, savedAt, restored, history, currentSourceName,
    setSourceName, restore, persist, flush, clearIfExpired, clear, dismiss,
    rememberDetail, forgetDetail, pushHistory, clearHistory, minutesAgo
  }
})
