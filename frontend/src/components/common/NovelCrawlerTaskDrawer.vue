<template>
  <GDrawer
    v-model="visible"
    size="920px"
    :body-scroll="false"
    mobile-height="85dvh"
    @close="emit('close')"
  >
    <template #title>
      <span v-if="task" class="flex min-w-0 flex-col gap-0.5">
        <span class="text-[11px] font-medium uppercase tracking-wider text-gray-400">
          任务 #{{ task.id }} · {{ typeLabel }}
        </span>
        <span class="truncate text-lg font-semibold tracking-tight text-gray-900">{{ drawerTitle }}</span>
        <span class="whitespace-normal break-words text-xs font-normal leading-snug text-gray-500">{{ headerSub }}</span>
      </span>
    </template>

    <div v-if="task" ref="contentRef" class="drawer-content">
      <!-- 上半部分（状态 / 书籍概览 / 统计 / 阶段）：手机屏幕矮时在自己区域内滚，
           不再把整块内容撑高、由抽屉外层出滚动条。 -->
      <div ref="infoRef" class="drawer-info">
      <div class="flex shrink-0 flex-wrap items-center gap-2 text-xs text-gray-500">
        <span class="status-pill" :class="`status-${String(task.status || '').toLowerCase()}`">{{ statusLabel }}</span>
        <span class="h-1 w-1 rounded-full bg-gray-300" />
        <span>阶段：<b class="font-medium text-gray-700">{{ phaseLabel }}</b></span>
        <span class="h-1 w-1 rounded-full bg-gray-300" />
        <span class="inline-flex items-center gap-1.5 font-medium" :class="connected ? 'text-success-text' : 'text-warning-text'">
          <span class="h-1.5 w-1.5 rounded-full" :class="connected ? 'bg-success' : 'bg-warning'" />
          {{ connected ? '实时推送已连接' : '重连中 · 1 秒兜底' }}
        </span>
        <template v-if="task.proxyName || task.browserMode || task.browserProfileName">
          <span class="h-1 w-1 rounded-full bg-gray-300" />
          <span v-if="task.proxyName">代理：{{ task.proxyName }}</span>
          <span v-if="task.browserMode">模式：{{ task.browserMode }}</span>
          <span v-if="task.browserProfileName">浏览器：{{ task.browserProfileName }}</span>
        </template>
        <template v-if="task.currentUrl">
          <span class="hidden h-1 w-1 rounded-full bg-gray-300 sm:inline" />
          <span class="hidden max-w-[420px] truncate sm:inline" :title="task.currentUrl">URL：{{ task.currentUrl }}</span>
        </template>
      </div>

      <UaaAccountSchedule :info="accountSchedule" />
      <section class="drawer-hero shrink-0">
        <div class="drawer-cover">{{ coverText }}</div>
        <div class="min-w-0 flex-1">
          <div class="flex items-start justify-between gap-3">
            <div class="truncate text-[17px] font-semibold tracking-tight text-gray-900">{{ bookHeading }}</div>
            <div class="shrink-0 pt-0.5 text-[11px] text-gray-400">{{ bookIndexText }}</div>
          </div>
          <div class="mt-1.5 truncate text-xs text-gray-500">{{ bookSubline }}</div>
          <div class="mt-3 flex items-baseline gap-1.5 tabular-nums">
            <strong class="text-[33px] font-semibold leading-none tracking-[-1.4px] text-gray-900">{{ heroCurrent }}</strong>
            <span class="text-sm text-gray-500">/ {{ heroTotal }}{{ heroUnit }}</span>
            <span class="drawer-remain">{{ heroRemain }}</span>
          </div>
          <div class="mt-2.5 h-1.5 overflow-hidden rounded-pill bg-gray-100">
            <i class="block h-full rounded-pill bg-gray-900 transition-[width] duration-500" :style="{ width: `${heroPercent}%` }" />
          </div>
          <div class="mt-2 text-xs text-gray-500">{{ heroFoot }}</div>
        </div>
      </section>

      <section class="grid shrink-0 grid-cols-2 gap-2.5 sm:grid-cols-4">
        <div class="drawer-stat">
          <div class="drawer-stat-k">{{ batchStatLabel }}</div>
          <div class="drawer-stat-v">{{ batchStatValue }}</div>
          <div class="drawer-stat-s">{{ batchStatSub }}</div>
        </div>
        <div class="drawer-stat">
          <div class="drawer-stat-k">{{ savedStatLabel }}</div>
          <div class="drawer-stat-v">{{ savedStatValue }}</div>
          <div class="drawer-stat-s">{{ savedStatSub }}</div>
        </div>
        <div class="drawer-stat">
          <div class="drawer-stat-k">采集速度</div>
          <div class="drawer-stat-v">{{ rateValue }}</div>
          <div class="drawer-stat-s">{{ rateSub }}</div>
        </div>
        <div class="drawer-stat">
          <div class="drawer-stat-k">整任务剩余</div>
          <div class="drawer-stat-v">{{ etaValue }}</div>
          <div class="drawer-stat-s">按最近 20 章估算</div>
        </div>
      </section>

      <section class="drawer-phase shrink-0">
        <div
          v-for="(step, index) in phaseSteps"
          :key="step.label"
          class="drawer-phase-step"
          :class="{
            'is-done': index < phaseIndex || task.status === 'SUCCESS',
            'is-active': index === phaseIndex && task.status === 'RUNNING'
          }"
        >
          <i />
          <span class="truncate">{{ step.label }}</span>
        </div>
      </section>

      </div>

      <section class="drawer-log-card flex min-h-0 flex-1 flex-col">
        <div class="flex shrink-0 flex-wrap items-center justify-between gap-3 px-4 py-3 shadow-[inset_0_-1px_0_0_#ebebeb]">
          <div class="flex items-center gap-2 text-sm font-semibold text-gray-900">
            实时日志
            <span class="drawer-live-pill" :class="{ 'is-off': !connected }">{{ connected ? '推送中' : '已断开' }}</span>
          </div>
          <div class="flex flex-wrap items-center gap-2">
            <div class="drawer-segmented">
              <button type="button" :class="{ active: logFilter === 'all' }" @click="logFilter = 'all'">全部</button>
              <button type="button" :class="{ active: logFilter === 'failed' }" @click="logFilter = 'failed'">失败相关</button>
            </div>
            <label class="flex cursor-pointer select-none items-center gap-1.5 text-[11px] text-gray-500">
              <input v-model="userPinned" type="checkbox" class="h-3.5 w-3.5 accent-gray-900" />
              自动滚动
            </label>
          </div>
        </div>
        <div ref="logListRef" class="min-h-0 flex-1 overflow-auto overscroll-contain" @scroll="onLogScroll">
          <div
            v-for="(log, index) in filteredLogs"
            :key="logKey(log, index)"
            class="drawer-log-row"
            :class="logRowClass(log)"
          >
            <time>{{ formatClock(log.time) }}</time>
            <span class="drawer-log-level" :class="logLevelClass(log)">{{ String(log.level || 'INFO').toUpperCase() }}</span>
            <span class="min-w-0 break-words leading-[1.5] text-gray-600">
              {{ log.message || '-' }}
              <span v-if="log.currentUrl" class="ml-1.5 break-all text-[10px] text-gray-300">{{ log.currentUrl }}</span>
            </span>
          </div>
          <GEmpty v-if="!loading && filteredLogs.length === 0" description="暂无匹配日志" />
          <div v-if="loading" class="py-10 text-center text-xs text-gray-400">加载日志...</div>
        </div>
      </section>
    </div>

    <template #footer>
      <GButton
        v-if="task && task.status !== 'RUNNING'"
        type="primary"
        size="small"
        icon="Play"
        @click="emit('run')"
      >立即执行</GButton>
      <GButton v-if="task?.status === 'FAILED'" type="primary" size="small" icon="RotateCcw" @click="emit('retry')">重试任务</GButton>
      <GButton v-if="canSkip" size="small" icon="ShieldOff" @click="emit('skip-verification')">跳过验证</GButton>
      <GButton @click="visible = false">关闭</GButton>
      <GButton v-if="task && !['SUCCESS', 'FAILED', 'CANCELLED'].includes(task.status)" type="danger" @click="emit('cancel')">取消任务</GButton>
    </template>
  </GDrawer>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { GButton, GDrawer, GEmpty } from '@/components/ui'
import UaaAccountSchedule from '@/components/common/UaaAccountSchedule.vue'

const visible = defineModel({ type: Boolean, default: false })
const props = defineProps({
  accountSchedule: { type: Object, default: null },
  task: { type: Object, default: null },
  logs: { type: Array, default: () => [] },
  connected: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
  siteName: { type: String, default: '' },
  initialFilter: { type: String, default: 'all' }
})
const emit = defineEmits(['close', 'run', 'retry', 'skip-verification', 'cancel'])

const logFilter = ref('all')
// userPinned：用户的意图（勾选框 / 自己滚到底才改），不再被滚动事件反向覆盖。
// programmatic：程序滚动期间置位，scroll 事件里跳过，避免「自己滚到底」被当成用户操作。
const userPinned = ref(true)
const programmaticScroll = ref(false)
let lastScrollTop = 0
const logListRef = ref(null)
const contentRef = ref(null)
const infoRef = ref(null)
const now = ref(Date.now())
let clockTimer = null

const typeLabel = computed(() => ({
  CRAWL_LIST: '列表采集',
  CRAWL_DETAIL: '详情采集',
  EXPORT: '导出'
}[props.task?.taskType] || props.task?.taskType || '-'))

const statusLabel = computed(() => ({
  PAUSED: '已暂停',
  PENDING: '等待',
  RUNNING: '运行中',
  SUCCESS: '成功',
  CANCELLED: '已取消',
  FAILED: '失败'
}[props.task?.status] || props.task?.status || '-'))

const phaseLabel = computed(() => ({
  paused: '已暂停',
  prune: '清理中',
  queued: '排队',
  scheduled: '已计划',
  browser_starting: '启动浏览器',
  page_loading: '加载页面',
  verification_required: '等待验证',
  verification_skip_requested: '请求跳过验证',
  verification_skipped: '已跳过验证',
  discovering: '发现链接',
  fetching_list: '抓列表',
  fetching_detail: '抓详情',
  fetching_chapter: '抓章节',
  cleaning: '清洗',
  saving: '保存',
  skipped: '跳过',
  retrying: '重试',
  completed: '完成',
  failed: '失败',
  cancelled: '已取消'
}[props.task?.phase] || props.task?.phase || '-'))

const isBatch = computed(() => Number(props.task?.totalCount || 0) > 1)
const hasChapter = computed(() => Number(props.task?.currentArticleChapterTotal || 0) > 0)
const currentChapterSaved = computed(() => Number(props.task?.currentArticleChapterSaved || 0))
const currentChapterTotal = computed(() => Number(props.task?.currentArticleChapterTotal || 0))
const currentChapterRemain = computed(() => Math.max(0, currentChapterTotal.value - currentChapterSaved.value))
const savedChapterCount = computed(() => Number(props.task?.savedChapterCount || 0))
const successCount = computed(() => Number(props.task?.successCount || 0))
const totalCount = computed(() => Number(props.task?.totalCount || 0))
const remainingCount = computed(() => Math.max(0, totalCount.value - successCount.value))
const rate = computed(() => Number(props.task?.chapterRatePerMinute || 0))
const bookTitle = computed(() => String(props.task?.currentArticleTitle || '').trim())

const drawerTitle = computed(() => {
  if (!props.task) return ''
  if (!bookTitle.value) return `任务 #${props.task.id}`
  return isBatch.value ? `列表采集 · 《${bookTitle.value}》` : `《${bookTitle.value}》`
})

const headerSub = computed(() => {
  if (!props.task) return ''
  const parts = [
    props.siteName || String(props.task.siteCode || '').toUpperCase(),
    typeLabel.value,
    `开始于 ${formatDateTime(props.task.startedAt)}`,
    `已运行 ${formatElapsed(props.task)}`
  ]
  return parts.filter(Boolean).join(' · ')
})

const coverText = computed(() => {
  const title = bookTitle.value.replace(/[《》]/g, '')
  if (title) return title.slice(0, 2)
  return '任务'
})

const bookHeading = computed(() => {
  if (bookTitle.value) return `《${bookTitle.value}》`
  return `任务 #${props.task?.id ?? ''}`
})

const bookIndexText = computed(() => {
  if (!props.task) return ''
  if (!isBatch.value) return '单本任务'
  return `第 ${Math.min(successCount.value + 1, totalCount.value)} / ${totalCount.value} 本`
})

const bookSubline = computed(() => {
  if (!props.task) return ''
  if (props.task.status === 'SUCCESS') return hasChapter.value ? '全部章节已入库' : '全部详情已完成'
  if (props.task.status === 'CANCELLED') return '任务已取消'
  if (props.task.status === 'PAUSED') return '任务已暂停'
  if (props.task.status === 'FAILED') {
    return hasChapter.value
      ? `已停止 · 已采集 ${currentChapterSaved.value} / ${currentChapterTotal.value} 章`
      : `已停止 · 已采集 ${successCount.value} / ${totalCount.value} 条`
  }
  if (hasChapter.value) {
    const chapter = String(props.task.currentArticleChapterTitle || '').trim()
    return chapter ? `正在采集 · ${chapter}` : `正在采集 · 第 ${Math.min(currentChapterSaved.value + 1, currentChapterTotal.value)} 章`
  }
  return props.task.currentUrl ? `当前地址：${props.task.currentUrl}` : '正在解析详情'
})

const heroCurrent = computed(() => (
  hasChapter.value ? currentChapterSaved.value : successCount.value
).toLocaleString('zh-CN'))
const heroTotal = computed(() => (
  hasChapter.value ? currentChapterTotal.value : totalCount.value
).toLocaleString('zh-CN'))
const heroUnit = computed(() => (hasChapter.value ? ' 章' : ' 条'))
const heroRemain = computed(() => {
  if (props.task?.status === 'SUCCESS') return '已完成'
  if (props.task?.status === 'CANCELLED') return '已取消'
  if (props.task?.status === 'PAUSED') return '已暂停'
  if (props.task?.status === 'FAILED') return '已停止'
  return hasChapter.value ? `剩余 ${currentChapterRemain.value} 章` : `剩余 ${remainingCount.value} 条`
})
const heroPercent = computed(() => {
  if (!props.task) return 0
  if (props.task.status === 'SUCCESS') return 100
  if (hasChapter.value) {
    return Math.min(100, Math.round((currentChapterSaved.value / Math.max(1, currentChapterTotal.value)) * 100))
  }
  return Math.max(0, Math.min(100, Number(props.task.progressPercent || 0)))
})

const averageSeconds = computed(() => (rate.value > 0 ? Math.round(60 / rate.value) : 0))
const bookEtaSeconds = computed(() => {
  if (!hasChapter.value || rate.value <= 0) return 0
  return Math.round((currentChapterRemain.value / rate.value) * 60)
})

const heroFoot = computed(() => {
  if (!props.task) return ''
  if (props.task.status === 'SUCCESS') {
    return hasChapter.value
      ? `本书已完成 ${currentChapterTotal.value} 章${averageSeconds.value ? ` · 平均 ${averageSeconds.value} 秒/章` : ''}`
      : `全部 ${totalCount.value} 条详情已完成`
  }
  if (props.task.status === 'CANCELLED') return '已保留取消前的采集结果'
  if (props.task.status === 'PAUSED') return '恢复任务后继续采集'
  if (props.task.status === 'FAILED') return '任务已结束，可查看上方日志定位原因'
  if (hasChapter.value) {
    if (bookEtaSeconds.value > 0) {
      return `本书预计还需 ${formatDuration(bookEtaSeconds.value)} · 平均 ${averageSeconds.value} 秒/章`
    }
    return `本书剩余 ${currentChapterRemain.value} 章 · 采集速率估算中`
  }
  return `已处理 ${successCount.value} / ${totalCount.value} 条详情`
})

const batchStatLabel = computed(() => (isBatch.value ? '整批进度' : '任务形态'))
const batchStatValue = computed(() => {
  if (!isBatch.value) return '单本'
  return `${successCount.value} / ${totalCount.value} 本`
})
const batchStatSub = computed(() => {
  if (!isBatch.value) return `${totalCount.value} / ${totalCount.value} 本 · ${stateText.value}`
  return `当前第 ${Math.min(successCount.value + 1, totalCount.value)} 本`
})

const stateText = computed(() => ({
  PAUSED: '已暂停',
  RUNNING: '进行中',
  SUCCESS: '已完成',
  CANCELLED: '已取消',
  FAILED: '已停止',
  PENDING: '等待中'
}[props.task?.status] || '-'))

const savedStatLabel = computed(() => (hasChapter.value ? '已采章节' : '已采详情'))
const savedStatValue = computed(() => (
  hasChapter.value ? savedChapterCount.value : successCount.value
).toLocaleString('zh-CN'))
const savedStatSub = computed(() => (
  hasChapter.value
    ? `本书 ${currentChapterSaved.value.toLocaleString('zh-CN')} 章`
    : `共 ${totalCount.value} 条`
))

const rateValue = computed(() => (rate.value > 0 ? `${rate.value.toFixed(2)} 章/分` : '—'))
const rateSub = computed(() => (averageSeconds.value > 0 ? `约 ${averageSeconds.value} 秒/章` : '等待章节数据'))

const etaValue = computed(() => {
  if (!props.task) return '—'
  if (props.task.status === 'SUCCESS') return '已完成'
  if (['FAILED', 'CANCELLED', 'PAUSED'].includes(props.task.status)) return '—'
  const eta = Number(props.task.estimatedRemainingSeconds)
  return Number.isFinite(eta) && eta > 0 ? formatDuration(eta) : '估算中'
})

const phaseIndex = computed(() => {
  const phase = String(props.task?.phase || '')
  if (props.task?.status === 'SUCCESS') return 4
  if (phase === 'saving' || phase === 'skipped') return 3
  if (phase === 'fetching_chapter' || phase === 'fetching_detail' || phase === 'retrying') return 2
  if (phase === 'discovering' || phase === 'fetching_list') return 1
  return 0
})

const phaseSteps = computed(() => [
  { label: '启动浏览器' },
  { label: isBatch.value ? `发现详情 ${successCount.value}/${totalCount.value}` : '发现详情' },
  { label: isBatch.value ? `抓取章节 ${Math.min(successCount.value + 1, totalCount.value)}/${totalCount.value}` : '抓取章节' },
  { label: '保存入库' },
  { label: '完成' }
])

const canSkip = computed(() => (
  props.task?.status === 'RUNNING' && props.task?.phase === 'verification_required'
))

const filteredLogs = computed(() => {
  if (logFilter.value !== 'failed') return props.logs
  return props.logs.filter(isFailureLog)
})

// 跳过 ≠ 失败：额度耗尽/478/游客限制导致某章没入库，属于「主动跳过」，
// 任务本身可能仍然成功。之前只按 WARN 归类，会和真正的错误混在一起，
// 让人以为任务在报错（2026-12-02「额度用尽还在抓会员章节」误判的界面根源）。
function isSkippedLog(log) {
  const phase = String(log?.phase || '')
  const message = String(log?.message || '')
  return phase === 'skipped' || /^\s*跳过第/.test(message) || /部分章节未入库/.test(message)
}

function isFailureLog(log) {
  if (isSkippedLog(log) || log?.phase === 'cancelled') return false
  const level = String(log?.level || '').toUpperCase()
  const phase = String(log?.phase || '')
  const message = String(log?.message || '')
  return level === 'ERROR' || level === 'WARN'
    || ['failed', 'retrying', 'verification_required'].includes(phase)
    || /失败|验证|断开|error|failed/i.test(message)
}

function logLevelClass(log) {
  const level = String(log?.level || '').toUpperCase()
  if (level === 'ERROR') return 'is-error'
  if (isSkippedLog(log)) return 'is-skipped'
  if (level === 'WARN') return 'is-warn'
  return ''
}

function logRowClass(log) {
  const level = String(log?.level || '').toUpperCase()
  if (level === 'ERROR') return 'is-error'
  if (isSkippedLog(log)) return 'is-skipped'
  if (level === 'WARN' || isFailureLog(log)) return 'is-warn'
  return ''
}

function logKey(log, index) {
  return `${log?.time || ''}-${log?.phase || ''}-${index}`
}

function formatClock(value) {
  const text = String(value || '')
  const time = text.includes('T') ? text.split('T')[1] : text
  return time.slice(0, 8) || '-'
}

function formatDateTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 19)
}

function formatDuration(seconds) {
  const value = Math.max(0, Math.round(Number(seconds) || 0))
  if (value >= 86400) return `${Math.floor(value / 86400)} 天 ${Math.floor((value % 86400) / 3600)} 小时`
  if (value >= 3600) return `${Math.floor(value / 3600)} 小时 ${Math.floor((value % 3600) / 60)} 分`
  if (value >= 60) return `${Math.floor(value / 60)} 分 ${value % 60} 秒`
  return `${value} 秒`
}

function formatElapsed(task) {
  const started = task?.startedAt ? new Date(task.startedAt).getTime() : 0
  const finished = task?.finishedAt ? new Date(task.finishedAt).getTime() : now.value
  if (!started || !Number.isFinite(started)) return '-'
  const total = Math.max(0, Math.floor((finished - started) / 1000))
  const hours = String(Math.floor(total / 3600)).padStart(2, '0')
  const minutes = String(Math.floor((total % 3600) / 60)).padStart(2, '0')
  const seconds = String(total % 60).padStart(2, '0')
  return `${hours}:${minutes}:${seconds}`
}

function scrollLogsToBottom() {
  if (!userPinned.value) return
  nextTick(() => {
    const element = logListRef.value
    if (!element) return
    programmaticScroll.value = true
    element.scrollTop = element.scrollHeight
    lastScrollTop = element.scrollTop
    // 等浏览器派发完这次 scroll 事件再解除标记
    requestAnimationFrame(() => {
      programmaticScroll.value = false
    })
  })
}

function resetDrawerScroll() {
  nextTick(() => {
    const scroller = contentRef.value?.parentElement
    if (scroller) scroller.scrollTop = 0
    // 手机端上半区自己滚：换任务时也要回到顶部
    if (infoRef.value) infoRef.value.scrollTop = 0
  })
}

function onLogScroll() {
  const element = logListRef.value
  if (!element) return
  if (programmaticScroll.value) {
    lastScrollTop = element.scrollTop
    return
  }
  const nearBottom = element.scrollHeight - element.scrollTop - element.clientHeight < 24
  // 只有「用户自己往上滚」才取消跟随；滚到底才恢复跟随
  if (element.scrollTop < lastScrollTop - 8) {
    userPinned.value = false
  } else if (nearBottom) {
    userPinned.value = true
  }
  lastScrollTop = element.scrollTop
}

// 监听「日志指纹」而不是 length：父组件 slice(-500) 截断后 length 不再变化，watch 会失效。
const logFingerprint = computed(() => {
  const list = props.logs || []
  if (!list.length) return ''
  const first = list[0]
  const last = list[list.length - 1]
  const key = (item) => (item && (item.id ?? item.time ?? item.at)) ?? ''
  return `${list.length}|${key(first)}|${key(last)}`
})

watch(logFingerprint, () => scrollLogsToBottom())

watch([logFilter, userPinned], () => scrollLogsToBottom())

watch(
  () => props.task?.id,
  () => {
    logFilter.value = props.initialFilter === 'failed' ? 'failed' : 'all'
    userPinned.value = true
    resetDrawerScroll()
    scrollLogsToBottom()
  }
)

watch(
  () => props.initialFilter,
  (value) => {
    if (visible.value) logFilter.value = value === 'failed' ? 'failed' : 'all'
  }
)

watch(visible, (value) => {
  if (value) {
    logFilter.value = props.initialFilter === 'failed' ? 'failed' : 'all'
    userPinned.value = true
    resetDrawerScroll()
    scrollLogsToBottom()
  }
})

watch(
  () => props.task?.id,
  () => {
    if (clockTimer) clearInterval(clockTimer)
    clockTimer = setInterval(() => { now.value = Date.now() }, 1000)
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  if (clockTimer) clearInterval(clockTimer)
})
</script>

<style scoped>
.status-pill {
  @apply inline-flex min-h-[22px] items-center whitespace-nowrap rounded-pill px-[9px] py-0.5 text-xs font-medium;
}
.status-pending,
.status-cancelled,
.status-disabled,
.status-unknown {
  @apply bg-gray-50 text-gray-500;
}
.status-running {
  @apply bg-badge-blue-bg text-badge-blue-text;
}
.status-success {
  @apply bg-success-light text-success-text;
}
.status-failed {
  @apply bg-danger-light text-danger-text;
}

.drawer-content {
  @apply flex h-full min-h-0 flex-col gap-4;
}

/* 上半部分：状态行 + 书籍概览 + 统计 + 阶段步骤。
   它自己可滚（内容多时收缩并出现滚动条），把剩余高度留给日志卡片，
   这样「实时日志」永远有确定高度、滚动条出现在日志列表内部。 */
.drawer-info {
  @apply flex min-h-0 flex-col gap-4 overflow-y-auto overscroll-contain;
}

.drawer-hero {
  @apply flex gap-5 rounded-md bg-white p-[18px] shadow-border-light;
}
.drawer-cover {
  @apply flex h-[116px] w-[84px] shrink-0 items-center justify-center rounded bg-gray-900 px-0 py-3 text-[19px] font-semibold tracking-[5px] text-white;
  writing-mode: vertical-rl;
  text-orientation: upright;
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.12), 0 3px 8px rgba(0, 0, 0, 0.14);
}
.drawer-remain {
  @apply ml-2 self-center rounded-pill bg-gray-50 px-2.5 py-1 text-[11px] text-gray-500;
}
.drawer-stat {
  @apply rounded-md bg-white p-[13px] shadow-border-light;
}
.drawer-stat-k {
  @apply text-[11px] text-gray-400;
}
.drawer-stat-v {
  @apply mt-1 text-[19px] font-semibold leading-tight tracking-[-0.4px] tabular-nums text-gray-900;
}
.drawer-stat-s {
  @apply mt-0.5 truncate text-[11px] text-gray-400;
}
.drawer-phase {
  @apply flex items-center rounded-md bg-white px-[18px] py-[13px] shadow-border-light;
}
.drawer-phase-step {
  @apply relative flex-1 overflow-hidden pt-3 text-[11px] text-gray-400;
}
.drawer-phase-step i {
  @apply absolute left-0 right-0 top-0 h-0.5 bg-gray-100;
}
.drawer-phase-step.is-done i {
  @apply bg-gray-900;
}
.drawer-phase-step.is-active {
  @apply font-medium text-badge-blue-text;
}
.drawer-phase-step.is-active i {
  @apply bg-develop;
}
.drawer-phase-step.is-done {
  @apply text-gray-600;
}
.drawer-log-card {
  @apply overflow-hidden rounded-md bg-white shadow-border-light;
  min-height: 220px;
}
.drawer-live-pill {
  @apply inline-flex items-center gap-1 rounded-pill bg-success-light px-2 py-0.5 text-[11px] font-medium text-success-text;
}
.drawer-live-pill::before {
  content: '';
  @apply h-1 w-1 rounded-full bg-current;
}
.drawer-live-pill.is-off {
  @apply bg-warning-light text-warning-text;
}
.drawer-segmented {
  @apply inline-flex items-center gap-0.5 rounded bg-gray-50 p-0.5;
}
.drawer-segmented button {
  @apply h-6 rounded-sm px-2.5 text-[11px] text-gray-500;
}
.drawer-segmented button.active {
  @apply bg-white font-medium text-gray-900 shadow-border-light;
}
.drawer-log-row {
  @apply grid grid-cols-[64px_48px_minmax(0,1fr)] items-start gap-2 px-4 py-[7px] text-xs;
  box-shadow: inset 0 -1px 0 0 #f6f6f6;
}
.drawer-log-row time {
  @apply pt-px text-[11px] text-gray-400;
  font-family: 'Geist Mono', ui-monospace, SFMono-Regular, 'SF Mono', Monaco, 'Cascadia Code', Menlo, monospace;
}
.drawer-log-level {
  @apply inline-flex h-[17px] items-center justify-center rounded-sm bg-gray-50 text-[10px] font-semibold tracking-wide text-gray-500;
}
.drawer-log-level.is-warn {
  @apply bg-warning-light text-warning-text;
}
.drawer-log-level.is-error {
  @apply bg-danger-light text-danger-text;
}
/* 跳过：中性灰，既不是成功也不是错误（额度用尽/478 导致的主动跳过）。 */
.drawer-log-level.is-skipped {
  @apply bg-gray-100 text-gray-500;
}
.drawer-log-row.is-warn .text-gray-600 {
  @apply text-warning-text;
}
.drawer-log-row.is-error .text-gray-600 {
  @apply text-danger-text;
}
.drawer-log-row.is-skipped .text-gray-600 {
  @apply text-gray-400;
}

@media (max-width: 768px) {
  .drawer-hero {
    @apply gap-3 p-4;
  }
  /* 手机端不再把封面拉成全宽黑色横条：390 宽下它是整屏最重的色块，
     看起来像一块「任务」黑牌压在标题上（2026-11-29 反馈截图）。
     标题本身已经写明书名/任务号，这里只留一条细分隔，封面彻底隐藏。 */
  .drawer-cover {
    display: none;
  }
  .drawer-hero .truncate {
    white-space: normal;
    overflow: visible;
    text-overflow: clip;
    overflow-wrap: anywhere;
  }
  /* 日志卡片固定占屏高的一部分：列表自己滚，不再靠外层撑高 */
  .drawer-info {
    @apply flex-1;
  }
  .drawer-log-card {
    flex: 0 0 auto;
    height: 42dvh;
    min-height: 180px;
  }
  .drawer-phase {
    @apply overflow-hidden;
  }
  .drawer-phase-step {
    @apply min-w-0 text-[10px];
  }
  /* 日志筛选按钮视觉 h-6 不变，命中盒补到 44（视觉规范 §6.1 做法①） */
  .drawer-segmented button,
  .drawer-segmented + label {
    min-height: 44px;
  }
}
</style>
