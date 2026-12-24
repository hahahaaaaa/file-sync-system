<template>
  <div class="space-y-6">
    <div class="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
      <div v-if="!embedded" class="flex items-center gap-4">
        <div class="flex h-12 w-12 shrink-0 items-center justify-center rounded-md bg-gray-900 text-white">
          <LucideIcon name="Bug" :size="24" />
        </div>
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">书源调试</h1>
          <p class="mt-1 text-sm text-gray-500">按四阶段规则实时输出日志（SSE，仅内网使用）</p>
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <GTag :type="statusTag">{{ status }}</GTag>
        <GButton icon="Trash2" @click="clearLogs">清空日志</GButton>
        <GButton icon="Square" @click="stop">停止</GButton>
      </div>
    </div>

    <div class="g-card grid gap-4 p-4 md:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_auto] md:items-end max-md:p-3">
      <div>
        <label class="g-label">书源</label>
        <GSelect v-model="sourceId" :options="sourceOptions" placeholder="选择书源" />
      </div>
      <div>
        <label class="g-label">调试键</label>
        <GInput v-model="debugKey" clearable placeholder="搜索关键字 / 详情页 URL / ++目录 / --正文" />
      </div>
      <GButton class="w-full sm:w-auto" type="primary" icon="Play" :disabled="!sourceId || running" :loading="running" @click="start">开始调试</GButton>
    </div>

    <div class="rounded-md bg-blue-50 px-4 py-3 text-sm text-blue-800">
      调试键以 <code class="rounded bg-white/70 px-1">http</code> 开头走详情页，<code class="rounded bg-white/70 px-1">++</code> 前缀走目录页，
      <code class="rounded bg-white/70 px-1">--</code> 前缀走正文页，其余按搜索关键字处理。日志通过 SSE 实时推送，
      出口代理沿用页面「代理配置」里的 rule 站点设置。
    </div>

    <div class="g-card overflow-hidden">
      <div class="flex items-center justify-between border-b border-gray-100 px-4 py-2.5">
        <span class="text-sm font-medium text-gray-900">调试日志</span>
        <span class="text-xs text-gray-500">{{ logs.length }} 行</span>
      </div>
      <div ref="logBoxRef" class="reader-debug-log">
        <p v-if="!logs.length" class="text-sm text-gray-400">暂无日志，选择书源并点击「开始调试」</p>
        <div v-for="(line, index) in logs" :key="index" class="reader-debug-line" :class="{ 'reader-debug-line--error': line.startsWith('ERROR') || line.startsWith('FAILED') }">
          <span class="reader-debug-index">{{ String(index + 1).padStart(3, '0') }}</span>
          <span class="break-all">{{ line }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
defineProps({ embedded: { type: Boolean, default: false } })
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GInput, GSelect, GTag } from '@/components/ui'
import { toast } from '@/utils/toast'
import { readerDebugApi, readerSourcesApi } from '@/api/readerExtra'

const route = useRoute()
const sourceOptions = ref([])
const sourceId = ref(null)
const debugKey = ref('测试')
const logs = ref([])
const status = ref('空闲')
const running = ref(false)
const logBoxRef = ref(null)
let eventSource = null

const statusTag = computed(() => {
  if (status.value === '已完成' || status.value === 'OK') return 'success'
  if (status.value.startsWith('FAILED') || status.value === '连接异常' || status.value === '调试失败') return 'danger'
  if (status.value === '空闲') return 'info'
  return 'warning'
})

const append = (line) => {
  if (line === undefined || line === null) return
  logs.value.push(String(line))
  if (logs.value.length > 2000) logs.value.splice(0, logs.value.length - 2000)
  nextTick(() => {
    if (logBoxRef.value) logBoxRef.value.scrollTop = logBoxRef.value.scrollHeight
  })
}

const clearLogs = () => { logs.value = [] }

const stop = () => {
  if (eventSource) {
    eventSource.close()
    eventSource = null
  }
  running.value = false
  if (status.value !== '已完成' && !status.value.startsWith('FAILED')) status.value = '已停止'
}

const start = async () => {
  if (!sourceId.value) {
    toast.error('请先选择书源')
    return
  }
  stop()
  clearLogs()
  const sessionId = `dbg-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
  running.value = true
  status.value = '连接中'
  try {
    eventSource = new EventSource(readerDebugApi.streamUrl(sessionId))
    // 后端 run() 要求 emitter 已注册；EventSource 是异步连接，
    // 必须等 ready 事件（subscribe 完成）后再 POST，否则报「调试会话未建立」。
    const ready = new Promise((resolve) => {
      eventSource.addEventListener('ready', () => {
        status.value = '调试中'
        append('SSE 调试会话已就绪')
        resolve()
      })
      eventSource.onerror = () => {
        status.value = '连接异常'
        running.value = false
        append('ERROR: SSE 连接中断，请确认后端可访问后重试')
        eventSource?.close()
        eventSource = null
        resolve()
      }
    })
    eventSource.addEventListener('log', (event) => append(event.data))
    eventSource.addEventListener('done', (event) => {
      const result = String(event.data || 'OK')
      append(`=== 调试结束：${result} ===`)
      status.value = result.startsWith('FAILED') ? '调试失败' : '已完成'
      running.value = false
      eventSource?.close()
      eventSource = null
    })
    await ready
    if (!eventSource) return
    const res = await readerDebugApi.run({
      sessionId,
      bookSourceId: Number(sourceId.value),
      key: debugKey.value
    })
    if (!res.success) {
      append(`ERROR: ${res.message || '调试启动失败'}`)
      status.value = '调试失败'
      running.value = false
    }
  } catch (error) {
    append(`ERROR: ${error.message || '调试启动失败'}`)
    status.value = '调试失败'
    running.value = false
  }
}

onMounted(async () => {
  const res = await readerSourcesApi.list({ size: 100 })
  if (res.success) {
    sourceOptions.value = (res.data?.items || []).map(row => ({
      label: `${row.name || row.bookSourceUrl}${row.bookSourceType === 'audio' ? '（音频）' : row.bookSourceType === 'image' ? '（图片）' : ''}`,
      value: row.id
    }))
    // 书源管理页「调试」按钮带 sourceId 跳过来时自动选中
    const initial = Number(route.query.sourceId)
    if (Number.isFinite(initial) && initial > 0
      && sourceOptions.value.some(option => option.value === initial)) {
      sourceId.value = initial
    }
  } else {
    toast.error(res.message || '书源列表加载失败')
  }
})

onBeforeUnmount(() => {
  if (eventSource) eventSource.close()
})
</script>

<style scoped>
.reader-debug-log {
  height: 460px;
  overflow-y: auto;
  padding: 12px 16px;
  background: #fafafa;
  font-family: 'Geist Mono', ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 12px;
  line-height: 1.7;
}

.reader-debug-line {
  display: flex;
  gap: 12px;
  color: #404040;
}

.reader-debug-line--error {
  color: #c73f35;
}

.reader-debug-index {
  flex-shrink: 0;
  color: #a3a3a3;
  user-select: none;
}

@media (max-width: 768px) {
  .reader-debug-log {
    height: 60dvh;
    padding: 12px;
  }

  .reader-debug-line {
    gap: 8px;
  }
}
</style>
