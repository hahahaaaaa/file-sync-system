<template>
  <div class="page-container system-logs">
    <!-- Page Header with Hero Style -->
    <div class="page-header">
      <div class="header-text">
        <h1 class="display-hero">系统日志</h1>
        <span class="body-small">WebSocket 实时日志流</span>
      </div>
      
      <div class="header-actions">
        <el-select 
          v-model="selectedLevel" 
          placeholder="日志级别" 
          clearable
          style="width: 120px"
          @change="handleFilterChange"
        >
          <el-option label="全部" :value="null" />
          <el-option label="INFO" value="INFO" />
          <el-option label="WARN" value="WARN" />
          <el-option label="ERROR" value="ERROR" />
        </el-select>
        
        <el-input
          v-model="searchKeyword"
          placeholder="搜索日志内容..."
          clearable
          style="width: 200px"
          @input="handleFilterChange"
        >
          <template #prefix>
            <LucideIcon name="Search" size="16" />
          </template>
        </el-input>
        
        <el-button
          :type="paused ? 'default' : 'primary'"
          @click="togglePause"
        >
          <LucideIcon :name="paused ? 'Play' : 'Pause'" size="16" />
          {{ paused ? '恢复接收' : '暂停接收' }}
        </el-button>
        
        <el-button @click="loadLogs" :loading="loading">
          <LucideIcon name="RefreshCw" size="16" /> 刷新
        </el-button>
        
        <el-button @click="clearLogs" type="info">
          <LucideIcon name="Trash2" size="16" /> 清空
        </el-button>
        
        <el-button @click="exportLogs" type="success">
          <LucideIcon name="Download" size="16" /> 导出
        </el-button>
      </div>
    </div>

    <!-- Stats Grid -->
    <div class="stats-grid">
      <div class="stat-card" :class="{ 'stat-card-active': selectedLevel === null }" @click="selectLevel(null)">
        <div class="stat-icon stat-icon-blue">
          <LucideIcon name="Activity" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">总日志数</div>
          <div class="stat-value" style="color: var(--link-blue)">{{ stats.total }}</div>
        </div>
      </div>
      <div class="stat-card" :class="{ 'stat-card-active': selectedLevel === 'INFO' }" @click="selectLevel('INFO')">
        <div class="stat-icon stat-icon-green">
          <LucideIcon name="Info" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">INFO</div>
          <div class="stat-value" style="color: var(--color-success)">{{ stats.info }}</div>
        </div>
      </div>
      <div class="stat-card" :class="{ 'stat-card-active': selectedLevel === 'WARN' }" @click="selectLevel('WARN')">
        <div class="stat-icon stat-icon-orange">
          <LucideIcon name="AlertTriangle" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">WARN</div>
          <div class="stat-value" style="color: var(--color-warning)">{{ stats.warn }}</div>
        </div>
      </div>
      <div class="stat-card" :class="{ 'stat-card-active': selectedLevel === 'ERROR' }" @click="selectLevel('ERROR')">
        <div class="stat-icon stat-icon-red">
          <LucideIcon name="XCircle" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">ERROR</div>
          <div class="stat-value" style="color: var(--color-error)">{{ stats.error }}</div>
        </div>
      </div>
    </div>

    <!-- Logs Container Card -->
    <div class="vercel-card logs-container">
      <div class="vercel-card-header logs-header">
        <div class="logs-title">
          <LucideIcon name="Terminal" size="20" />
          <span class="card-title" style="font-size: 1rem;">实时日志流</span>
          <el-tag v-if="desktopClient" type="info" size="small" effect="plain">含客户端日志</el-tag>
          <el-tag v-if="connected && !paused" type="success" size="small" effect="plain">
            <LucideIcon name="Activity" size="12" style="margin-right: 4px" />
            已连接
          </el-tag>
          <el-tag v-else-if="connected && paused" type="warning" size="small" effect="plain">
            <LucideIcon name="Pause" size="12" style="margin-right: 4px" />
            已暂停
          </el-tag>
          <el-tag v-else type="danger" size="small" effect="plain">
            <LucideIcon name="WifiOff" size="12" style="margin-right: 4px" />
            未连接
          </el-tag>
        </div>
        <div class="logs-meta">
          <span class="meta-item">
            <LucideIcon name="Clock" size="14" />
            {{ currentTime }}
          </span>
          <span class="meta-item">
            <LucideIcon name="List" size="14" />
            {{ filteredLogs.length }} 条
          </span>
        </div>
      </div>

      <div class="logs-wrapper" ref="logsWrapperRef">
        <div v-if="filteredLogs.length === 0" class="empty-logs">
          <LucideIcon name="FileText" size="48" />
          <p>暂无日志</p>
        </div>
        
        <div 
          v-else
          v-for="(log, index) in filteredLogs" 
          :key="log.timestamp + '-' + index"
          class="log-item"
          :class="['log-level-' + log.level.toLowerCase(), { 'highlight-new': log._isNew }]"
        >
          <div class="log-timestamp">
            {{ formatTimestamp(log.timestamp) }}
          </div>
          <div class="log-level">
            <el-tag :type="getLevelTagType(log.level)" size="small" effect="plain">
              {{ log.level }}
            </el-tag>
          </div>
          <div class="log-thread" :title="log.thread">
            <LucideIcon name="Cpu" size="12" />
            {{ log.thread }}
          </div>
          <div class="log-logger" :title="log.logger">
            <LucideIcon name="FileCode" size="12" />
            {{ log.logger }}
          </div>
          <div class="log-message">
            {{ log.message }}
            <div v-if="log.extra && Object.keys(log.extra).length > 0" class="log-extra">
              <el-tag 
                v-for="(value, key) in log.extra" 
                :key="key"
                size="small"
                effect="plain"
                class="extra-tag"
              >
                {{ key }}={{ value }}
              </el-tag>
            </div>
          </div>
          <div v-if="log.stackTrace" class="log-stacktrace">
            <el-button 
              type="text" 
              size="small" 
              @click="toggleStackTrace(index)"
            >
              <LucideIcon :name="expandedStack.has(index) ? 'ChevronUp' : 'ChevronDown'" size="12" />
              {{ expandedStack.has(index) ? '收起堆栈' : '查看堆栈' }}
            </el-button>
            <pre v-show="expandedStack.has(index)">{{ log.stackTrace }}</pre>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { Client } from '@stomp/stompjs'
import logsApi from '@/api/logs'
import { getWsBaseUrl, isDesktopClient } from '@/utils/desktopRuntime'
import LucideIcon from '@/components/LucideIcon'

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
    ElMessage.error('加载日志失败')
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
  ElMessage.info(paused.value ? '已暂停接收日志' : '已恢复接收日志')
}

// 清空日志
const clearLogs = () => {
  allLogs.value = []
  filteredLogs.value = []
  logKeySet.clear()
  expandedStack.value.clear()
  ElMessage.success('已清空日志')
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
  ElMessage.success('导出成功')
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

<style lang="scss" scoped>
.system-logs {
  .page-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: var(--space-8);
    flex-wrap: wrap;
    gap: var(--space-4);
    
    .header-text {
      .display-hero {
        margin: 0 0 var(--space-2) 0;
      }
    }
    
    .header-actions {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  }
  
  .stat-card {
    cursor: pointer;
    transition: all var(--transition-fast);
    
    &:hover {
      transform: translateY(-2px);
    }
    
    &.stat-card-active {
      box-shadow: 0 0 0 2px var(--link-blue), var(--shadow-card);
    }
  }
  
  .logs-container {
    .logs-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--space-3);
      
      .logs-title {
        display: flex;
        align-items: center;
        gap: var(--space-3);
      }
      
      .logs-meta {
        display: flex;
        gap: var(--space-4);
        
        .meta-item {
          display: flex;
          align-items: center;
          gap: var(--space-1);
          font-size: 0.8125rem;
          color: var(--gray-500);
        }
      }
    }
    
    .logs-wrapper {
      height: calc(100vh - 380px);
      overflow-y: auto;
      background: #1e1e1e;
      padding: var(--space-4);
      font-family: var(--font-mono);
      font-size: 0.8125rem;
      border-radius: 0 0 var(--radius-md) var(--radius-md);
      
      .empty-logs {
        display: flex;
        flex-direction: column;
        align-items: center;
        justify-content: center;
        height: 100%;
        color: var(--gray-500);
        
        p {
          margin-top: var(--space-4);
          font-size: 1rem;
        }
      }
      
      .log-item {
        display: grid;
        grid-template-columns: 140px 70px 120px 200px 1fr;
        gap: var(--space-3);
        padding: var(--space-2) var(--space-3);
        border-bottom: 1px solid #333;
        align-items: start;
        animation: fadeIn 0.3s ease;
        
        &.highlight-new {
          background: rgba(0, 114, 245, 0.15);
          animation: highlight 2s ease;
        }
        
        &.log-level-info {
          color: var(--color-success);
        }
        
        &.log-level-warn {
          color: var(--color-warning);
        }
        
        &.log-level-error {
          color: var(--color-error);
          background: rgba(239, 68, 68, 0.1);
        }
        
        .log-timestamp {
          color: var(--gray-500);
          font-size: 0.75rem;
          white-space: nowrap;
        }
        
        .log-level {
          white-space: nowrap;
        }
        
        .log-thread {
          display: flex;
          align-items: center;
          gap: 4px;
          color: var(--link-blue);
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
          font-size: 0.75rem;
        }
        
        .log-logger {
          display: flex;
          align-items: center;
          gap: 4px;
          color: var(--color-warning);
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
          font-size: 0.75rem;
        }
        
        .log-message {
          color: #d0d0d0;
          word-break: break-all;
          
          .log-extra {
            margin-top: 4px;
            display: flex;
            flex-wrap: wrap;
            gap: 4px;
            
            .extra-tag {
              font-size: 0.6875rem;
              background: rgba(255, 255, 255, 0.1);
              border-color: #555;
              color: var(--gray-500);
            }
          }
        }
        
        .log-stacktrace {
          grid-column: 1 / -1;
          margin-top: var(--space-2);
          padding: var(--space-3);
          background: #2d2d2d;
          border-radius: var(--radius-sm);
          border-left: 3px solid var(--color-error);
          
          pre {
            margin: var(--space-2) 0 0 0;
            padding: var(--space-3);
            background: #1a1a1a;
            border-radius: var(--radius-sm);
            color: var(--color-error);
            font-family: var(--font-mono);
            font-size: 0.75rem;
            overflow-x: auto;
            white-space: pre-wrap;
            word-wrap: break-word;
          }
        }
      }
    }
  }
}

@keyframes fadeIn {
  from {
    opacity: 0;
    transform: translateY(5px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes highlight {
  0% {
    background: rgba(0, 114, 245, 0.3);
  }
  100% {
    background: transparent;
  }
}

// 响应式设计
@media (max-width: 1200px) {
  .logs-wrapper .log-item {
    grid-template-columns: 120px 60px 100px 150px 1fr;
  }
}

@media (max-width: 768px) {
  .system-logs {
    .page-header {
      flex-direction: column;
      align-items: flex-start;
      
      .header-actions {
        width: 100%;
      }
    }
  }
  
  .logs-wrapper .log-item {
    grid-template-columns: 1fr;
    gap: 6px;
    
    .log-timestamp,
    .log-level,
    .log-thread,
    .log-logger {
      font-size: 0.6875rem;
    }
  }
}
</style>
