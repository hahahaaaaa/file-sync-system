<template>
  <div class="space-y-6 max-md:space-y-3 max-md:flex max-md:flex-col max-md:h-[calc(100dvh-5.5rem)]">
    <!-- Page Header -->
    <div class="flex flex-wrap items-center justify-between gap-4 max-md:shrink-0">
      <div class="max-md:hidden">
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900">系统日志</h1>
        <div class="mt-1 text-sm text-gray-500">WebSocket 实时日志流</div>
      </div>

      <div class="flex flex-wrap items-center gap-2 max-md:grid max-md:w-full max-md:grid-cols-4 max-md:gap-1.5 max-md:[&>button]:px-1 max-md:[&>button>svg]:hidden">
        <div class="w-full md:w-[120px] max-md:col-span-2">
          <GSelect
            v-model="selectedLevel"
            :options="[
              { label: '全部', value: null },
              { label: 'INFO', value: 'INFO' },
              { label: 'WARN', value: 'WARN' },
              { label: 'ERROR', value: 'ERROR' }
            ]"
            placeholder="日志级别"
            clearable
            @change="handleFilterChange"
          />
        </div>

        <div class="w-full md:w-[200px] max-md:col-span-2">
          <GInput
            v-model="searchKeyword"
            placeholder="搜索日志内容..."
            clearable
            @input="handleFilterChange"
          />
        </div>

        <GButton :type="paused ? 'secondary' : 'primary'" :icon="paused ? 'Play' : 'Pause'" @click="togglePause">
          {{ paused ? '恢复接收' : '暂停接收' }}
        </GButton>

        <GButton icon="RefreshCw" :loading="loading" @click="loadLogs">刷新</GButton>

        <GButton icon="Trash2" @click="clearLogs">清空</GButton>

        <GButton icon="Download" @click="exportLogs">导出</GButton>
      </div>
    </div>

    <!-- Stats Grid -->
    <div class="grid grid-cols-4 gap-4 max-md:gap-1.5 max-md:shrink-0 max-md:[&>.g-card]:p-1 max-md:[&>.g-card]:justify-center max-md:[&>.g-card]:text-center max-md:[&>.g-card>div:first-child]:hidden max-md:[&_.text-lg]:text-base max-md:[overflow-wrap:anywhere]">
      <div
        class="g-card flex cursor-pointer items-center gap-3 p-4 transition-all hover:-translate-y-0.5"
        :class="{ 'ring-2 ring-link': selectedLevel === null }"
        @click="selectLevel(null)"
      >
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-info-light text-link">
          <LucideIcon name="Activity" size="20" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 text-[13px] text-gray-500">总日志数</span>
          <span class="text-lg font-semibold text-link">{{ stats.total }}</span>
        </div>
      </div>
      <div
        class="g-card flex cursor-pointer items-center gap-3 p-4 transition-all hover:-translate-y-0.5"
        :class="{ 'ring-2 ring-link': selectedLevel === 'INFO' }"
        @click="selectLevel('INFO')"
      >
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-success-light text-success-text">
          <LucideIcon name="Info" size="20" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 text-[13px] text-gray-500">INFO</span>
          <span class="text-lg font-semibold text-success-text">{{ stats.info }}</span>
        </div>
      </div>
      <div
        class="g-card flex cursor-pointer items-center gap-3 p-4 transition-all hover:-translate-y-0.5"
        :class="{ 'ring-2 ring-link': selectedLevel === 'WARN' }"
        @click="selectLevel('WARN')"
      >
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-warning-light text-warning-text">
          <LucideIcon name="AlertTriangle" size="20" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 text-[13px] text-gray-500">WARN</span>
          <span class="text-lg font-semibold text-warning-text">{{ stats.warn }}</span>
        </div>
      </div>
      <div
        class="g-card flex cursor-pointer items-center gap-3 p-4 transition-all hover:-translate-y-0.5"
        :class="{ 'ring-2 ring-link': selectedLevel === 'ERROR' }"
        @click="selectLevel('ERROR')"
      >
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-danger-light text-danger-text">
          <LucideIcon name="XCircle" size="20" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 text-[13px] text-gray-500">ERROR</span>
          <span class="text-lg font-semibold text-danger-text">{{ stats.error }}</span>
        </div>
      </div>
    </div>

    <!-- Logs Container Card -->
    <div class="g-card overflow-hidden max-md:flex max-md:min-h-64 max-md:flex-1 max-md:flex-col">
      <div class="flex flex-wrap items-center justify-between gap-3 px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)] max-md:gap-1 max-md:p-2 max-md:shrink-0">
        <div class="flex items-center gap-3 max-md:flex-wrap max-md:gap-1">
          <LucideIcon name="Terminal" size="20" class="text-gray-500" />
          <span class="text-base font-semibold text-gray-900">实时日志流</span>
          <GTag v-if="desktopClient">含客户端日志</GTag>
          <GTag v-if="connected && !paused" type="success">
            <LucideIcon name="Activity" size="12" />
            已连接
          </GTag>
          <GTag v-else-if="connected && paused" type="warning">
            <LucideIcon name="Pause" size="12" />
            已暂停
          </GTag>
          <GTag v-else type="danger">
            <LucideIcon name="WifiOff" size="12" />
            未连接
          </GTag>
        </div>
        <div class="flex items-center gap-4">
          <span class="flex items-center gap-1 text-[13px] text-gray-500">
            <LucideIcon name="Clock" size="14" />
            {{ currentTime }}
          </span>
          <span class="flex items-center gap-1 text-[13px] text-gray-500">
            <LucideIcon name="List" size="14" />
            {{ filteredLogs.length }} 条
          </span>
        </div>
      </div>

      <div ref="logsWrapperRef" class="h-[calc(100dvh-380px)] md:h-[calc(100vh-380px)] max-md:h-auto max-md:min-h-0 max-md:flex-1 overflow-y-auto bg-gray-900 p-4 font-mono text-[13px]">
        <div v-if="filteredLogs.length === 0" class="flex h-full flex-col items-center justify-center text-gray-500">
          <LucideIcon name="FileText" size="48" />
          <p class="mt-4 text-base">暂无日志</p>
        </div>

        <div
          v-else
          v-for="(log, index) in filteredLogs"
          :key="log.timestamp + '-' + index"
          class="log-item grid grid-cols-[minmax(0,1fr)_auto] items-start gap-1.5 border-b border-gray-800 px-3 py-2 max-md:px-0 max-md:[&>div:nth-child(n+3)]:col-span-full md:grid-cols-[120px_60px_100px_150px_1fr] md:gap-3 xl:grid-cols-[140px_70px_120px_200px_1fr]"
          :class="[{ info: 'text-success', warn: 'text-warning', error: 'text-danger bg-danger/10' }[log.level.toLowerCase()], { 'highlight-new': log._isNew }]"
        >
          <div class="whitespace-nowrap text-[11px] text-gray-500 md:text-xs">
            {{ formatTimestamp(log.timestamp) }}
          </div>
          <div class="whitespace-nowrap">
            <GTag :type="getLevelTagType(log.level)">{{ log.level }}</GTag>
          </div>
          <div class="flex items-center gap-1 truncate text-[11px] text-link md:text-xs" :title="log.thread">
            <LucideIcon name="Cpu" size="12" class="shrink-0" />
            {{ log.thread }}
          </div>
          <div class="flex items-center gap-1 truncate text-[11px] text-warning md:text-xs" :title="log.logger">
            <LucideIcon name="FileCode" size="12" class="shrink-0" />
            {{ log.logger }}
          </div>
          <div class="break-all text-gray-300">
            {{ log.message }}
            <div v-if="log.extra && Object.keys(log.extra).length > 0" class="mt-1 flex flex-wrap gap-1">
              <span
                v-for="(value, key) in log.extra"
                :key="key"
                class="rounded-sm bg-white/10 px-1.5 py-0.5 text-[11px] text-gray-400"
              >
                {{ key }}={{ value }}
              </span>
            </div>
          </div>
          <div v-if="log.stackTrace" class="col-span-full mt-2 rounded-sm border-l-2 border-danger bg-gray-800 p-3">
            <GButton
              type="text"
              size="small"
              :icon="expandedStack.has(index) ? 'ChevronUp' : 'ChevronDown'"
              @click="toggleStackTrace(index)"
            >
              {{ expandedStack.has(index) ? '收起堆栈' : '查看堆栈' }}
            </GButton>
            <pre v-show="expandedStack.has(index)" class="mb-0 mt-2 overflow-x-auto whitespace-pre-wrap break-words rounded-sm bg-gray-900 p-3 font-mono text-xs text-danger">{{ log.stackTrace }}</pre>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, computed } from 'vue'
import { toast } from '@/utils/toast'
import { GButton, GInput, GSelect, GTag } from '@/components/ui'
import { Client } from '@stomp/stompjs'
import logsApi from '@/api/logs'
import { getWsBaseUrl, isDesktopClient } from '@/utils/desktopRuntime'
import LucideIcon from '@/components/LucideIcon'
import { usePageRefresh } from '@/composables/usePageRefresh'

const logsWrapperRef = ref(null)
const allLogs = ref([])
const filteredLogs = ref([])
const selectedLevel = ref(null)
const searchKeyword = ref('')
const loading = ref(false)
const expandedStack = ref(new Set())
const currentTime = ref('')

let stompClient = null
let logSubscription = null
const logKeySet = new Set()
let timeInterval = null
const connected = ref(false)
const paused = ref(false)
const desktopClient = isDesktopClient()

const stats = computed(() => ({
  total: allLogs.value.length,
  info: allLogs.value.filter(l => l.level === 'INFO').length,
  warn: allLogs.value.filter(l => l.level === 'WARN').length,
  error: allLogs.value.filter(l => l.level === 'ERROR').length
}))

// 更新当前时间
const updateTime = () => {
  const now = new Date()
  currentTime.value = now.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false
  })
}

// 格式化时间戳
const formatTimestamp = (timestamp) => {
  const date = new Date(timestamp)
  return date.toLocaleString('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false
  })
}

// 获取日志级别标签类型
const getLevelTagType = (level) => {
  const types = {
    'INFO': 'success',
    'WARN': 'warning',
    'ERROR': 'danger'
  }
  return types[level] || 'info'
}

// 点击统计卡片选择级别
const selectLevel = (level) => {
  selectedLevel.value = level
  handleFilterChange()
}

// 处理筛选变化
const handleFilterChange = () => {
  applyFilter()
}

// 加载日志（手动刷新历史日志）
const loadLogs = async () => {
  loading.value = true
  try {
    const [serverRes, clientRes] = await Promise.all([
      logsApi.getLogs({
        limit: 200,
        level: selectedLevel.value,
        keyword: searchKeyword.value
      }),
      logsApi.clientRecent()
    ])
    const merged = [
      ...((serverRes.success && serverRes.data) ? serverRes.data : []),
      ...((clientRes.success && clientRes.data) ? clientRes.data : [])
    ].sort((a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime())
    if (serverRes.success || clientRes.success) {
      const newLogs = merged.filter(log => {
        const key = `${log.timestamp}|${log.message}`
        return !logKeySet.has(key)
      })
      newLogs.forEach(log => {
        log._isNew = true
        setTimeout(() => { log._isNew = false }, 2000)
        logKeySet.add(`${log.timestamp}|${log.message}`)
      })
      allLogs.value = [...newLogs, ...allLogs.value]
      if (allLogs.value.length > 1000) allLogs.value.splice(0, allLogs.value.length - 1000)
      applyFilter()
      scrollToBottom()
    }
  } catch (error) {
    console.error('加载日志失败', error)
    toast.error('加载日志失败')
  } finally {
    loading.value = false
  }
}

// WebSocket 连接
const connectWebSocket = () => {
  stompClient = new Client({
    brokerURL: getWsBaseUrl(),
    reconnectDelay: 5000
  })
  stompClient.onConnect = () => {
    connected.value = true
    subscribeToLogs()
  }
  stompClient.onDisconnect = () => {
    connected.value = false
  }
  stompClient.onStompError = (frame) => {
    console.error('[SystemLogs] STOMP error:', frame.headers?.message || frame)
    connected.value = false
  }
  stompClient.activate()
}

const subscribeToLogs = () => {
  if (!stompClient || !stompClient.connected) return
  if (logSubscription) {
    logSubscription.unsubscribe()
    logSubscription = null
  }
  logSubscription = stompClient.subscribe('/topic/system-logs', (message) => {
    if (paused.value) return
    try {
      const logEvent = JSON.parse(message.body)
      appendLog(logEvent)
    } catch (e) {
      // ignore malformed messages
    }
  })
}

const appendLog = (logEvent) => {
  const key = `${logEvent.timestamp}|${logEvent.message}`
  if (logKeySet.has(key)) return

  const matchesFilter = (!selectedLevel.value || logEvent.level === selectedLevel.value)
    && (!searchKeyword.value || logEvent.message?.includes(searchKeyword.value))

  if (matchesFilter) {
    logEvent._isNew = true
    setTimeout(() => { logEvent._isNew = false }, 2000)
  }

  allLogs.value.push(logEvent)
  logKeySet.add(key)
  if (allLogs.value.length > 1000) {
    const removed = allLogs.value.splice(0, allLogs.value.length - 1000)
    removed.forEach(r => logKeySet.delete(`${r.timestamp}|${r.message}`))
  }

  if (matchesFilter) {
    applyFilter()
    scrollToBottom()
  }
}

const applyFilter = () => {
  let result = allLogs.value
  if (selectedLevel.value) {
    result = result.filter(l => l.level === selectedLevel.value)
  }
  if (searchKeyword.value) {
    result = result.filter(l => l.message?.includes(searchKeyword.value))
  }
  filteredLogs.value = result
}

const disconnectWebSocket = () => {
  if (logSubscription) {
    logSubscription.unsubscribe()
    logSubscription = null
  }
  if (stompClient) {
    stompClient.deactivate()
    stompClient = null
  }
  connected.value = false
}

const togglePause = () => {
  paused.value = !paused.value
  toast.info(paused.value ? '已暂停接收日志' : '已恢复接收日志')
}

// 清空日志
const clearLogs = () => {
  allLogs.value = []
  filteredLogs.value = []
  logKeySet.clear()
  expandedStack.value.clear()
  toast.success('已清空日志')
}

// 导出日志
const exportLogs = () => {
  const content = filteredLogs.value.map(log => {
    const timestamp = formatTimestamp(log.timestamp)
    return `[${timestamp}] [${log.level}] [${log.thread}] [${log.logger}] ${log.message}`
  }).join('\n')
  
  const blob = new Blob([content], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `system-logs_${new Date().getTime()}.txt`
  link.click()
  URL.revokeObjectURL(url)
  toast.success('导出成功')
}

// 切换堆栈跟踪显示
const toggleStackTrace = (index) => {
  if (expandedStack.value.has(index)) {
    expandedStack.value.delete(index)
  } else {
    expandedStack.value.add(index)
  }
  expandedStack.value = new Set(expandedStack.value)
}

// 滚动到底部
const scrollToBottom = () => {
  if (!logsWrapperRef.value) return
  
  setTimeout(() => {
    logsWrapperRef.value.scrollTop = logsWrapperRef.value.scrollHeight
  }, 100)
}

// 定时更新时间
// 顶栏刷新：重新拉日志
usePageRefresh(() => loadLogs())

onMounted(() => {
  updateTime()
  timeInterval = setInterval(updateTime, 1000)
  loadLogs()
  connectWebSocket()
})

onUnmounted(() => {
  if (timeInterval) clearInterval(timeInterval)
  disconnectWebSocket()
})
</script>

<style scoped>
.log-item {
  animation: log-fade-in 0.3s ease;
}
.log-item.highlight-new {
  background: rgba(0, 114, 245, 0.15);
  animation: log-highlight 2s ease;
}
@keyframes log-fade-in {
  from { opacity: 0; transform: translateY(5px); }
  to { opacity: 1; transform: translateY(0); }
}
@keyframes log-highlight {
  0% { background: rgba(0, 114, 245, 0.3); }
  100% { background: transparent; }
}
</style>
